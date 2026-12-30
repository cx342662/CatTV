package com.github.avbox.osc.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.SurfaceHolder
import androidx.media3.common.Effect
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.text.Cue
import com.github.avbox.osc.player.core.CodecPreferences
import com.github.avbox.osc.player.core.KernelPlayer
import com.github.avbox.osc.player.core.PlayState
import com.github.avbox.osc.player.core.PlaybackStateMachine
import com.github.avbox.osc.player.core.PlayerDecodeKind
import com.github.avbox.osc.player.core.TrackInfo
import com.github.avbox.osc.player.core.TrackInfoBean
import com.github.avbox.osc.player.core.VideoCodecObserver
import com.github.avbox.osc.player.core.deriveKernelPlayState
import com.github.avbox.osc.player.engine.AudioCodecChoice
import com.github.avbox.osc.player.engine.PlayerEngine
import com.github.avbox.osc.player.engine.PlayerEngineConfig
import com.github.avbox.osc.player.effect.PictureEffectHost
import com.github.avbox.osc.player.effect.PictureEffects
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.AppLog
import kotlinx.coroutines.flow.StateFlow

class ExoPlayer(context: Context) : KernelPlayer(), PictureEffectHost {

    private val appContext: Context = context.applicationContext

    private var engine: PlayerEngine? = null

    val stateMachine = PlaybackStateMachine()

    private val mainHandler = Handler(Looper.getMainLooper())

    override val playState: PlayState
        get() = stateMachine.currentState

    override val stateFlow: StateFlow<PlayState>
        get() = stateMachine.state

    private var onCuesListener: OnCuesListener? = null

    private var useDiskCacheFlag = false

    var videoCodecObserver: VideoCodecObserver? = null

    private var contentKeyValue = ""

    private var awaitingPrepared = false

    private var pendingSpeed: Float? = null

    override fun initPlayer() {
        if (engine != null) return
        val config = PlayerEngineConfig(
            bufferTimes = bufferTimes(),
            adaptiveBuffering = KV.get(KVKeys.SMART_BUFFER, true),
            tunnelingRequested = KV.get(KVKeys.PLAY_TUNNEL, false),
            surfaceRender = KV.get(KVKeys.PLAY_RENDER, 1) == 1,
            pcmOnly = KV.get(KVKeys.EXO_PCM_ONLY, false),
            seamlessFrameRate = KV.get(KVKeys.EXO_SEAMLESS_FRAMERATE, false),
            uhdRecovery = KV.get(KVKeys.EXO_UHD_RECOVERY, true),
            preferAac = KV.get(KVKeys.PLAY_PREFER_AAC, false),
            dynamicScheduling = KV.get(
                KVKeys.EXO_VIDEO_DYNAMIC_SCHEDULING,
                KVKeys.EXO_VIDEO_DYNAMIC_SCHEDULING_DEFAULT,
            ),
            playbackLooper = if (PreloadManagerHolder.enabled()) PreloadManagerHolder.preloadLooper() else null,
            preloadTargetChecker = { url, headers -> PreloadManagerHolder.isPreloadTargetUrl(url, headers) },
            playCacheEnabled = { KV.get(KVKeys.PLAY_CACHE, false) },
            videoCodecObserver = videoCodecObserver,
        )
        val newEngine = PlayerEngine(appContext, config)
        engine = newEngine
        newEngine.useDiskCache = useDiskCacheFlag
        newEngine.setContentKey(contentKeyValue)
        pendingSpeed?.let { newEngine.setSpeed(it) }
        newEngine.videoSizeListener = PlayerEngine.VideoSizeListener { width, height, rotation ->
            playerEventListener?.onVideoSizeChanged(width, height)
            if (rotation > 0) {
                playerEventListener?.onInfo(MEDIA_INFO_VIDEO_ROTATION_CHANGED, rotation)
            }
        }
        newEngine.playbackStateListener = { state -> dispatchPlaybackState(state) }
        newEngine.kernelSignalListener = { dispatchKernelSignal() }
        newEngine.retryAsHlsListener = { awaitingPrepared = true }
        newEngine.addErrorListener { _, _ ->
            stateMachine.onError()
            playerEventListener?.onError()
        }
        newEngine.setOnCuesListener { cues -> onCuesListener?.onCues(cues) }
        AppLog.i("echo-m7b-engine-bridge-ready")
    }

    override fun setDataSource(path: String, headers: Map<String, String>?) {
        stateMachine.onContentReplaced()
        engine?.setDataSource(path, headers, KV.get(KVKeys.PLAYER_IS_LIVE, false))
    }

    override fun prepareAsync() {
        val current = engine ?: return
        PictureEffects.onPrepare(this, current.isTunnelingEnabled)
        current.setStartPosition(startPosition)
        if (!current.prepare()) return
        awaitingPrepared = true
        stateMachine.onPrepareRequested()
        markStartPositionApplied()
    }

    override fun start(): Boolean {
        val current = engine ?: return false
        if (!stateMachine.currentState.isInPlaybackState) return false
        current.start()
        stateMachine.onPlayRequested()
        return true
    }

    override fun pause(): Boolean {
        val current = engine ?: return false
        if (!stateMachine.currentState.isInPlaybackState) return false
        if (!current.isPlaying) return false
        current.pause()
        stateMachine.onPauseRequested()
        return true
    }

    override fun stop(): Boolean {
        val current = engine ?: return false
        if (stateMachine.currentState == PlayState.PAUSED) return false
        current.stop()
        stateMachine.onStopRequested()
        return true
    }

    override fun abortStart() {
        stateMachine.onStartAborted()
    }

    private class Pending(val target: QueuedEpisode, val source: androidx.media3.exoplayer.source.MediaSource)
    private var pending: Pending? = null
    private val boundary = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (playWhenReady || reason != Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) return
            val expected = pending ?: return
            mainHandler.post {
                if (pending === expected && engine?.player?.currentMediaItemIndex == 0 &&
                    engine?.player?.playWhenReady == false && playState != PlayState.COMPLETED) {
                    dispatchPlaybackState(Player.STATE_ENDED)
                }
            }
        }
    }

    internal fun readyForPreload(): Boolean {
        val exo = engine?.player ?: return false
        return !com.github.avbox.osc.util.PlaybackPressure.constrained() && exo.isPlaying && !exo.isCurrentMediaItemLive &&
            PreloadCachePolicy.ready(exo.duration, exo.currentPosition, exo.totalBufferedDuration, exo.playbackParameters.speed)
    }

    internal fun cancelQueuedEpisode() {
        if (pending == null) return
        val exo = engine?.player ?: return
        if (exo.currentMediaItemIndex != 0) return
        detachQueue()
        if (exo.mediaItemCount > 1) exo.removeMediaItem(1)
    }

    private fun detachQueue() {
        pending = null
        engine?.player?.let {
            it.removeListener(boundary)
            it.setPauseAtEndOfMediaItems(false)
        }
    }

    internal fun queueEpisode(key: String, url: String, headers: Map<String, String>?, start: Long): Boolean {
        val current = engine ?: return false
        val exo = current.player ?: return false
        if (exo.currentMediaItemIndex != 0 || exo.mediaItemCount != 1 || exo.isCurrentMediaItemLive ||
            exo.playbackState != Player.STATE_READY || !url.startsWith("http")) return false
        return try {
            val source = current.nextSource(url, headers) ?: return false
            val target = QueuedEpisode(key, url, headers.orEmpty().toMap(), start)
            exo.setPauseAtEndOfMediaItems(true)
            exo.addListener(boundary)
            pending = Pending(target, source)
            val metered = appContext.getSystemService(android.net.ConnectivityManager::class.java)?.isActiveNetworkMetered != false
            val seconds = KV.get(KVKeys.PRELOAD_DURATION, 60).coerceIn(1, if (metered) 10 else 20)
            exo.setPreloadConfiguration(androidx.media3.exoplayer.ExoPlayer.PreloadConfiguration(seconds * 1_000_000L))
            exo.addMediaSource(source)
            true
        } catch (_: RuntimeException) {
            if (exo.mediaItemCount > 1) exo.removeMediaItem(1)
            detachQueue()
            false
        }
    }

    internal fun holdForNext(key: String): Boolean {
        val target = pending?.target ?: return false
        if (target.key != key || !KV.get(KVKeys.SEAMLESS_NEXT, false)) return false
        engine?.player?.pause()
        return true
    }

    internal fun advanceQueued(key: String?, url: String, headers: Map<String, String>?, base: Long): Boolean {
        val next = pending ?: return false
        val current = engine ?: return false
        val exo = current.player ?: return false
        if (!KV.get(KVKeys.SEAMLESS_NEXT, false) || !next.target.matches(key, url, headers) ||
            exo.currentMediaItemIndex != 0 || exo.mediaItemCount != 2 || exo.playerError != null ||
            exo.playbackState == Player.STATE_IDLE) return false
        return try {
            val start = maxOf(base, next.target.start)
            pending = null
            current.adoptNext(url, headers, next.source, start)
            stateMachine.onContentReplaced()
            stateMachine.onPrepareRequested()
            awaitingPrepared = true
            markStartPositionApplied()
            exo.seekTo(1, start)
            exo.removeMediaItem(0)
            detachQueue()
            exo.play()
            if (awaitingPrepared && exo.playbackState == Player.STATE_READY) dispatchPlaybackState(Player.STATE_READY)
            true
        } catch (_: RuntimeException) {
            detachQueue()
            false
        }
    }

    fun stopForFrameClear() {
        engine?.stop()
    }

    override fun reset() {
        detachQueue()
        awaitingPrepared = false
        engine?.reset()
        stateMachine.onReset()
    }

    override fun release() {
        detachQueue()
        PictureEffects.onPlayerReleased(this)
        engine?.release()
        engine = null
        awaitingPrepared = false
        stateMachine.onReset()
    }

    override fun keepRenderViewOnReset(): Boolean = true

    override fun resetTrackSelection() {
        engine?.resetTrackSelection()
    }

    internal fun activeIsoDisc() = engine?.activeIsoDisc()

    internal fun switchIsoTitle(name: String): Boolean = engine?.switchIsoTitle(name) == true

    override fun seekTo(time: Long) {
        if (stateMachine.currentState == PlayState.PAUSED) {
            stateMachine.onSeekWhilePaused()
        }
        engine?.seekTo(time)
    }

    override val isPlaying: Boolean get() = engine?.isPlaying ?: false

    internal val isLiveWindow: Boolean get() = engine?.player?.isCurrentMediaItemLive == true

    internal val isRenderingMedia: Boolean get() = engine?.kernelIsPlaying == true

    override val currentPosition: Long get() = engine?.currentPosition ?: 0L

    override val duration: Long get() = engine?.duration ?: 0L

    override val bufferedPercentage: Int get() = engine?.bufferedPercentage ?: 0

    override val tcpSpeed: Long get() = engine?.tcpSpeed ?: 0L

    override val speed: Float get() = engine?.speed ?: pendingSpeed ?: 1f

    override fun setSpeed(speed: Float) {
        pendingSpeed = speed
        engine?.setSpeed(speed)
    }

    override fun setSurface(surface: Surface?) {
        engine?.setVideoSurface(surface)
    }

    override fun setDisplay(holder: SurfaceHolder?) {
        engine?.setDisplay(holder)
    }

    override fun clearDisplay() {
        engine?.clearVideoOutput()
    }

    override fun detachVideoSurface() {
        engine?.detachVideoSurface()
    }

    override fun setVolume(leftVolume: Float, rightVolume: Float) {
        engine?.setVolume(leftVolume, rightVolume)
    }

    override fun setLooping(isLooping: Boolean) {
        engine?.setLooping(isLooping)
    }

    override fun setOptions() {
        engine?.setOptions()
    }

    private fun dispatchPlaybackState(state: Int) {
        if (awaitingPrepared) {
            if (state == Player.STATE_READY) {
                awaitingPrepared = false
                stateMachine.onPrepared()
                stateMachine.onRenderingStart()
                val listener = playerEventListener ?: return
                listener.onPrepared()
                listener.onInfo(MEDIA_INFO_RENDERING_START, 0)
            }
            return
        }
        when (state) {
            Player.STATE_BUFFERING -> {
                stateMachine.onBufferingStart()
                playerEventListener?.onInfo(MEDIA_INFO_BUFFERING_START, engine?.bufferedPercentage ?: 0)
            }

            Player.STATE_READY -> {
                stateMachine.onBufferingEnd(engine?.kernelIsPlaying == true)
                playerEventListener?.onInfo(MEDIA_INFO_BUFFERING_END, engine?.bufferedPercentage ?: 0)
            }

            Player.STATE_ENDED -> {
                stateMachine.onCompletion()
                playerEventListener?.onCompletion()
            }
        }
    }

    private fun dispatchKernelSignal() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            alignKernelPlayState()
        } else {
            mainHandler.post { alignKernelPlayState() }
        }
    }

    private fun alignKernelPlayState() {
        if (awaitingPrepared) return
        when (stateMachine.currentState) {
            PlayState.IDLE, PlayState.START_ABORT, PlayState.ERROR -> return
            else -> Unit
        }
        val current = engine ?: return
        val next = deriveKernelPlayState(
            current.kernelPlayback,
            current.kernelPlayWhenReady,
            current.kernelIsPlaying,
            current.kernelSuppressed,
        ) ?: return
        if (stateMachine.alignWithKernel(next)) {
            playerEventListener?.onKernelPlayStateChanged()
        }
    }

    fun setContentKey(key: String?) {
        contentKeyValue = key ?: ""
        engine?.setContentKey(contentKeyValue)
    }

    fun setUseDiskCache(enabled: Boolean) {
        useDiskCacheFlag = enabled
        engine?.useDiskCache = enabled
    }

    fun notifyVideoOutputResolution(width: Int, height: Int) {
        engine?.notifyVideoOutputResolution(width, height)
    }

    override fun redrawVideoFrame() {
        engine?.redrawVideoFrame()
    }

    override fun applyVideoEffects(effects: List<Effect>) {
        engine?.applyVideoEffects(effects)
    }

    override fun isPictureEffectsActive(): Boolean = engine?.isPictureProfileActive ?: false

    override fun pictureBlock() = engine?.pictureBlock()

    override fun isPictureHdrSource(): Boolean = engine?.isPictureHdrSource ?: false

    val isTunnelingEnabled: Boolean
        get() = engine?.isTunnelingEnabled ?: false

    override fun getTrackInfo(): TrackInfo = engine?.getTrackInfo() ?: TrackInfo()

    override fun setTrack(track: TrackInfoBean?) {
        engine?.setTrack(track)
    }

    fun selectTrack(track: TrackInfoBean?) {
        engine?.selectTrack(track)
    }

    fun restoreTracks() {
        engine?.restoreTracks()
    }

    fun loadDefaultSubtitleTrack() {
        engine?.loadDefaultSubtitleTrack()
    }

    fun ensureSubtitleTrackSelected() {
        engine?.ensureSubtitleTrackSelected()
    }

    fun setOnCuesListener(listener: OnCuesListener?) {
        onCuesListener = listener
        engine?.setOnCuesListener(listener?.let { target -> { cues -> target.onCues(cues) } })
    }

    fun setInternalSubtitleDelay(milliseconds: Int) {
        engine?.setInternalSubtitleDelay(milliseconds)
    }

    fun droppedFrames(): Long = engine?.droppedFrames ?: 0L

    fun decoderDropPercent(): Float? = engine?.decoderDropPercent()

    fun prepareToFrameMs(): Long = engine?.firstFrameMs ?: -1L

    internal fun clickToFrameMs(): Long = engine?.clickToFrameMs ?: -1L

    internal val videoRecoveryPositionMs: Long? get() = engine?.videoRecoveryPositionMs
    internal val hasRejectedVideo: Boolean get() = engine?.decoderFallbackFormat() != null

    fun rebufferCount(): Int = engine?.rebufferCount ?: 0

    internal fun compatibleDecoder(software: Boolean): String? {
        val format = selectedVideoFormat ?: engine?.decoderFallbackFormat() ?: return null
        val mime = format.sampleMimeType ?: return null
        if (format.drmInitData != null) return null
        if (software) {
            if (com.github.avbox.osc.player.core.VideoDecodePolicy.expensive(format)) return null
            val manager = appContext.getSystemService(android.app.ActivityManager::class.java)
            val pixels = format.width.toLong() * format.height
            if (manager?.isLowRamDevice == true && (pixels > 1920L * 1080 ||
                (pixels >= 1920L * 1080 && format.frameRate > 30f))) return null
        }
        val selector = androidx.media3.exoplayer.mediacodec.MediaCodecSelector.DEFAULT
        return runCatching { selector.getDecoderInfos(mime, false, false) }.getOrNull()
            ?.firstOrNull { info ->
                (if (software) info.softwareOnly else info.hardwareAccelerated) &&
                    runCatching { info.isFormatSupported(appContext, format) }.getOrDefault(false)
            }?.name
    }

    fun baseDovi(): Boolean = engine?.baseDovi == true
    fun convertedDovi(): Boolean = engine?.convertedDovi == true

    fun videoDecoderName(): String = engine?.videoDecoderName ?: ""

    fun videoDecodeKind(): PlayerDecodeKind = engine?.videoDecodeKind ?: PlayerDecodeKind.UNKNOWN

    fun actualAudioOutput(): String? = engine?.audioOutputText

    fun activeAudioDecoder(): String? = engine?.activeAudioDecoder

    fun audioCodecChoice(): AudioCodecChoice? = engine?.audioCodecChoice

    fun audioRendererName(): String? = engine?.audioRendererName

    fun measuredFrameRate(): Float = engine?.measuredFrameRate ?: 0f

    fun sampleFrameRate() {
        engine?.sampleFrameRate()
    }

    fun setFrameRateTracking(enabled: Boolean) {
        engine?.setFrameRateTracking(enabled)
    }

    fun badgeTokens() = engine?.badgeTokens().orEmpty()
    fun badgeFilename() = engine?.badgeFilename().orEmpty()

    val selectedVideoFormat: Format?
        get() = engine?.getSelectedVideoFormat()

    val selectedAudioFormat: Format?
        get() = engine?.getSelectedAudioFormat()

    internal fun embeddedLyrics(): String? {
        val exo = engine?.player ?: return null
        if (Looper.myLooper() !== exo.applicationLooper || awaitingPrepared || !playState.isInPlaybackState) return null
        if (exo.playbackState == Player.STATE_IDLE || exo.playerError != null) return null
        return EmbeddedLyrics.read(selectedAudioFormat?.metadata)
    }

    internal fun transport() = engine?.lastTransport ?: com.github.avbox.osc.player.core.RetryPolicy.Transport.OTHER

    internal fun markPlayRequest(clockMs: Long, clickMs: Long) {
        engine?.markPlayRequest(clockMs, clickMs)
    }

    fun lastErrorKind(): Int = engine?.lastErrorKind ?: ERROR_KIND_UNKNOWN

    fun lastErrorTrackKind(): Int = engine?.lastErrorTrackKind ?: ERROR_TRACK_UNKNOWN

    fun lastErrorFormatId(): String? = engine?.lastErrorFormatId

    fun lastErrorCodeName(): String? = engine?.lastErrorCodeName

    fun lastErrorHttpStatus(): Int = engine?.lastErrorHttpStatus ?: 0

    fun lastErrorExceedsDecodeCapability(): Boolean = engine?.lastErrorExceedsDecodeCapability ?: false

    fun lastErrorTenBitFormat(): Boolean = engine?.lastErrorTenBitFormat ?: false

    private fun bufferTimes(): Int {
        val value = KV.get(KVKeys.BUFFER_TIMES, KVKeys.BUFFER_TIMES_DEFAULT)
        return value.coerceIn(1, 10)
    }

    @JvmSuppressWildcards
    fun interface OnCuesListener {
        fun onCues(cues: List<Cue>)
    }

    companion object {

        const val ERROR_KIND_UNKNOWN = 0
        const val ERROR_KIND_NETWORK = 1
        const val ERROR_KIND_DECODE = 2

        const val ERROR_TRACK_UNKNOWN = 0
        const val ERROR_TRACK_AUDIO = 1
        const val ERROR_TRACK_VIDEO = 2

        @JvmStatic
        fun setPreferSoftwareDecode(prefer: Boolean) {
            CodecPreferences.preferSoftwareDecode = prefer
        }

        @JvmStatic
        fun isPreferSoftwareDecode(): Boolean = CodecPreferences.preferSoftwareDecode
    }
}

internal data class QueuedEpisode(val key: String, val url: String, val headers: Map<String, String>, val start: Long) {
    fun matches(requestedKey: String?, path: String, requestHeaders: Map<String, String>?) =
        key == requestedKey && url == path && headers == requestHeaders.orEmpty()
}
