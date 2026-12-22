package com.github.avbox.osc.ui.page

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.avbox.osc.R
import com.github.avbox.osc.api.TmdbCharts
import com.github.avbox.osc.api.parseChart
import com.github.avbox.osc.bean.ChartFeed
import com.github.avbox.osc.bean.PlatformFilter
import com.github.avbox.osc.bean.ChartPage
import com.github.avbox.osc.bean.ChartTitle
import com.github.avbox.osc.util.TmdbImages
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal enum class ChartStatus { LOADING, READY, DISABLED, UNCONFIGURED, FAILED, EMPTY, STALE }

internal data class ChartState(
    val feed: ChartFeed,
    val epoch: Int,
    val status: ChartStatus = ChartStatus.LOADING,
    val items: List<ChartTitle> = emptyList(),
    val page: Int = 0,
    val more: Boolean = false,
    val appending: Boolean = false,
    val appendError: Boolean = false,
    val filter: PlatformFilter? = null,
) {
    fun withPage(next: ChartPage, stale: Boolean): ChartState {
        val merged = (items + next.items).distinctBy { it.type to it.id }
        val status = when {
            merged.isEmpty() -> ChartStatus.EMPTY
            stale -> ChartStatus.STALE
            else -> ChartStatus.READY
        }
        return copy(
            items = merged, page = page + 1, status = status,
            more = next.more && merged.size > items.size, appending = false, appendError = false,
        )
    }
}

internal class ChartViewModel(
    private val charts: TmdbCharts = TmdbCharts(),
    private val enabled: () -> Boolean = TmdbImages::enabled,
    private val configured: () -> Boolean = { TmdbImages.apiKey().isNotBlank() },
) : ViewModel() {
    val epoch = TmdbImages.configEpoch
    private val _state = MutableStateFlow(ChartState(ChartFeed.TODAY, -1))
    val state = _state.asStateFlow()
    private var job: Job? = null
    private var openedAt = 0L

    fun open(feed: ChartFeed, revision: Int, refresh: Boolean = false, filter: PlatformFilter? = null) {
        val current = _state.value
        val now = System.currentTimeMillis()
        if (!refresh && current.feed == feed && current.epoch == revision && current.filter == filter) {
            if (job?.isActive == true) return
            val retry = current.status in listOf(ChartStatus.FAILED, ChartStatus.STALE, ChartStatus.EMPTY)
            val lifetime = if (retry) 30_000L else 20 * 60_000L
            if (now - openedAt in 0 until lifetime) return
        }
        openedAt = now
        job?.cancel()
        val initial = ChartState(feed, revision, filter = filter)
        _state.value = when {
            !enabled() -> initial.copy(status = ChartStatus.DISABLED)
            !configured() -> initial.copy(status = ChartStatus.UNCONFIGURED)
            else -> initial
        }
        if (_state.value.status == ChartStatus.LOADING) request(initial, refresh)
    }

    fun next() {
        val current = _state.value
        if (!current.more || current.appending) return
        _state.value = current.copy(appending = true, appendError = false)
        request(current, false)
    }

    private fun request(start: ChartState, refresh: Boolean) {
        job = viewModelScope.launch {
            val result = requests.withPermit {
                charts.load(start.feed, start.page + 1, start.epoch, refresh, start.filter)
            }
            _state.value = when {
                result != null -> start.withPage(result.page, result.stale)
                start.items.isEmpty() -> start.copy(status = ChartStatus.FAILED)
                else -> start.copy(appending = false, appendError = true)
            }
        }
    }

    suspend fun picks(context: Context, feed: ChartFeed): List<ChartTitle> = try {
        withContext(Dispatchers.IO) {
            val platforms = platformPicks(context)
            when {
                feed.network > 0 || feed.isTopic -> platforms[feed].orEmpty()
                feed == ChartFeed.VARIETY -> platforms[ChartFeed.MANGO].orEmpty()
                feed == ChartFeed.SERIES || feed == ChartFeed.TOP_SERIES -> {
                    val index = if (feed == ChartFeed.SERIES) 0 else 1
                    ChartFeed.platforms.mapNotNull { platforms[it]?.getOrNull(index) }.distinctBy { it.id }
                }
                else -> {
                    val catalog = BrandStore.load(context.applicationContext)
                    val films = catalog.items.mapNotNull { brand ->
                        brand.works.firstOrNull { it.type == "movie" && it.poster.isNotEmpty() }
                    }.distinctBy { it.id }.map { ChartTitle(it.id, it.type, it.title, it.year, it.poster, it.score) }
                    when (feed) {
                        ChartFeed.TOP_MOVIES -> films.sortedBy { it.year }
                        ChartFeed.WEEK -> films.sortedByDescending { it.year }
                        ChartFeed.TODAY -> ChartFeed.platforms.mapNotNull { platforms[it]?.firstOrNull() }.zip(films)
                            .flatMap { listOf(it.first, it.second) }.ifEmpty { films }
                        else -> films
                    }.take(30)
                }
            }
        }
    } catch (cancel: kotlinx.coroutines.CancellationException) {
        throw cancel
    } catch (_: Exception) {
        emptyList()
    }

    companion object {
        private val requests = Semaphore(3)
        private var savedPicks: Map<ChartFeed, List<ChartTitle>>? = null

        @Synchronized
        private fun platformPicks(context: Context): Map<ChartFeed, List<ChartTitle>> =
            savedPicks ?: context.resources.openRawResource(R.raw.platform_picks).bufferedReader().use {
                parsePlatformPicks(it.readText()).also { data -> savedPicks = data }
            }
    }
}

internal fun parsePlatformPicks(json: String): Map<ChartFeed, List<ChartTitle>> {
    val root = JsonParser.parseString(json).asJsonObject
    val feeds = ChartFeed.platforms + ChartFeed.charts.filter { it.isTopic }
    return feeds.associateWith { feed ->
        val key = if (feed.isTopic) feed.name else feed.network.toString()
        val rows = root.getAsJsonArray(key) ?: return@associateWith emptyList()
        parseChart("""{"results":$rows}""", feed, 1).items
    }
}

private val movies = Regex("电影|電影|影片|院线|院線|movie|film", RegexOption.IGNORE_CASE)
private val shows = Regex("电视剧|電視劇|剧集|劇集|连续剧|連續劇|热播剧|熱播劇|国产剧|國產劇|tv|series", RegexOption.IGNORE_CASE)
private val ranked = Regex("榜|排行|排名|top|rank", RegexOption.IGNORE_CASE)
private val popular = Regex("热门|熱門|热播|熱播|热度|熱度|热映|熱映|人气|人氣|流行|popular|trending", RegexOption.IGNORE_CASE)
private val topRated = Regex("高分|口碑|评分|評分|top\\s*250", RegexOption.IGNORE_CASE)

internal fun chartPartitionScore(feed: ChartFeed, name: String): Int {
    if (feed.network > 0 || feed.isTopic) return 0
    if (feed == ChartFeed.VARIETY) return if ("综艺" in name || "綜藝" in name) 1 else 0
    val isMovie = movies.containsMatchIn(name)
    val isSeries = shows.containsMatchIn(name)
    val chart = ranked.containsMatchIn(name)
    val hot = popular.containsMatchIn(name)
    val top = topRated.containsMatchIn(name)
    if (feed.type == null) return when {
        feed == ChartFeed.WEEK && chart -> 5
        hot && chart -> 4
        hot && !isMovie && !isSeries -> 3
        chart -> 2
        hot -> 1
        else -> 0
    }
    if (feed.type == "movie" && !isMovie || feed.type == "tv" && !isSeries) return 0
    val ratings = feed == ChartFeed.TOP_MOVIES || feed == ChartFeed.TOP_SERIES
    return when {
        ratings && top || !ratings && hot -> 4
        chart -> 3
        hot || top -> 2
        else -> 1
    }
}

internal fun chartPartition(feed: ChartFeed, sections: List<HomeViewModel.Partition>): HomeViewModel.Partition? =
    sections.filter { it.state != HomeViewModel.PartitionState.Empty && it.state != HomeViewModel.PartitionState.Error }
        .maxByOrNull { chartPartitionScore(feed, it.sort.name.orEmpty()) }
        ?.takeIf { chartPartitionScore(feed, it.sort.name.orEmpty()) > 0 }
