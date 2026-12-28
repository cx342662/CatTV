package com.github.avbox.osc.player.danmu

import android.graphics.Typeface
import android.os.Build
import android.text.TextUtils
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.github.avbox.osc.api.DanmakuApi
import com.github.avbox.osc.bean.Danmu
import com.github.avbox.osc.util.DanmuStyle
import com.github.avbox.osc.player.DANMU_OFFSET_LIMIT
import com.github.avbox.osc.player.PlayerKernelView
import com.github.avbox.osc.player.controller.PlayerControlApi
import com.github.avbox.osc.player.core.PlayState
import com.github.avbox.osc.util.DanmuSettingsState
import com.github.avbox.osc.util.AppLog
import master.flame.danmaku.danmaku.model.android.DanmakuContext
import master.flame.danmaku.ui.widget.DanmakuView
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

private const val DANMU_FONT_WEIGHT = 500
private const val DANMU_PLACEHOLDER_MAX_COUNT = 2
private const val DANMU_PLACEHOLDER_MAX_RETRY = 1
private const val DANMU_PLACEHOLDER_RETRY_BASE_MS = 1200L

class DanmuLoadController(
    private var videoView: PlayerKernelView?,
    private val controller: PlayerControlApi?,
    private val danmuView: DanmakuView?,
) {

    fun interface LoadCallback {
        fun onFailed()
    }

    private val danmakuContext: DanmakuContext = DanmakuContext.create()

    private val danmuTypeface: Typeface by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Typeface.create(Typeface.DEFAULT, DANMU_FONT_WEIGHT, false)
        } else {
            Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
    }

    // Cache only the current feed. Render objects contain the timer and must never be reused.
    private var comments: Danmu? = null
    private var appliedStyle: DanmuStyle? = null
    private var offsetMs = 0

    fun setOffset(value: Int) {
        offsetMs = value.coerceIn(-DANMU_OFFSET_LIMIT, DANMU_OFFSET_LIMIT)
        controller?.getUiState()?.danmuOffsetMs = offsetMs
        videoView?.setDanmuOffset(offsetMs)
    }

    private val loadSeq = AtomicInteger()
    private var executor: ExecutorService? = null
    private var danmuText: String = ""
    private var danmuTitle: String = ""
    private var danmuEpisode: String = ""
    private var startedSeq: Int = -1
    private var pendingPrepare: Boolean = false
    var temporarilyClosed by mutableStateOf(false)
        private set
    private var placeholderRetryCount: Int = 0

    private var overlayHidden: Boolean = false
    private var inPictureInPicture = false
    private var loadCallback: LoadCallback? = null

    init {
        danmakuContext.updateMethod = 0
        videoView?.setDanmuView(danmuView)
        videoView?.setDanmuOffset(offsetMs)
        applySettings(false)
    }

    fun setVideoView(videoView: PlayerKernelView?) {
        this.videoView = videoView
        if (videoView != null && danmuView != null) {
            videoView.setDanmuView(danmuView)
            videoView.setDanmuOffset(offsetMs)
        }
    }

    fun applySettings(reload: Boolean) {
        if (danmuView == null) return
        val config = DanmuSettingsState.config
        val style = config.style
        val old = appliedStyle
        if (style != old) {
            danmakuContext.configureStyle(style, old, danmuView, danmuTypeface)
            appliedStyle = style
        }
        if (comments != null && (reload || (old != null && style.requiresRebuild(old)))) pendingPrepare = true
        if (!config.open) {
            videoView?.stopDanmuClock()
            danmuView.pause()
            setViewVisible(false)
            controller?.setHasDanmu(danmuText.isNotEmpty())
            return
        }
        // A pending network load takes the newest style when it completes.
        if (pendingPrepare && comments != null && !temporarilyClosed && isVideoReady()) prepare(danmuText)
    }

    fun check(danmu: String?) {
        check(danmu, "", "")
    }

    fun check(danmu: String?, title: String?, episode: String?) {
        check(danmu, title, episode, null)
    }

    fun check(danmu: String?, title: String?, episode: String?, callback: LoadCallback?) {
        loadSeq.incrementAndGet()
        startedSeq = -1
        pendingPrepare = false
        controller?.getUiState()?.danmuCount = 0
        comments = null
        if (title.orEmpty() != danmuTitle || episode.orEmpty() != danmuEpisode) setOffset(0)
        loadCallback = callback
        temporarilyClosed = false
        placeholderRetryCount = 0
        danmuText = if (danmu.isNullOrEmpty()) "" else danmu.trim { it <= ' ' }
        danmuTitle = if (title.isNullOrEmpty()) "" else title
        danmuEpisode = if (episode.isNullOrEmpty()) "" else episode
        releaseView()
        val hasDanmu = !TextUtils.isEmpty(danmuText)
        controller?.setHasDanmu(hasDanmu)
        if (!hasDanmu || !DanmuSettingsState.config.open) {
            setViewVisible(false)
            return
        }
        setViewVisible(true)
        if (!isVideoReady()) {
            pendingPrepare = true
            return
        }
        prepare(danmuText)
    }

    fun startIfReady() {
        if (temporarilyClosed) return
        if (pendingPrepare && !TextUtils.isEmpty(danmuText) && DanmuSettingsState.config.open && isVideoReady()) {
            pendingPrepare = false
            prepare(danmuText)
            return
        }
        startIfReady(loadSeq.get())
    }

    fun reset() {
        comments = null
        setOffset(0)
        temporarilyClosed = false
        placeholderRetryCount = 0
        danmuText = ""
        danmuTitle = ""
        danmuEpisode = ""
        pendingPrepare = false
        loadCallback = null
        loadSeq.incrementAndGet()
        startedSeq = -1
        controller?.getUiState()?.danmuCount = 0
        controller?.setHasDanmu(false)
        releaseView()
    }

    fun close() {
        DanmakuApi.cancel()
        loadSeq.incrementAndGet()
        startedSeq = -1
        pendingPrepare = false
        placeholderRetryCount = 0
        releaseView()
    }

    fun setDisplayEnabled(enabled: Boolean) {
        if (enabled && DanmuSettingsState.config.open && !temporarilyClosed) return
        DanmuSettingsState.open = enabled
        temporarilyClosed = false
        controller?.setHasDanmu(danmuText.isNotEmpty())
        if (!enabled) {
            videoView?.stopDanmuClock()
            danmuView?.pause()
            setViewVisible(false)
            return
        }
        if (pendingPrepare && comments != null) {
            startIfReady()
            return
        }
        applySettings(false)
        val view = videoView
        val danmu = danmuView
        if (view != null && danmu != null && danmu.isPrepared && !pendingPrepare) {
            danmu.seekTo(view.danmuPosition(view.currentPosition))
            setViewVisible(true)
            if (view.isPlaying) {
                danmu.start(view.danmuPosition(view.currentPosition))
                view.startDanmuClock()
            }
        } else {
            pendingPrepare = !TextUtils.isEmpty(danmuText)
            startIfReady()
        }
    }

    fun toggle(): Boolean {
        if (!DanmuSettingsState.config.open) {
            setDisplayEnabled(true)
            return true
        }
        if (temporarilyClosed) {
            temporarilyClosed = false
            reloadForPlayback()
            startIfReady()
            return true
        }
        temporarilyClosed = true
        close()
        return false
    }

    fun reloadForPlayback() {
        if (temporarilyClosed || danmuText.isBlank()) return
        loadSeq.incrementAndGet()
        startedSeq = -1
        placeholderRetryCount = 0
        releaseView()
        pendingPrepare = !TextUtils.isEmpty(danmuText) && DanmuSettingsState.config.open
    }

    fun setPictureInPictureMode(enabled: Boolean) {
        inPictureInPicture = enabled
        applyVisibility()
    }

    fun setOverlayHidden(hidden: Boolean) {
        if (overlayHidden == hidden) return
        overlayHidden = hidden
        if (hidden) {
            setViewVisible(false)
        } else {
            applyVisibility()
            if (!temporarilyClosed) startIfReady()
        }
    }

    private fun applyVisibility() {
        if (danmuView == null) return
        setViewVisible(!TextUtils.isEmpty(danmuText) || pendingPrepare || danmuView.isPrepared)
    }

    private fun setViewVisible(visible: Boolean) {
        val view = danmuView ?: return
        if (!visible) {
            view.animate().cancel()
            view.alpha = 1f
        }
        // Keep the displayer measured while the buffering overlay is covering the video.
        val show = visible && DanmuSettingsState.config.canDisplay(inPictureInPicture, temporarilyClosed, overlayHidden)
        view.visibility = if (show) View.VISIBLE else View.INVISIBLE
    }

    fun destroy() {
        reset()
        executor?.shutdownNow()
        executor = null
    }

    private fun prepare(danmu: String) {
        if (TextUtils.isEmpty(danmu)) return
        pendingPrepare = false
        val seq = loadSeq.incrementAndGet()
        startedSeq = -1
        AppLog.i("echo-danmu load title: " + safeLog(danmuTitle) + ", episode: " + safeLog(danmuEpisode) + ", source: " + sourceSummary(danmu))
        var worker = executor
        if (worker == null || worker.isShutdown) {
            worker = Executors.newSingleThreadExecutor()
            executor = worker
        }
        val fromSite = loadCallback != null
        val cached = comments
        worker.execute {
            val feed = try {
                cached ?: DanmakuXmlParser(danmu, { seq != loadSeq.get() }, fromSite, randomColor = false).danmu
            } catch (e: Exception) {
                AppLog.d("DanmuLoadController", "Parser failed: " + e.javaClass.simpleName)
                danmuView?.post {
                    if (seq != loadSeq.get()) return@post
                    setViewVisible(false)
                    notifyLoadFailed(seq)
                }
                return@execute
            }
            if (seq != loadSeq.get()) return@execute
            val danmuCount = feed.getData().size
            AppLog.i("echo-danmu parsed count: $danmuCount")
            val view = danmuView ?: return@execute
            view.post {
                if (seq != loadSeq.get()) return@post
                try {
                    view.release()
                    if (danmuCount <= 0) {
                        AppLog.e("echo-danmu empty after parse")
                        setViewVisible(false)
                        notifyLoadFailed(seq)
                        return@post
                    }
                    if (retryPlaceholderLoad(seq, danmu, danmuCount)) return@post
                    placeholderRetryCount = 0
                    comments = feed
                    pendingPrepare = false
                    if (!DanmuSettingsState.config.open) {
                        pendingPrepare = true
                        return@post
                    }
                    videoView?.setDanmuView(view)
                    val renderer = DanmakuXmlParser(null, { seq != loadSeq.get() }, cached = feed)
                    view.enableDanmakuDrawingCache(!DanmuSettingsState.config.style.effects.enabled)
                    view.prepare(renderer, danmakuContext)
                    controller?.getUiState()?.danmuCount = danmuCount
                    // A site may serve a couple of status messages while its real feed is unavailable.
                    if (danmuCount <= DANMU_PLACEHOLDER_MAX_COUNT) notifyLoadFailed(seq)
                    else clearLoadCallback(seq)
                    setViewVisible(DanmuSettingsState.config.open)
                    videoView?.startDanmuClock()
                    startIfReady(seq)
                    view.postDelayed({ startIfReady(seq) }, 300)
                    view.postDelayed({ startIfReady(seq) }, 1000)
                } catch (th: Throwable) {
                    AppLog.e("echo-danmu prepare error: " + th.message)
                    setViewVisible(false)
                    notifyLoadFailed(seq)
                }
            }
        }
    }

    private fun retryPlaceholderLoad(seq: Int, danmu: String, count: Int): Boolean {
        if (loadCallback == null || !danmu.startsWith("http")) return false
        if (count > DANMU_PLACEHOLDER_MAX_COUNT) return false
        if (placeholderRetryCount >= DANMU_PLACEHOLDER_MAX_RETRY) return false
        val view = danmuView ?: return false
        placeholderRetryCount++
        val delayMs = DANMU_PLACEHOLDER_RETRY_BASE_MS * placeholderRetryCount
        AppLog.i("echo-danmu placeholder retry=$placeholderRetryCount delay=$delayMs count=$count")
        view.postDelayed({
            if (seq != loadSeq.get()) return@postDelayed
            prepare(danmu)
        }, delayMs)
        return true
    }

    private fun clearLoadCallback(seq: Int) {
        if (seq == loadSeq.get()) loadCallback = null
    }

    private fun notifyLoadFailed(seq: Int) {
        if (seq != loadSeq.get() || loadCallback == null) return
        val callback = loadCallback
        loadCallback = null
        callback?.onFailed()
    }

    private fun startIfReady(seq: Int) {
        val view = videoView
        val danmu = danmuView
        if (seq != loadSeq.get()
            || temporarilyClosed
            || seq == startedSeq
            || view == null
            || !view.isPlaying
            || danmu == null
            || !danmu.isPrepared
            || !DanmuSettingsState.config.open
        ) {
            return
        }
        val position = view.danmuPosition(view.currentPosition)
        setViewVisible(true)
        danmu.seekTo(position)
        danmu.start(position)
        view.startDanmuClock()
        startedSeq = seq
        AppLog.i("echo-danmu start at: $position")
    }

    private fun isVideoReady(): Boolean {
        val view = videoView ?: return false
        val state = view.playState
        return state == PlayState.PREPARED
            || state == PlayState.BUFFERED
            || state == PlayState.PLAYING
    }

    private fun releaseView() {
        videoView?.stopDanmuClock()
        val view = danmuView ?: return
        try {
            view.release()
        } catch (th: Throwable) {
            AppLog.e("DanmuLoadController", "danmu view release failed", th)
        }
        setViewVisible(false)
    }

    private fun sourceSummary(danmu: String?): String {
        if (danmu.isNullOrEmpty()) return ""
        if (danmu.startsWith("http")) return "url"
        if (danmu.startsWith("file")) return "file"
        return "inline xml length=" + danmu.length
    }

    private fun safeLog(text: String?): String = if (text.isNullOrEmpty()) "" else text
}
