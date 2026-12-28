package com.github.avbox.osc.player

import android.content.Context
import com.github.avbox.osc.BuildConfig
import com.github.avbox.osc.player.motion.MpvMotion
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.SurfaceHolder
import com.github.avbox.osc.player.core.*
import com.github.avbox.osc.player.effect.PictureEffects
import com.github.avbox.osc.player.effect.PictureProfile
import com.github.avbox.osc.player.engine.FirstFrameWatchdog
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.KV
import dev.jdtech.mpv.MPVLib
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.StateFlow

class MpvPlayer(private val context: Context, private val videoRecovery: Boolean = false) : KernelPlayer() {
    private val state = PlaybackStateMachine()
    private val main = Handler(Looper.getMainLooper())
    private var mpv: MPVLib? = null

    internal fun technicalProperty(name: String): String? {
        val instance = mpv ?: return null
        return try { instance.getPropertyString(name)?.takeIf { it.isNotBlank() } }
        catch (_: Exception) { null }
    }
    // MPV decodes text independently of sub-visibility. Keep bitmap tracks on its native renderer.
    internal val subtitles = MpvSubtitleOutput { visible -> mpv?.setPropertyBoolean("sub-visibility", visible) }

    internal fun displaySubtitleText(sink: (String) -> Unit, delayMs: Int) {
        mpv?.setPropertyDouble("sub-delay", delayMs / 1000.0)
        subtitles.attach(sink, technicalProperty("sub-text").orEmpty())
    }

    private var motion: MpvMotion? = null

    private fun stopMotion() {
        motion?.close()
        motion = null
    }

    private var target = ""
    private var requestHeaders: Map<String, String> = emptyMap()
    private var playbackSpeed = 1f
    private var observer: MPVLib.EventObserver? = null
    private var surface: Surface? = null
    private var reportedWidth = 0
    private var reportedHeight = 0
    private var generation = 0
    private var requestedPlay = false
    private var activeLoad = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var prepareJob: Job? = null
    private var recoveryCheck: Job? = null
    private var colorCheck: Job? = null
    private var fileVideo: MpvVideoOutput? = null
    @Volatile private var filePicture: MpvPictureOutput? = null
    val isPictureHdrSource: Boolean get() = filePicture?.hdr == true

    fun applyPictureProfile(profile: PictureProfile) {
        val picture = filePicture ?: return
        if (Looper.myLooper() == main.looper) {
            if (activeLoad) picture.select(profile)
        } else {
            main.post { if (activeLoad && filePicture === picture) picture.select(profile) }
        }
    }

    internal var incompatibleDolbyVision = false
        private set
    internal var missingVideoOutput = false
        private set
    override val playState get() = state.currentState
    override val stateFlow: StateFlow<PlayState> get() = state.state

    override fun initPlayer() {
        if (mpv != null) return
        try {
            initializeNativePlayer()
        } catch (error: LinkageError) {
            initializationFailed(error)
        } catch (error: RuntimeException) {
            initializationFailed(error)
        }
    }

    private fun initializationFailed(error: Throwable) {
        AppLog.e("MPV initialization failed", error)
        val instance = mpv
        mpv = null
        generation++
        activeLoad = false
        requestedPlay = false
        val listener = observer
        observer = null
        if (instance != null) {
            NativeResourceCleanup.run(
                { if (listener != null) instance.removeObserver(listener) },
                { instance.detachSurface() },
                { instance.destroy() },
            ).forEach { AppLog.e("MPV failed initialization cleanup", it) }
        }
        state.onError()
        signal()
        playerEventListener?.onError()
    }

    private fun initializeNativePlayer() {
        val instance = requireNotNull(MPVLib.create(context.applicationContext)) { "MPV initialization failed" }
        mpv = instance
        MpvVideoOutput.initialOptions(videoRecovery).forEach { (name, value) ->
            val result = instance.setOptionString(name, value)
            if (result < 0) AppLog.i("MPV output option $name failed with $result")
        }
        instance.setOptionString("gpu-context", "android")
        val memory = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        // Do not send the same stream straight back to a stalled MediaCodec. On low-RAM
        // devices keep MPV's copy path and its software fallback instead of forcing 4K on CPU.
        val decoder = if (!videoRecovery) KV.get("mpv_hwdec", "mediacodec-copy")
            else if (memory?.isLowRamDevice == true) "mediacodec-copy" else "no"
        instance.setOptionString("hwdec", decoder)
        instance.setOptionString("cache", "yes")
        val requested = KV.get("mpv_cache_mb", 64)
        val budget = if (memory?.isLowRamDevice == true) minOf(requested, 32) else requested
        instance.setOptionString("demuxer-max-bytes", "${budget}MiB")
        instance.setOptionString("idle", "yes")
        instance.setOptionString("keep-open", "no")
        instance.setOptionString("input-default-bindings", "no")
        instance.setOptionString("pause", "yes")
        instance.init()
        instance.requestLogMessages("warn")
        val token = generation
        val listener = object : MPVLib.EventObserver {
            override fun event(eventId: Int) {
                main.post {
                    if (mpv !== instance || generation != token || !activeLoad) return@post
                    when (eventId) {
                        MPVLib.MpvEvent.MPV_EVENT_FILE_LOADED -> {
                            fileVideo = MpvVideoOutput(videoRecovery, decoder)
                            filePicture = MpvPictureOutput(PictureEffects.applied()) { key, value ->
                                try {
                                    instance.setPropertyString("file-local-options/$key", value)
                                } catch (_: RuntimeException) {
                                    AppLog.i("MPV picture option unavailable: $key")
                                }
                            }
                            updateVideoOutput(instance)
                            if (startPosition > 0) instance.command(arrayOf("seek", (startPosition / 1000.0).toString(), "absolute+exact"))
                            if (!videoRecovery && fileVideo?.hasDolbyVision != true && BuildConfig.MOTION_EXPERIMENT && playbackSpeed == 1f) {
                                stopMotion()
                                motion = MpvMotion(context.applicationContext, instance).also { it.start(scope) }
                            }
                            markStartPositionApplied()
                            state.onPrepared()
                            playerEventListener?.onPrepared()
                            instance.setPropertyBoolean("pause", !requestedPlay)
                            if (!requestedPlay) state.onPauseRequested()
                            reportSize()
                            if (videoRecovery && reportedWidth == 0) watchRecoveryOutput(instance)
                            AppLog.i("echo-mpv-video: codec=${instance.getPropertyString("video-codec")} hwdec=${instance.getPropertyString("hwdec-current")} format=${instance.getPropertyString("video-params/pixelformat")} primaries=${instance.getPropertyString("video-params/primaries")} gamma=${instance.getPropertyString("video-params/gamma")}")
                        }
                        MPVLib.MpvEvent.MPV_EVENT_VIDEO_RECONFIG -> {
                            updateVideoOutput(instance)
                            reportSize()
                        }
                        MPVLib.MpvEvent.MPV_EVENT_PLAYBACK_RESTART -> {
                            updateVideoOutput(instance)
                            state.onRenderingStart()
                            playerEventListener?.onInfo(MEDIA_INFO_RENDERING_START, 0)
                            signal()
                        }
                    }
                }
            }
            override fun eventEndFile(reason: Int, error: Int) {
                main.post {
                    if (mpv !== instance || generation != token || !activeLoad) return@post
                    recoveryCheck?.cancel()
                    colorCheck?.cancel()
                    stopMotion()
                    when (reason) {
                        MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_EOF -> {
                            state.onCompletion()
                            playerEventListener?.onCompletion()
                        }
                        MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_ERROR -> {
                            AppLog.i("echo-mpv-error: code=$error")
                            state.onError()
                            playerEventListener?.onError()
                        }
                    }
                    signal()
                }
            }
            override fun eventProperty(property: String) {
                if (property != "sub-text") return
                main.post {
                    if (mpv !== instance || generation != token || !activeLoad) return@post
                    subtitles.update(technicalProperty("sub-text").orEmpty())
                }
            }
            override fun eventProperty(property: String, value: Boolean) {
                main.post {
                    if (mpv !== instance || generation != token || !activeLoad || !playState.isInPlaybackState) return@post
                    if (property == "paused-for-cache") {
                        if (value) state.onBufferingStart() else state.onBufferingEnd(isPlaying)
                        playerEventListener?.onInfo(if (value) MEDIA_INFO_BUFFERING_START else MEDIA_INFO_BUFFERING_END, 0)
                        signal()
                    }
                }
            }
        }
        observer = listener
        instance.addObserver(listener)
        instance.observeProperty("paused-for-cache", MPVLib.MpvFormat.MPV_FORMAT_FLAG)
        instance.observeProperty("sub-text", MPVLib.MpvFormat.MPV_FORMAT_NONE)
        surface?.takeIf { it.isValid }?.let(instance::attachSurface)
    }

    private fun updateVideoOutput(instance: MPVLib) {
        val video = fileVideo ?: return
        val profile = instance.getPropertyInt(MpvVideoOutput.PROFILE)
        val matrix = instance.getPropertyString(MpvVideoOutput.MATRIX)
        val options = video.fileOptions(profile, matrix)
        filePicture?.onVideoOutput(video.hasDolbyVision, technicalProperty("video-params/gamma"))
        if (!video.hasDolbyVision) return
        stopMotion()
        // mpv restores file-local options on unload, including when reusing the
        // same native player for a subsequent SDR episode.
        options.forEach { (key, value) -> instance.setPropertyString("file-local-options/$key", value) }
        colorCheck?.cancel()
        colorCheck = scope.launch {
            // Recreating the decoder and VO briefly exposes the previous frame's
            // properties. Only inspect settled output with an attached surface.
            delay(2000)
            if (!activeLoad || mpv !== instance || fileVideo !== video || surface?.isValid != true) return@launch
            val vo = instance.getPropertyString("current-vo")
            val actual = instance.getPropertyString(MpvVideoOutput.MATRIX)
            AppLog.i("echo-mpv-color: profile=$profile vo=$vo matrix=$actual hwdec=${instance.getPropertyString("hwdec-current")}")
            if (video.incompatibleColor(vo, actual)) {
                incompatibleDolbyVision = true
                failOutput(instance)
            }
        }
    }

    private fun failOutput(instance: MPVLib) {
        activeLoad = false
        requestedPlay = false
        instance.setPropertyBoolean("pause", true)
        state.onError()
        playerEventListener?.onError()
    }

    // FILE_LOADED and PLAYBACK_RESTART also fire on audio-only playback. A compatibility
    // retry must produce video dimensions while the clock runs on a valid output surface.
    private fun watchRecoveryOutput(instance: MPVLib) {
        recoveryCheck?.cancel()
        recoveryCheck = scope.launch {
            val guard = FirstFrameWatchdog()
            while (activeLoad && instance === mpv && reportedWidth == 0) {
                delay(1000)
                if (!activeLoad || instance !== mpv) break
                reportSize()
                if (reportedWidth > 0) break
                if (guard.timedOut(android.os.SystemClock.elapsedRealtime(), currentPosition,
                        playing = requestedPlay && isPlaying && playState != PlayState.BUFFERING,
                        hasVideo = true, surfaceReady = surface?.isValid == true)) {
                    missingVideoOutput = true
                    failOutput(instance)
                    break
                }
            }
        }
    }

    private fun reportSize() {
        val instance = mpv ?: return
        val width = instance.getPropertyInt("dwidth") ?: 0
        val height = instance.getPropertyInt("dheight") ?: 0
        if (width > 0 && height > 0 && (width != reportedWidth || height != reportedHeight)) {
            reportedWidth = width
            reportedHeight = height
            playerEventListener?.onVideoSizeChanged(width, height)
        }
    }
    private fun signal() { playerEventListener?.onKernelPlayStateChanged() }
    override fun setDataSource(path: String, headers: Map<String, String>?) {
        subtitles.reset()
        recoveryCheck?.cancel()
        colorCheck?.cancel()
        fileVideo = null
        filePicture = null
        incompatibleDolbyVision = false
        missingVideoOutput = false
        target = path
        reportedWidth = 0
        reportedHeight = 0
        requestHeaders = HttpHeaders.toRequestHeaders(headers)
        state.onContentReplaced()
    }
    override fun prepareAsync() {
        stopMotion()
        val instance = mpv ?: return
        prepareJob?.cancel()
        activeLoad = true
        requestedPlay = true
        state.onPrepareRequested()
        signal()
        prepareJob = scope.launch {
            try {
                val certificates = withContext(Dispatchers.IO) { com.github.avbox.osc.util.MpvCertificates.prepare(context.applicationContext) }
                if (mpv !== instance) return@launch
                instance.setPropertyString("tls-ca-file", certificates.absolutePath)
                instance.setPropertyBoolean("tls-verify", true)
                instance.setPropertyBoolean("pause", true)
                val fields = requestHeaders.filter { (k, v) -> k.all { it.code in 33..126 && it != ':' } && v.all { it == '\t' || it.code in 32..126 } }
                instance.setPropertyString("http-header-fields", fields.entries.joinToString(",") { "${it.key}: ${it.value.replace("\\", "\\\\").replace(",", "\\,")}" })
                instance.setPropertyDouble("speed", playbackSpeed.toDouble())
                instance.command(arrayOf("loadfile", target, "replace"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.e("MPV prepare", e)
                state.onError()
                playerEventListener?.onError()
            }
        }
    }
    override fun start(): Boolean {
        val instance = mpv ?: return false
        if (!playState.isInPlaybackState) return false
        requestedPlay = true
        instance.setPropertyBoolean("pause", false)
        state.onPlayRequested()
        signal()
        return true
    }
    override fun pause(): Boolean {
        val instance = mpv ?: return false
        if (!playState.isInPlaybackState) return false
        requestedPlay = false
        instance.setPropertyBoolean("pause", true)
        state.onPauseRequested()
        signal()
        return true
    }
    override fun stop(): Boolean {
        filePicture = null
        subtitles.reset()
        recoveryCheck?.cancel()
        colorCheck?.cancel()
        stopMotion()
        activeLoad = false
        requestedPlay = false
        prepareJob?.cancel()
        mpv?.command(arrayOf("stop")) ?: return false
        state.onStopRequested()
        signal()
        return true
    }
    override fun reset() { stop(); state.onReset() }
    override val isPlaying get() = mpv?.getPropertyBoolean("pause") == false && playState.isInPlaybackState
    override fun seekTo(time: Long) { mpv?.command(arrayOf("seek", (time.coerceAtLeast(0) / 1000.0).toString(), "absolute+exact")) }
    override fun release() {
        filePicture = null
        subtitles.reset()
        stopMotion()
        activeLoad = false
        requestedPlay = false
        prepareJob?.cancel()
        scope.cancel()
        main.removeCallbacksAndMessages(null)
        surface = null
        generation++
        val instance = mpv
        mpv = null
        val listener = observer
        observer = null
        if (instance != null) {
            NativeResourceCleanup.run(
                { if (listener != null) instance.removeObserver(listener) },
                { instance.detachSurface() },
                { instance.destroy() },
            ).forEach { AppLog.e("MPV release cleanup", it) }
        }
        state.onReset()
    }
    override val currentPosition get() = ((mpv?.getPropertyDouble("time-pos") ?: 0.0) * 1000).toLong()
    override val duration get() = ((mpv?.getPropertyDouble("duration") ?: 0.0) * 1000).toLong()
    override val bufferedPercentage get() = if (duration <= 0) 0 else ((((mpv?.getPropertyDouble("demuxer-cache-time") ?: 0.0) * 1000) / duration) * 100).toInt().coerceIn(0, 100)
    override fun getTrackInfo(): TrackInfo {
        val instance = mpv ?: return TrackInfo()
        val result = TrackInfo()
        repeat((instance.getPropertyInt("track-list/count") ?: 0).coerceIn(0, 200)) { index ->
            val prefix = "track-list/$index/"
            val kind = instance.getPropertyString(prefix + "type")
            val bean = TrackInfoBean().apply {
                trackId = instance.getPropertyInt(prefix + "id") ?: return@repeat
                type = when (kind) { "audio" -> 1; "video" -> 2; "sub" -> 3; else -> return@repeat }
                renderId = type
                name = instance.getPropertyString(prefix + "title")?.takeIf { it.isNotBlank() }
                    ?: instance.getPropertyString(prefix + "codec").orEmpty()
                language = instance.getPropertyString(prefix + "lang")
                selected = instance.getPropertyBoolean(prefix + "selected") == true
            }
            when (bean.type) { 1 -> result.addAudio(bean); 2 -> result.addVideo(bean); 3 -> result.addSubtitle(bean) }
        }
        return result
    }
    override fun setTrack(track: TrackInfoBean?) {
        track ?: return
        if (track.type == 2) {
            if (track.trackId < 0) recoveryCheck?.cancel()
            colorCheck?.cancel()
            fileVideo?.onTrackChange()
        }
        val property = when (track.type) { 1 -> "aid"; 2 -> "vid"; 3 -> "sid"; else -> return }
        mpv?.setPropertyString(property, if (track.trackId < 0) "no" else track.trackId.toString())
    }

    override fun setSurface(surface: Surface?) {
        val valid = surface?.takeIf { it.isValid }
        if (this.surface === valid) return
        this.surface = valid
        if (valid != null) mpv?.attachSurface(valid) else mpv?.detachSurface()
    }
    override fun setDisplay(holder: SurfaceHolder?) {
        holder?.surfaceFrame?.takeIf { it.width() > 0 && it.height() > 0 }?.let {
            mpv?.setPropertyString("android-surface-size", "${it.width()}x${it.height()}")
        }
        setSurface(holder?.surface)
    }
    override fun detachVideoSurface() = setSurface(null)
    override fun setVolume(leftVolume: Float, rightVolume: Float) { mpv?.setPropertyDouble("volume", ((leftVolume + rightVolume) * 50).toDouble()) }
    override fun setLooping(isLooping: Boolean) { mpv?.setPropertyString("loop-file", if (isLooping) "inf" else "no") }
    override fun setOptions() = Unit
    override fun setSpeed(speed: Float) {
        if (speed != 1f) stopMotion()
        playbackSpeed = speed
        mpv?.setPropertyDouble("speed", speed.toDouble())
    }
    override val speed get() = playbackSpeed
    override val tcpSpeed get() = (mpv?.getPropertyDouble("demuxer-cache-state/raw-input-rate") ?: 0.0).toLong()
}
