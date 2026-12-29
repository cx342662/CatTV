package com.github.avbox.osc.ui.page

import androidx.lifecycle.ViewModel
import com.github.avbox.osc.api.AppBootstrap
import com.github.avbox.osc.bean.*
import com.github.avbox.osc.sourcedata.HeroPreviewResolver
import com.github.avbox.osc.sourcedata.SourceViewModel
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.HistoryHelper
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

internal data class DramaCatalog(val choices: List<MovieSort.SortData>, val recommendations: List<Movie.Video>)
internal data class DramaPage(val videos: List<Movie.Video>, val more: Boolean)
internal data class DramaTrack(val info: VodInfo, val episodes: List<VodInfo.VodSeries>)

private val shortWords = Regex("短[剧劇]|微[剧劇]|漫[剧劇]|竖屏|豎屏|AI[剧劇]|short.?drama|reels?", RegexOption.IGNORE_CASE)
internal fun shortSite(name: String) = shortWords.containsMatchIn(name) ||
    listOf("红果", "紅果", "七猫", "七貓", "河马", "河馬", "河豚", "番茄").any(name::contains)

internal fun dramaCatalog(name: String, sorts: List<MovieSort.SortData>, recs: List<Movie.Video>): DramaCatalog {
    val dedicated = shortSite(name)
    val available = sorts.filter { !it.id.isNullOrBlank() && !it.name.isNullOrBlank() }.distinctBy { it.id }
    val choices = if (dedicated) available else available.filter { shortWords.containsMatchIn(it.name.orEmpty()) }
    val recommendations = recs.filter { !it.isOperationCard && (dedicated || shortWords.containsMatchIn(it.type.orEmpty())) }
    return DramaCatalog(choices, recommendations)
}

internal fun mergeDramas(old: List<Movie.Video>, fresh: List<Movie.Video>) =
    (old + fresh).filter { !it.isOperationCard && !it.id.isNullOrBlank() }.distinctBy { it.sourceKey to it.id }

internal fun dramaTrack(info: VodInfo): DramaTrack? {
    val line = info.seriesMap.orEmpty().entries.filter { it.value.isNotEmpty() }
        .maxByOrNull { it.value.size } ?: return null
    // Preserve the selected line and indices. Never substitute episode one from a shorter line.
    return DramaTrack(info.copy(playFlag = line.key), line.value)
}

internal fun DramaTrack.routes(index: Int): List<VodInfo> {
    val wanted = episodes.getOrNull(index) ?: return emptyList()
    fun label(item: VodInfo.VodSeries): String {
        val name = item.name.orEmpty().trim()
        return Regex("""(?:第\s*)?0*(\d+)\s*[集话話]?""").matchEntire(name)?.groupValues?.get(1) ?: name
    }
    return info.seriesMap.orEmpty().entries.sortedBy { it.key != info.playFlag }.mapNotNull { (flag, list) ->
        val match = when {
            flag == info.playFlag -> wanted
            label(wanted).isNotEmpty() -> list.singleOrNull { label(it) == label(wanted) }
            else -> null
        } ?: return@mapNotNull null
        if (match.url.isNullOrBlank()) return@mapNotNull null
        info.copy(playFlag = flag, playIndex = 0, seriesMap = linkedMapOf(flag to mutableListOf(match)))
    }.take(4)
}

internal fun resumeMs(position: Long, duration: Long) =
    if (position >= 2000 && (duration <= 0 || duration - position > 2000)) position else 0L

internal class DramaViewModel : ViewModel() {
    val subscription = AppBootstrap.subscriptionCid
    private fun sourceKey() = "short_site_" + subscription.value
    fun hasPicked() = KV.contains(sourceKey())
    fun picked() = KV.get(sourceKey(), "")
    fun choose(key: String) { KV.put(sourceKey(), key) }

    private suspend fun <T> load(block: suspend () -> T): T? = try {
        withTimeoutOrNull(20000L) { withContext(Dispatchers.IO) { block() } }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) { null }

    suspend fun catalog(key: String, name: String): DramaCatalog? = load {
        val source = SourceViewModel()
        source.getSort(key, true)
        val root = source.sortResult.flow.first { it != null } ?: return@load null
        val recs = root.videoList ?: root.list?.videoList
        recs.orEmpty().forEach { it.sourceKey = key }
        dramaCatalog(name, root.classes?.sortList.orEmpty(), recs.orEmpty())
    }

    suspend fun page(key: String, sort: MovieSort.SortData, page: Int): DramaPage? = load {
        val source = SourceViewModel()
        source.getList(key, sort, page)
        val result = source.listResult.flow.first()?.movie ?: return@load null
        val videos = result.videoList.orEmpty().onEach { it.sourceKey = key }
        DramaPage(videos, videos.isNotEmpty() && (result.pagecount <= 0 || page < result.pagecount))
    }

    suspend fun track(key: String, id: String): DramaTrack? = load {
        val video = SourceViewModel().lookupDetail(key, id) ?: return@load null
        dramaTrack(VodInfo.fromVideo(video).copy(sourceKey = key))
    }

    suspend fun preview(track: DramaTrack, index: Int, start: Int = 0): Pair<Int, HeroPreview>? {
        val routes = track.routes(index)
        for (i in start until routes.size) {
            val hit = withTimeoutOrNull(6500) { load { HeroPreviewResolver().resolve(routes[i]) } }
            if (hit != null) return i to hit
        }
        return null
    }

    fun pinned(key: String) = KV.get(sourceKey() + "|pin|" + key, false)
    fun pin(key: String, value: Boolean) { KV.put(sourceKey() + "|pin|" + key, value) }
    fun progress(key: String, id: String, index: Int) =
        if (HistoryHelper.isIncognito()) 0L else KV.get("progress|" + progressKey(key,id) + "|" + index, 0L)
    fun save(key: String, id: String, index: Int, position: Long, duration: Long) {
        if (!HistoryHelper.isIncognito()) KV.put("progress|" + progressKey(key,id) + "|" + index, resumeMs(position, duration))
    }

    fun mediaSource(preview: HeroPreview): androidx.media3.exoplayer.source.MediaSource {
        val client = com.github.avbox.osc.net.HttpClients.itvClient()
            ?: com.github.avbox.osc.net.HttpClients.defaultClient ?: okhttp3.OkHttpClient()
        val factory = com.github.avbox.osc.player.core.OkHttpDataSource.Factory(client)
            .setDefaultRequestProperties(preview.headers)
        val item = androidx.media3.common.MediaItem.Builder().setUri(preview.url)
        if (preview.url.contains(".m3u8", true)) item.setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8)
        return androidx.media3.exoplayer.source.DefaultMediaSourceFactory(factory).createMediaSource(item.build())
    }

    private fun progressKey(key: String, id: String) = "drama_seen_${subscription.value}|${key.length}|$key$id"
    fun lastEpisode(key: String, id: String) = if (HistoryHelper.isIncognito()) 0 else KV.get(progressKey(key,id), 0)
    fun rememberEpisode(key: String, id: String, index: Int) {
        if (!HistoryHelper.isIncognito()) KV.put(progressKey(key,id), index)
    }
}
