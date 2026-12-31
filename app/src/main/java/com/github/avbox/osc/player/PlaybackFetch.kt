package com.github.avbox.osc.player

import android.text.TextUtils
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.github.avbox.osc.R
import com.github.avbox.osc.api.ApiConfig
import com.github.avbox.osc.api.AutoComments
import com.github.avbox.osc.api.CommentLookup
import com.github.avbox.osc.api.CommentRoute
import com.github.avbox.osc.api.DanmakuApi
import com.github.avbox.osc.io.FileUtils
import com.github.avbox.osc.player.engine.MediaSources
import com.github.avbox.osc.player.engine.SourcePolicy
import com.github.avbox.osc.player.state.DanmuMatchStatus
import com.github.avbox.osc.sourcedata.SourceViewModel
import com.github.avbox.osc.util.AppLog
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

class PlaybackFetch(private val controller: PlaybackController) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var sourceViewModel: SourceViewModel? = null
    private var collectJob: Job? = null
    private var danmuJob: Job? = null
    private var siteDanmu: String? = null
    private var automatic: AutoComments? = null
    private var danmuGeneration = 0
    internal var matchStatus by mutableStateOf(DanmuMatchStatus.IDLE)
        private set

    internal fun clearMatchStatus() {
        matchStatus = DanmuMatchStatus.IDLE
    }

    fun init() {
        val vm = SourceViewModel()
        sourceViewModel = vm
        collectJob = scope.launch {
            vm.playResult.flow.collect { info -> handlePlayResult(info) }
        }
    }

    fun release() {
        cancelPlayRequest()
        collectJob?.cancel()
        collectJob = null
        danmuJob?.cancel()
        danmuJob = null
        clearMatchStatus()
        automatic = null
        danmuGeneration++
    }

    fun deliver(info: JSONObject?) {
        if (collectJob?.isActive != true) return
        handlePlayResult(info)
    }

    fun sourceViewModel(): SourceViewModel? = sourceViewModel

    fun cancelPlayRequest() {
        sourceViewModel?.cancelPlayRequest()
    }

    private fun handlePlayResult(info: JSONObject?) {
        val prepareOnly = controller.isCastPrepareOnly()
        if (info == null) {
            if (!prepareOnly) controller.publishQuality(null)
        }
        if (info != null) {
            try {
                if (controller.isStalePlayResult(info)) {
                    AppLog.i("echo-ignore stale play result")
                    return
                }
                val view = controller.viewBridge()
                if (view != null && controller.isSwitchStopPending()) {
                    AppLog.i("echo-ignore play result while source switching")
                    return
                }
                controller.markSiteResponse()
                controller.cancelResolvePlayUrlTimeout()
                if (!prepareOnly) controller.publishQuality(info)
                controller.setWebPlayUrl(null)
                controller.setProgressKey(info.optString("proKey", null))
                val parse = info.optString("parse", "1") == "1"
                val jx = info.optString("jx", "0") == "1"
                controller.setPlaySubtitle(info.optString("subt", ""))
                controller.setPlayLyric(PlaybackLyrics.from(info).orEmpty())
                controller.setLyricCacheKey(info.optString("lyricKey", null))
                if (TextUtils.isEmpty(controller.lyricCacheKey()) && !TextUtils.isEmpty(controller.progressKey())) {
                    controller.setLyricCacheKey(controller.progressKey() + "-lyric")
                }
                val subtitles = info.optJSONArray("subs")
                if (subtitles != null && TextUtils.isEmpty(controller.playSubtitle())) {
                    for (i in 0 until subtitles.length()) {
                        val obj = subtitles.optJSONObject(i) ?: continue
                        if (PlaybackLyrics.isLyricSubtitle(obj)) continue
                        val subtitle = getSubtitleUrl(obj)
                        if (subtitle.isEmpty()) continue
                        controller.setPlaySubtitle(subtitle)
                        break
                    }
                }
                controller.setSubtitleCacheKey(info.optString("subtKey", null))
                val lyricPick = controller.playLyric()
                AppLog.i(
                    "echo-lyric pick: " + if (lyricPick.isNullOrEmpty()) {
                        "none"
                    } else if (lyricPick.startsWith("data:")) {
                        "inline len=" + lyricPick.length
                    } else {
                        "remote"
                    }
                )
                val playUrl = info.optString("playUrl", "")
                val flag = info.optString("flag")
                val rawUrl = info.opt("url")
                var url = if (rawUrl is JSONArray) rawUrl.toString() else rawUrl?.toString() ?: "null"
                if (url.startsWith("[") && view != null) {
                    url = view.firstUrlByArray(url)
                }
                var artwork = info.optString("artwork", "")
                if (TextUtils.isEmpty(artwork)) artwork = info.optString("cover", "")
                val vod = controller.vod()
                if (TextUtils.isEmpty(artwork) && !TextUtils.isEmpty(controller.playLyric()) && vod != null) {
                    artwork = vod.pic ?: ""
                }
                controller.setCurrentArtwork(artwork)
                if (view != null) view.setArtwork(artwork)
                val msg = info.optString("msg", "")
                if (!TextUtils.isEmpty(msg)) {
                    controller.handleResolvePlayUrlFailed(msg)
                    return
                }
                if (controller.sourceBean()?.isPythonSpider() == true && playUrl.isBlank() &&
                    (url.isBlank() || url == "null" || url == "[]")
                ) {
                    controller.handleResolvePlayUrlFailed(PlaybackController.str(R.string.player_play_url_empty))
                    return
                }
                val iso = MediaSources.isIsoFormat(info.optString("format", "")) || MediaSources.isIsoUri(url)
                if (iso) AppLog.i("echo-iso-play: format=" + info.optString("format", ""))
                controller.setUserPickedLine(false)
                controller.setWebUserAgent(null)
                controller.setWebHeaderMap(null)
                val extracted = PlaybackController.extractHeaders(info)
                val headers = if (iso) MediaSources.withIsoHeader(extracted) else extracted
                if (headers != null) {
                    controller.setWebHeaderMap(headers)
                    val ua = PlaybackController.headerValue(headers, "user-agent")
                    controller.setWebUserAgent(if (ua == null) null else ua.trim { it <= ' ' })
                }
                if (parse || jx) {
                    val userJxList = (playUrl.isEmpty() && (ApiConfig.get().vipParseFlags ?: mutableListOf()).contains(flag)) || jx
                    controller.initParse(flag, userJxList, playUrl, url)
                } else {
                    if (view != null) view.showParse(false)
                    if (view != null) controller.playUrl(playUrl + url, headers)
                }
                if (!prepareOnly) {
                    val content = sequenceOf("danmaku", "danmu")
                        .map { info.optString(it, "").trim() }
                        .firstOrNull { it.isNotBlank() && it !in listOf("null", "[]", "{}", "0", "false") }
                    siteDanmu = content
                    if (content != null) {
                        danmuJob?.cancel()
                        danmuJob = null
                        automatic = null
                        danmuGeneration++
                        if (DanmakuApi.canSearch() && DanmakuApi.preferredSeries(DanmakuApi.seriesKey(vod)) != null &&
                            controller.playDanmu().isNullOrBlank()) {
                            requestDanmuIfMissing(resolved = url, fallback = content)
                        } else showSiteDanmu(content, url)
                    } else requestDanmuIfMissing(resolved = url)
                }
            } catch (th: Throwable) {
                AppLog.e("PlaybackFetch", "echo-player-resolve-failure", th)
                controller.handleResolvePlayUrlFailed(PlaybackController.str(R.string.player_get_info_error))
            }
        } else {
            controller.handleResolvePlayUrlFailed(PlaybackController.str(R.string.player_get_info_error))
        }
    }

    private fun getSubtitleUrl(obj: JSONObject?): String {
        if (obj == null) return ""
        val format = obj.optString("format", "")
        val name = obj.optString("name", PlaybackController.str(R.string.player_menu_subtitle))
        var ext = ".srt"
        if ("text/x-ssa" == format) {
            ext = ".ass"
        } else if ("text/vtt" == format) {
            ext = ".vtt"
        } else if ("text/lrc" == format) {
            ext = ".lrc"
        }
        val filename = name + if (name.lowercase(Locale.ROOT).endsWith(ext)) "" else ext
        var url = obj.optString("url", "")
        val data = obj.optString("data", "")
        if (!TextUtils.isEmpty(data) && (TextUtils.isEmpty(url) || SourcePolicy.isLocalProxyUrl(url))) {
            url = "data:text/plain;base64," + Base64.encodeToString(data.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
            val view = controller.viewBridge()
            return if (view == null) url else "$url#" + view.encodeUrl(filename)
        }
        if (TextUtils.isEmpty(url) || FileUtils.hasExtension(url)) return url
        val view = controller.viewBridge()
        return if (view == null) url else "$url#" + view.encodeUrl(filename)
    }

    internal fun resetDanmu() {
        danmuJob?.cancel()
        danmuJob = null
        clearMatchStatus()
        automatic = null
        danmuGeneration++
        DanmakuApi.cancel()
        siteDanmu = null
        controller.onDanmuChecked(null)
    }

    internal fun rebindDanmu() {
        val saved = controller.playDanmu()
        val auto = automatic
        when {
            saved.isNullOrBlank() -> {
                checkDanmu("", null)
                requestDanmuIfMissing()
            }
            saved == siteDanmu -> showSiteDanmu(saved, controller.webPlayUrl())
            auto != null && saved == auto.content -> showAutomatic(auto, controller.webPlayUrl())
            else -> checkDanmu(saved, null)
        }
    }

    private fun showSiteDanmu(content: String, resolved: String?, tried: Set<CommentRoute> = emptySet()) {
        val key = controller.progressKey()
        val generation = danmuGeneration
        checkDanmu(content) {
            if (generation == danmuGeneration && key == controller.progressKey() && content == controller.playDanmu()) {
                siteDanmu = null
                controller.onDanmuChecked(null)
                requestDanmuIfMissing(resolved = resolved, tried = tried)
            }
        }
    }

    private fun showAutomatic(result: AutoComments, page: String?) {
        val key = controller.progressKey()
        val generation = danmuGeneration
        automatic = result
        checkDanmu(result.content) {
            if (generation == danmuGeneration && key == controller.progressKey() &&
                result === automatic && result.content == controller.playDanmu()) {
                controller.onDanmuChecked(null)
                automatic = null
                danmuJob = null
                val backup = siteDanmu
                if (backup != null && backup != result.content) showSiteDanmu(backup, page, result.attempted)
                else requestDanmuIfMissing(resolved = page, tried = result.attempted)
            }
        }
    }

    internal fun danmuSourceLabel(): Int? {
        val content = controller.playDanmu()?.takeIf { it.isNotBlank() } ?: return null
        val matched = automatic
        if (matched != null && matched.content == content) {
            return when (matched.attempted.lastOrNull()) {
                CommentRoute.LOCAL_PAGE, CommentRoute.LOCAL_NAME -> R.string.dm_local
                CommentRoute.DIRECT, CommentRoute.PLATFORM -> R.string.dm_platform
                CommentRoute.CUSTOM -> R.string.dm_custom
                CommentRoute.BUILTIN -> R.string.dm_builtin
                null -> R.string.danmu_auto_fast
            }
        }
        return if (content == siteDanmu) R.string.dm_source_site else R.string.dm_manual
    }

    internal fun requestDanmuIfMissing(
        onStart: Boolean = false,
        resolved: String? = null,
        tried: Set<CommentRoute> = emptySet(),
        fallback: String? = null,
        rematch: ((Boolean) -> Unit)? = null,
    ) {
        val original = controller.playDanmu()
        val vod = controller.vod()
        if (controller.isCastPrepareOnly() || !DanmakuApi.canSearch() || vod == null) {
            rematch?.invoke(false)
            return
        }
        if (rematch == null) {
            if (!original.isNullOrBlank() || danmuJob?.isActive == true || (onStart && danmuJob != null)) return
        } else {
            // Keep the current feed visible until the replacement has matched.
            danmuJob?.cancel()
            DanmakuApi.cancel()
        }
        val series = controller.currentSeries(vod.playFlag, vod.playIndex)
        val key = controller.progressKey()
        val pageUrl = resolved ?: controller.webPlayUrl()
        val generation = ++danmuGeneration
        matchStatus = DanmuMatchStatus.SEARCHING
        danmuJob = scope.launch {
            var matched = false
            try {
                if (rematch == null && tried.isEmpty()) {
                    kotlinx.coroutines.delay(250L)
                    if (generation != danmuGeneration || key != controller.progressKey() ||
                        !controller.playDanmu().isNullOrBlank() || !DanmakuApi.canSearch()) return@launch
                }
                val page = com.github.avbox.osc.api.PlatformPage.parse(series?.url)?.url ?: pageUrl
                val episode = com.github.avbox.osc.api.DanmuMatches.episodeLabel(vod, series?.name)
                val seriesKey = DanmakuApi.seriesKey(vod)
                suspend fun lookup() = DanmakuApi.nextComments(vod.name, episode, page,
                    allowRemote = controller.sourceBean()?.isDanmakuEnabled() != false, tried = tried,
                    yearHint = vod.year, seriesKey = seriesKey, preferredOnly = fallback != null)
                var result = lookup()
                if (result == CommentLookup.Unavailable && rematch == null && tried.isEmpty()) {
                    matchStatus = DanmuMatchStatus.UNAVAILABLE
                    kotlinx.coroutines.delay(3000L)
                    if (generation != danmuGeneration || key != controller.progressKey() ||
                        !controller.playDanmu().isNullOrBlank() || !DanmakuApi.canSearch()) return@launch
                    matchStatus = DanmuMatchStatus.SEARCHING
                    result = lookup()
                }
                val current = controller.playDanmu()
                val superseded = if (rematch == null) !current.isNullOrBlank() else original != current
                if (generation != danmuGeneration || key != controller.progressKey() ||
                    superseded || !DanmakuApi.canSearch()) return@launch
                if (result !is AutoComments && fallback != null) {
                    showSiteDanmu(fallback, page)
                    return@launch
                }
                when (result) {
                    is AutoComments -> {
                        showAutomatic(result, page)
                        matched = true
                    }
                    CommentLookup.Unavailable -> matchStatus = DanmuMatchStatus.UNAVAILABLE
                    CommentLookup.Empty -> clearMatchStatus()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.d("PlaybackFetch", "Auto danmu failed: " + e.javaClass.simpleName)
            } finally {
                if (generation == danmuGeneration && matchStatus == DanmuMatchStatus.SEARCHING) clearMatchStatus()
                rematch?.invoke(matched)
            }
        }
    }

    private fun checkDanmu(danmaku: String, onFailed: Runnable?) {
        // Keep the result even if playback temporarily has no attached page.
        controller.onDanmuChecked(danmaku)
        controller.viewBridge()?.checkDanmu(danmaku, onFailed)
    }
}
