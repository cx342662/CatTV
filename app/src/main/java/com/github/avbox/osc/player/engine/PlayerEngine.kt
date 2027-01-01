package com.github.avbox.osc.player.engine

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.SurfaceHolder
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Effect
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.common.VideoFrameProcessor
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.Clock
import androidx.media3.common.util.Size
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.analytics.DefaultAnalyticsCollector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.exoplayer.util.EventLogger
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import com.github.avbox.osc.player.core.EffectCanvas
import com.github.avbox.osc.player.core.PlayerDecodeKind
import com.github.avbox.osc.player.core.RedrawPolicy
import com.github.avbox.osc.player.core.RetryPolicy
import com.github.avbox.osc.player.core.SlowOpenSignal
import com.github.avbox.osc.player.core.TrackInfo
import com.github.avbox.osc.player.core.TrackInfoBean
import com.github.avbox.osc.player.core.VideoCodecObserver
import com.github.avbox.osc.player.effect.isHdrPicture
import com.github.avbox.osc.player.effect.ReplayableCacheVideoRenderer
import com.github.avbox.osc.player.engine.iso.IsoPlaylistState
import com.github.avbox.osc.player.engine.iso.IsoSeekAction
import com.github.avbox.osc.player.engine.iso.IsoSessionSignal
import com.github.avbox.osc.player.engine.iso.isDiscRangeFailure
import com.github.avbox.osc.player.engine.iso.isoSeekAction
import com.github.avbox.osc.player.core.KernelPlayback
import com.github.avbox.osc.util.AppLog
import okhttp3.OkHttpClient
import java.util.ArrayList
import java.util.concurrent.atomic.AtomicLong

data class PlayerEngineConfig(
    val bufferTimes: Int = DEFAULT_BUFFER_TIMES,
    val adaptiveBuffering: Boolean = true,
    val tunnelingRequested: Boolean = false,
    val surfaceRender: Boolean = true,
    val preferAac: Boolean = false,
    val dynamicScheduling: Boolean = true,
    val enableLog: Boolean = false,
    val playbackLooper: Looper? = null,
    val okHttpClient: OkHttpClient? = null,
    val preloadTargetChecker: (url: String, headers: Map<String, String>?) -> Boolean = { _, _ -> false },
    val playCacheEnabled: () -> Boolean = { false },
    val videoCodecObserver: VideoCodecObserver? = null,
    val pcmOnly: Boolean = false,
    val seamlessFrameRate: Boolean = false,
    val uhdRecovery: Boolean = true,
) {
    companion object {
        const val DEFAULT_BUFFER_TIMES = 3
    }
}

class PlayerEngine(
    context: Context,
    private val config: PlayerEngineConfig = PlayerEngineConfig(),
) {

    private val appContext: Context = context.applicationContext

    val mediaSources = MediaSources(appContext, config.okHttpClient)

    private val videoRenderers = ArrayList<Renderer>()
    private val videoRendererIndices = ArrayList<Int>()

    private var audioRenderersFactory: EngineRenderersFactory? = null

    private val trackSelector = DefaultTrackSelector(appContext)

    private val trackSelection = EngineTrackSelection(object : EngineTrackSelection.Host {
        override fun trackSelector(): DefaultTrackSelector = this@PlayerEngine.trackSelector

        override fun internalPlayer(): ExoPlayer? = this@PlayerEngine.internalPlayer

        override fun appContext(): Context = this@PlayerEngine.appContext
    })

    private var internalPlayer: ExoPlayer? = null

    val player: ExoPlayer?
        get() = internalPlayer

    private var speedPlaybackParameters: PlaybackParameters? = null
    private var mediaSource: MediaSource? = null
    private var currentPlayPath: String? = null
    private var currentHeaders: Map<String, String>? = null
    private var retriedAsHls = false

    private var retriedAsBdav = false

    @Volatile
    private var isoSession = false
    private var selectedIsoPlaylist: String? = null

    var useDiskCache = false

    @Volatile
    private var startPositionMs = 0L

    @Volatile
    private var startPositionApplied = false

    @Volatile
    private var isoSourceBuilt = false
    private var pendingDiscPosition: Long? = null

    private var tunnelingEnabled = false

    @Volatile
    private var pictureHdrSource = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private val stallGuard = VideoStallGuard()
    private val bufferedStall = BufferedVideoStall()
    private val uhdRecovery = UhdRecovery()
    private var temporaryVideoLimit: Pair<Int, Int>? = null
    private var liveSource = false
    private val activeOutputs = AudioOutput.Session()
    @Volatile var audioOutputText: String? = null
        private set
    private val firstFrameWatchdog = FirstFrameWatchdog()
    private var lastSeekBeforePicture: Long? = null
    internal var videoRecoveryPositionMs: Long? = null
        private set
    private var firstFrameHandler: Handler? = null
    private var decoderRefreshTried = false
    private var triedAlternateAudio = false
    private var audioCandidates = Tracks.EMPTY
    private var recoveredAudioGroup: androidx.media3.common.TrackGroup? = null

    private fun rotateDecoder() {
        disableTunnelingForRetry()
        videoRenderers.filterIsInstance<ReplayableCacheVideoRenderer>().forEach {
            it.retryAfterDecoder = it.lastDecoder
        }
    }
    private var decoderRefreshPending = false
    private val resumeVideoRenderer = Runnable {
        if (!decoderRefreshPending) return@Runnable
        endDecoderRefresh()
        val exo = internalPlayer ?: return@Runnable
        if (firstFrameMs < 0 && videoSurfaceReady() && exo.isCurrentMediaItemSeekable) {
            val resume = lastSeekBeforePicture ?: startPositionMs
            if (exo.currentPosition > resume + 1000L) exo.seekTo(resume)
        }
        scheduleFirstFrameCheck()
    }
    private val firstFrameCheck = object : Runnable {
        override fun run() {
            val exo = internalPlayer ?: return
            val selected = getSelectedVideoFormat()
            val rejected = if (selected == null) unplayableUhd(exo) else null
            val selectedVideo = selected ?: rejected
            val format = exo.videoFormat ?: selectedVideo
            val surfaceReady = videoSurfaceReady()
            if (!firstFrameWatchdog.awaitingFrame) {
                val counters = exo.videoDecoderCounters
                val waiting = bufferingForVideo(exo)
                if ((!exo.isPlaying && !waiting) || counters == null || !surfaceReady || format == null) {
                    stallGuard.reset()
                    bufferedStall.reset()
                    if ((exo.isPlaying || waiting) && surfaceReady && selectedVideo != null) {
                        firstFrameHandler?.postDelayed(this, 1000)
                    }
                    return
                }
                counters.ensureUpdated()
                val now = android.os.SystemClock.elapsedRealtime()
                val uhd = !liveSource && UhdRecovery.isUhd(format.width, format.height)
                val bufferedUhd = exo.isPlaying && uhd && exo.totalBufferedDuration >= 3000 && exo.playbackParameters.speed <= 1.05f
                if (uhdRecovery.sample(now, counters.renderedOutputBufferCount, counters.droppedBufferCount,
                        eligible = bufferedUhd && config.uhdRecovery && temporaryVideoLimit == null) &&
                    tryLowerRendition(exo, format)) return
                val blocked = bufferedStall.sample(now, exo.currentPosition, counters.renderedOutputBufferCount,
                    counters.queuedInputBufferCount, exo.totalBufferedDuration,
                    eligible = waiting && uhd && config.uhdRecovery && !isoSession && format.drmInitData == null &&
                        exo.playbackParameters.speed <= 1.05f)
                if (blocked || stallGuard.sample(now, exo.currentPosition,
                        counters.renderedOutputBufferCount, counters.queuedInputBufferCount, bufferedUhd)) {
                    if (tryLowerRendition(exo, format)) return
                    if (selected != null && tryRefreshDecoder(exo, selected)) return
                    AppLog.e("video-stall decoder=$videoDecoderName mime=${format.sampleMimeType} rendered=${counters.renderedOutputBufferCount} queued=${counters.queuedInputBufferCount}")
                    reportVideoFailure(VideoStallException(), format)
                    return
                }
                firstFrameHandler?.postDelayed(this, 1000)
                return
            }
            val playing = exo.isPlaying
            val bufferingForPlayback = bufferingForVideo(exo)
            val counters = exo.videoDecoderCounters
            counters?.ensureUpdated()
            val queued = counters?.takeIf { it.renderedOutputBufferCount == 0 }?.queuedInputBufferCount ?: 0
            // An adaptive track group can include several sizes. Prefer the active renderer format.
            val video = rejected ?: format
            if (firstFrameWatchdog.timedOut(
                    android.os.SystemClock.elapsedRealtime(), exo.currentPosition, playing,
                    hasVideo = selectedVideo != null,
                    surfaceReady = surfaceReady,
                    bufferingForPlayback = bufferingForPlayback,
                    bufferedDurationMs = exo.totalBufferedDuration,
                    queuedVideoInputs = queued,
                    highSpecWithAudio = video != null && UhdRecovery.isRecoveryCandidate(video) &&
                        automaticVideoRecovery() && exo.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO),
                    videoRejected = rejected != null,
                )) {
                if (format != null && tryLowerRendition(exo, format, awaitingFirst = true)) return
                if (selected != null && tryRefreshDecoder(exo, selected)) return
                AppLog.e("echo-player-first-frame-timeout: mime=${format?.sampleMimeType} codecs=${format?.codecs} size=${format?.width}x${format?.height} position=${exo.currentPosition} buffered=${exo.totalBufferedDuration} queued=$queued state=${exo.playbackState}")
                reportVideoFailure(FirstFrameTimeoutException(), video)
                return
            }
            if ((playing || bufferingForPlayback) && surfaceReady && selectedVideo != null) {
                firstFrameHandler?.postDelayed(this, 1000)
            }
        }
    }

    internal fun decoderFallbackFormat(): Format? = internalPlayer?.let { unplayableUhd(it) }

    // Give MediaCodec one new output session before reopening a high-bitrate
    // stream in MPV. Keep the existing MediaSource, audio and subtitle selections.
    private fun tryRefreshDecoder(exo: ExoPlayer, format: Format): Boolean {
        val handler = firstFrameHandler ?: return false
        if (decoderRefreshTried || !automaticVideoRecovery() || !UhdRecovery.canRefreshDecoder(format) ||
            !exo.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO) || videoRendererIndices.isEmpty()) return false
        decoderRefreshTried = true
        rotateDecoder()
        decoderRefreshPending = true
        audioRenderersFactory?.dolbyCompatibility?.useBaseOnRetry(true)
        firstFrameWatchdog.reset()
        applyRendererEnablement()
        // Let the playback thread release its decoder before re-enabling video.
        if (handler.postDelayed(resumeVideoRenderer, 300L)) return true
        endDecoderRefresh()
        return false
    }

    private fun endDecoderRefresh() {
        firstFrameHandler?.removeCallbacks(resumeVideoRenderer)
        if (!decoderRefreshPending) return
        decoderRefreshPending = false
        applyRendererEnablement()
    }

    private fun automaticVideoRecovery(): Boolean {
        if (!config.uhdRecovery || liveSource || isoSession || internalPlayer?.isCurrentMediaItemLive == true) return false
        val params = trackSelector.parameters
        if (C.TRACK_TYPE_VIDEO in params.disabledTrackTypes || params.overrides.keys.any { it.type == C.TRACK_TYPE_VIDEO }) return false
        val mapped = trackSelector.currentMappedTrackInfo
        return videoRendererIndices.none {
            params.getRendererDisabled(it) || (mapped != null && it < mapped.rendererCount &&
                params.hasSelectionOverride(it, mapped.getTrackGroups(it)))
        }
    }

    private fun unplayableUhd(exo: ExoPlayer): Format? =
        UhdRecovery.unsupportedVideo(exo.currentTracks, automaticVideoRecovery())

    private fun tryLowerRendition(exo: ExoPlayer, format: Format, awaitingFirst: Boolean = false): Boolean {
        if (temporaryVideoLimit != null || !UhdRecovery.isUhd(format.width, format.height) ||
            !UhdRecovery.isRecoveryCandidate(format) || !automaticVideoRecovery()) return false
        val parameters = trackSelector.parameters
        val lowerAvailable = exo.currentTracks.groups.any { group ->
            group.type == C.TRACK_TYPE_VIDEO && group.isSelected && group.isAdaptiveSupported &&
                (0 until group.length).any { i ->
                    val candidate = group.getTrackFormat(i)
                    group.isTrackSupported(i) && candidate.drmInitData == null &&
                        UhdRecovery.lowerRendition(candidate.width, candidate.height)
                }
        }
        if (!lowerAvailable) return false
        temporaryVideoLimit = parameters.maxVideoWidth to parameters.maxVideoHeight
        val landscape = format.width >= format.height
        val width = minOf(parameters.maxVideoWidth, if (landscape) 1920 else 1080)
        val height = minOf(parameters.maxVideoHeight, if (landscape) 1080 else 1920)
        trackSelector.setParameters(trackSelector.buildUponParameters().setMaxVideoSize(width, height).build())
        AppLog.i("UHD playback: temporarily limit adaptive video to $width x $height")
        // An adaptive switch on an existing surface may not emit another first-frame event.
        if (awaitingFirst) firstFrameWatchdog.reset()
        scheduleFirstFrameCheck()
        return true
    }

    private fun restoreVideoLimit() {
        val (width, height) = temporaryVideoLimit ?: return
        temporaryVideoLimit = null
        trackSelector.setParameters(trackSelector.buildUponParameters().setMaxVideoSize(width, height).build())
    }

    private fun videoSurfaceReady() = outputSurfacePresent && boundSurface?.isValid == true &&
        !videoOutputInvalid && !videoRenderersDisabled

    private fun bufferingForVideo(exo: ExoPlayer) =
        exo.playbackState == Player.STATE_BUFFERING && exo.playWhenReady &&
        exo.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE

    private fun scheduleFirstFrameCheck() {
        firstFrameHandler?.removeCallbacks(firstFrameCheck)
        stallGuard.reset()
        bufferedStall.reset()
        uhdRecovery.reset()
        val exo = internalPlayer
        if (exo != null && (exo.isPlaying || bufferingForVideo(exo)) &&
            videoSurfaceReady() && (getSelectedVideoFormat() != null || unplayableUhd(exo) != null)) {
            firstFrameHandler?.postDelayed(firstFrameCheck, 1000)
        } else firstFrameWatchdog.resetWindow()
    }
    private var lastOutputWidth = 0
    private var lastOutputHeight = 0
    private var pendingOutputWidth = 0
    private var pendingOutputHeight = 0
    private var outputSurfacePresent = false
    private var redrawScheduled = false
    private var videoOutputInvalid = false
    private var videoRenderersDisabled = false

    var videoSizeListener: VideoSizeListener? = null

    var playbackStateListener: ((Int) -> Unit)? = null

    var kernelSignalListener: (() -> Unit)? = null

    var retryAsHlsListener: (() -> Unit)? = null

    fun interface ErrorListener {
        fun onPlayerError(error: PlaybackException, kind: Int)
    }

    private val errorListeners = ArrayList<ErrorListener>()

    @Volatile
    private var lastErrorKindValue = ERROR_KIND_UNKNOWN

    @Volatile
    private var lastErrorTrackKindValue = ERROR_TRACK_UNKNOWN

    private var lastErrorFormatIdValue: String? = null

    private var lastAudioFormatLogged: String? = null

    private var lastErrorCodeNameValue: String? = null

    private var lastErrorHttpStatusValue = 0

    @Volatile
    private var lastErrorExceedsDecodeCapabilityValue = false

    @Volatile
    private var lastErrorTenBitValue = false

    @Volatile
    var activeAudioDecoder: String? = null
        private set
    @Volatile private var droppedFramesTotal = 0L

    @Volatile
    private var rebufferCountTotal = 0

    @Volatile
    private var playbackStarted = false
    private val renderedFrameCount = AtomicLong()

    @Volatile
    private var frameRateWindowStartMs = 0L

    @Volatile
    private var measuredFrameRateValue = 0f

    @Volatile
    private var frameRateTracking = false

    private val videoFrameListener = VideoFrameMetadataListener { _, _, _, _ ->
        renderedFrameCount.incrementAndGet()
    }

    private val engineListener = object : Player.Listener {

        override fun onTracksChanged(tracks: Tracks) {
            if (tracks.isTypeSelected(C.TRACK_TYPE_AUDIO)) audioCandidates = tracks
            for (group in tracks.groups) {
                for (index in 0 until group.length) {
                    if (group.isTrackSelected(index)) {
                        val format = group.getTrackFormat(index)
                        AppLog.i("echo-player-format: mime=${format.sampleMimeType} codecs=${format.codecs} size=${format.width}x${format.height} channels=${format.channelCount} rate=${format.sampleRate}")
                    }
                }
            }
            trackSelection.loadDefaultSubtitleTrackBeforeReady()
            reportVideoSizeFromTracks(tracks)
            reportAudioFormat(tracks)
            scheduleFirstFrameCheck()
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            if (reason == Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE) applyPendingDiscPosition()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED && retryEmptyRtsp()) return
            AppLog.i("echo-player-buffer-state: state=$playbackState bufferedMs=${internalPlayer?.totalBufferedDuration} positionMs=${internalPlayer?.currentPosition}")
            scheduleFirstFrameCheck()
            if (playbackState == Player.STATE_READY) {
                applyPendingDiscPosition()
                trackSelection.markSubtitleSelectionClosed()
            }
            playbackStateListener?.invoke(playbackState)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            scheduleFirstFrameCheck()
            kernelSignalListener?.invoke()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            scheduleFirstFrameCheck()
            kernelSignalListener?.invoke()
        }

        override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
            scheduleFirstFrameCheck()
            kernelSignalListener?.invoke()
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            videoSizeListener?.onVideoSizeChanged(videoSize.width, videoSize.height, videoSize.unappliedRotationDegrees)
        }

        override fun onCues(cueGroup: CueGroup) {
            trackSelection.dispatchCues(cueGroup.cues)
        }

        override fun onPlayerError(error: PlaybackException) {
            handlePlayerError(error)
        }
    }

    fun decoderDropPercent(): Float? {
        val counts = internalPlayer?.videoDecoderCounters ?: return null
        counts.ensureUpdated()
        val dropped = counts.droppedBufferCount.toLong()
        val total = dropped + counts.renderedOutputBufferCount
        return if (total > 0) 100f * dropped / total else null
    }

    private var playRequestClockMs = -1L
    private var clickedAtMs = -1L
    var clickToFrameMs = -1L
        private set

    internal fun markPlayRequest(requestMs: Long, clickMs: Long) {
        playRequestClockMs = requestMs
        clickedAtMs = clickMs
    }
    var lastTransport = RetryPolicy.Transport.OTHER
        private set
    private var decoderInitMs = -1L
    private var prepareClockMs = -1L
    private var prepareCpuMs = 0L
    var firstFrameMs = -1L
        private set
    private val streamBudget = StreamBudget()

    private val analyticsListener = object : AnalyticsListener {

        override fun onVideoInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: Format, decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?) {
            streamBudget.videoFormat(format.bitrate, format.width, format.height)
            val profileLevel = androidx.media3.exoplayer.mediacodec.MediaCodecUtil.getCodecProfileAndLevel(format)
            AppLog.i("echo-player-video-format: mime=${format.sampleMimeType} codecs=${format.codecs} profile=${profileLevel?.first} level=${profileLevel?.second} size=${format.width}x${format.height} fps=${format.frameRate} bitrate=${format.bitrate} color=${format.colorInfo} reuse=${decoderReuseEvaluation?.result}")
        }

        override fun onVideoCodecError(eventTime: AnalyticsListener.EventTime, videoCodecError: Exception) {
            AppLog.e("echo-player-video-codec-error", videoCodecError)
        }

        override fun onRenderedFirstFrame(eventTime: AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
            if (decoderRefreshPending || output is Surface && (output !== boundSurface || !output.isValid)) return
            if (prepareClockMs >= 0 && renderTimeMs >= prepareClockMs && firstFrameMs < 0) {
                firstFrameMs = renderTimeMs - prepareClockMs
                val cpu = android.os.Process.getElapsedCpuTime() - prepareCpuMs
                val total = if (playRequestClockMs in 0..prepareClockMs) renderTimeMs - playRequestClockMs else -1L
                clickToFrameMs = if (total >= 0 && clickedAtMs in 0..playRequestClockMs) renderTimeMs - clickedAtMs else -1L
                val currentVideo = internalPlayer?.videoFormat
                com.github.avbox.osc.player.PlaybackReport.frame(firstFrameMs, clickToFrameMs,
                    currentVideo?.width ?: 0, currentVideo?.height ?: 0, total, decoderInitMs)
                AppLog.i("echo-prepare-first-frame: elapsedMs=$firstFrameMs requestToFrameMs=$total clickToFrameMs=$clickToFrameMs processCpuToCallbackMs=$cpu")
                playRequestClockMs = -1L
                clickedAtMs = -1L
            }
            firstFrameWatchdog.rendered()
            scheduleFirstFrameCheck()
            AppLog.i("echo-player-first-frame: renderTimeMs=$renderTimeMs")
        }

        override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
            firstFrameWatchdog.resetWindow()
            decoderInitMs = initializationDurationMs
            AppLog.i("echo-player-video-decoder: name=$decoderName initializationMs=$initializationDurationMs")
        }

        override fun onAudioDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
            activeAudioDecoder = decoderName
            AppLog.i("echo-player-audio-decoder: name=$decoderName initializationMs=$initializationDurationMs")
        }
        override fun onAudioDecoderReleased(eventTime: AnalyticsListener.EventTime, decoderName: String) {
            if (activeAudioDecoder == decoderName) activeAudioDecoder = null
        }

        override fun onAudioTrackInitialized(eventTime: AnalyticsListener.EventTime, audioTrackConfig: AudioSink.AudioTrackConfig) {
            audioOutputText = activeOutputs.started(audioTrackConfig)
        }

        override fun onAudioTrackReleased(eventTime: AnalyticsListener.EventTime, audioTrackConfig: AudioSink.AudioTrackConfig) {
            audioOutputText = activeOutputs.released(audioTrackConfig)
        }

        override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
            droppedFramesTotal += droppedFrames
        }

        override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, playbackState: Int) {
            if (playbackState == Player.STATE_READY) {
                streamBudget.ready()
                playbackStarted = true
            } else if (playbackState == Player.STATE_BUFFERING && playbackStarted) {
                rebufferCountTotal++
                streamBudget.stalls = rebufferCountTotal
            }
        }
    }

    init {
        val exo = createPlayer()
        internalPlayer = exo
        applyPlaybackParameters()
        applyFrameRateMatching()
        exo.addListener(engineListener)
        exo.addAnalyticsListener(analyticsListener)
        applyFrameRateTracking()
        AppLog.i("echo-exo-cues-listener-ready")
    }

    private fun createPlayer(): ExoPlayer {
        val factory = EngineRenderersFactory(
            appContext,
            { trackSelection.subtitleDelayUs },
            videoRenderers,
            videoRendererIndices,
            config.dynamicScheduling,
            config.videoCodecObserver,
            config.pcmOnly,
        )
        factory.setEnableDecoderFallback(true)
        factory.setExtensionRendererMode(
            if (com.github.avbox.osc.player.core.CodecPreferences.preferSoftwareDecode) DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
            else DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON,
        )
        val renderersFactory = factory
        audioRenderersFactory = renderersFactory
        // Leave asynchronous queueing available on modern hardware, including tablets.
        val useDefaultQueue = android.os.Build.VERSION.SDK_INT >= 31 &&
            (appContext.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager)?.isLowRamDevice != true &&
            config.surfaceRender && !config.tunnelingRequested &&
            !com.github.avbox.osc.player.core.CodecPreferences.preferSoftwareDecode
        if (!useDefaultQueue) renderersFactory.forceDisableMediaCodecAsynchronousQueueing()
        AppLog.i("echo-exo-default-codec-queue: $useDefaultQueue")
        AppLog.i("echo-exo-video-dynamic-scheduling: ${config.dynamicScheduling}")

        val bufferTimes = config.bufferTimes.coerceIn(1, 10)
        val manager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        val memory = android.app.ActivityManager.MemoryInfo().also { manager?.getMemoryInfo(it) }
        val profile = AdaptiveBufferProfile.forDevice(manager?.memoryClass ?: 256,
            manager?.isLowRamDevice == true || memory.lowMemory ||
                AdaptiveBufferProfile.tightMemory(memory.availMem, memory.threshold) ||
                com.github.avbox.osc.util.PlaybackPressure.constrained())
        val loadControl = DefaultLoadControl.Builder().apply {
            // High bitrate remux streams can exhaust the heap before the time target.
            setTargetBufferBytes(profile.bytes)
            setPrioritizeTimeOverSizeThresholds(false)
            if (config.adaptiveBuffering && bufferTimes == PlayerEngineConfig.DEFAULT_BUFFER_TIMES) {
                setBufferDurationsMs(profile.minMs, profile.maxMs, profile.startMs, profile.resumeMs)
                AppLog.i("echo-player-buffer-profile: $profile")
            } else {
                setBufferDurationsMs(DefaultLoadControl.DEFAULT_MIN_BUFFER_MS * bufferTimes, DefaultLoadControl.DEFAULT_MAX_BUFFER_MS * bufferTimes, DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_MS, DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS)
            }
        }.build()
        AppLog.i("echo-exo-low-memory-load-control")

        val builder = ExoPlayer.Builder(
            appContext,
            renderersFactory,
            DefaultMediaSourceFactory(appContext),
            trackSelector,
            if (config.adaptiveBuffering && bufferTimes == PlayerEngineConfig.DEFAULT_BUFFER_TIMES)
                BudgetLoadControl(loadControl, profile, streamBudget, DefaultBandwidthMeter.getSingletonInstance(appContext))
            else loadControl,
            DefaultBandwidthMeter.getSingletonInstance(appContext),
            DefaultAnalyticsCollector(Clock.DEFAULT),
        )
        config.playbackLooper?.let { builder.setPlaybackLooper(it) }
        val exo = builder.build()
        exo.playWhenReady = true
        if (config.enableLog) {
            AppLog.i("echo-player-diagnostics-enabled")
        }
        return exo
    }

    internal fun nextSource(url: String, headers: Map<String, String>?): MediaSource? {
        if (liveSource || isoSession || MediaSources.isIsoUri(url) || MediaSources.isoHeaders(headers)) return null
        return mediaSources.getMediaSource(url, copyHeaders(headers))
    }

    internal fun adoptNext(url: String, headers: Map<String, String>?, source: MediaSource, start: Long) {
        setDataSource(url, headers, false, source)
        startPositionMs = start
        startPositionApplied = true
        prepareCpuMs = android.os.Process.getElapsedCpuTime()
        prepareClockMs = android.os.SystemClock.elapsedRealtime()
    }

    fun setDataSource(path: String, headers: Map<String, String>?) {
        setDataSource(path, headers, false)
    }

    fun setDataSource(path: String, headers: Map<String, String>?, isLive: Boolean, queued: MediaSource? = null) {
        restoreVideoLimit()
        uhdRecovery.reset()
        liveSource = isLive
        decoderInitMs = -1L
        mediaSources.beginTransfer()
        streamBudget.reset(path, isLive)
        AppLog.i("echo-setDataSource: live=$isLive")
        var playPath = path
        if (SourcePolicy.isRtmp(playPath) && isLive) {
            val flagged = SourcePolicy.applyRtmpLiveFlag(playPath, true)
            if (flagged != playPath) {
                playPath = flagged
                AppLog.i("echo-rtmp-live-flag: $playPath")
            }
        }
        currentPlayPath = playPath
        currentHeaders = copyHeaders(headers)
        if (isoSession) IsoPlaylistState.reset()
        selectedIsoPlaylist = null
        isoSession = MediaSources.isoHeaders(currentHeaders) || MediaSources.isIsoUri(playPath) ||
            MediaSources.inferFormatContentType(currentHeaders) == MediaSources.TYPE_ISO
        isoSourceBuilt = false
        if (!isoSession && SourcePolicy.isLocalProxyUrl(playPath)) SlowOpenSignal.arm() else SlowOpenSignal.disarm()
        resetSessionFlags()
        trackSelection.resetForNewContent()
        resetPlaybackStats()
        if (isoSession) {
            mediaSource = null
            AppLog.i("echo-iso-play-skip-cache: $playPath")
            return
        }
        if (queued != null) {
            mediaSource = queued
            return
        }
        mediaSource = mediaSources.getMediaSource(playPath, copyHeaders(currentHeaders))
        val preloadTarget = config.preloadTargetChecker(playPath, headers)
        val playCacheWanted = useDiskCache && config.playCacheEnabled()
        val mode = SourcePolicy.resolveCacheMode(
            isLocalProxyUrl = SourcePolicy.isLocalProxyUrl(playPath),
            isRtmp = SourcePolicy.isRtmp(playPath),
            preloadTarget = preloadTarget,
            playCacheWanted = playCacheWanted,
        )
        if (mode == SourcePolicy.CacheMode.NONE) {
            if (preloadTarget || playCacheWanted) {
                AppLog.i(
                    (if (SourcePolicy.isRtmp(playPath)) "echo-play-cache-skip-rtmp: " else "echo-play-cache-skip-local-proxy: ") + playPath,
                )
            }
            return
        }
        val cached = if (mode == SourcePolicy.CacheMode.PRELOAD_TARGET) {
            mediaSources.preloadTargetMediaSource(playPath, headers)
        } else {
            mediaSources.getMediaSource(playPath, headers, true)
        }
        mediaSource = cached
        AppLog.i("echo-cache-source: $mode")
    }

    private fun resetSessionFlags() {
        pendingDiscPosition = null
        endDecoderRefresh()
        decoderRefreshTried = false
        videoRenderers.filterIsInstance<ReplayableCacheVideoRenderer>().forEach { it.retryAfterDecoder = null }
        triedAlternateAudio = false
        audioCandidates = Tracks.EMPTY
        recoveredAudioGroup?.let { group ->
            trackSelector.setParameters(trackSelector.buildUponParameters().clearOverride(group))
            recoveredAudioGroup = null
        }
        val audioRecovery = audioRenderersFactory?.audioRecovery
        val restoreOutput = audioRecovery?.forcePcm == true
        audioRecovery?.reset()
        if (restoreOutput || tunnelingEnabled != requestedTunneling) applyPlaybackParameters()
        audioRenderersFactory?.dolbyCompatibility?.useBaseOnRetry(false)
        firstFrameWatchdog.reset()
        lastSeekBeforePicture = null
        videoRecoveryPositionMs = null
        retriedAsHls = false
        retriedAsBdav = false
        pictureHdrSource = false
        lastErrorKindValue = ERROR_KIND_UNKNOWN
        lastErrorTrackKindValue = ERROR_TRACK_UNKNOWN
        lastErrorFormatIdValue = null
        lastAudioFormatLogged = null
        lastErrorCodeNameValue = null
        lastErrorHttpStatusValue = 0
        lastTransport = RetryPolicy.Transport.OTHER
        lastErrorExceedsDecodeCapabilityValue = false
        lastErrorTenBitValue = false
    }

    private fun resetPlaybackStats() {
        droppedFramesTotal = 0
        clickedAtMs = -1L
        playRequestClockMs = -1L
        clickToFrameMs = -1L
        prepareClockMs = -1L
        firstFrameMs = -1L
        activeAudioDecoder = null
        rebufferCountTotal = 0
        playbackStarted = false
        renderedFrameCount.set(0)
        frameRateWindowStartMs = 0
        measuredFrameRateValue = 0f
    }

    fun setStartPosition(positionMs: Long) {
        startPositionMs = maxOf(0L, positionMs)
        startPositionApplied = false
        isoSourceBuilt = false
    }

    val isStartPositionApplied: Boolean
        get() = startPositionApplied

    private fun retryEmptyRtsp(): Boolean {
        val source = mediaSource as? RtspStartupSource ?: return false
        val player = internalPlayer ?: return false
        mediaSource = source.retryAtEnd(player) ?: return false
        return prepare()
    }

    fun prepare(): Boolean {
        endDecoderRefresh()
        val exo = internalPlayer ?: return false
        val source: MediaSource
        var start = startPositionMs
        if (isoSession && !retriedAsBdav && (!isoSourceBuilt || mediaSource == null)) {
            val path = currentPlayPath
            val headers = currentHeaders
            if (path == null) return false
            val seekMs = if (ISO_SEEK_RAP_ENABLED) startPositionMs else 0L
            if (seekMs == 0L && startPositionMs > 0L) {
                AppLog.i("echo-iso-start-zero: drop resume $startPositionMs")
            }
            val built = try {
                mediaSources.isoMediaSource(path, copyHeaders(headers), seekMs, selectedIsoPlaylist)
            } catch (e: Exception) {
                AppLog.e("echo-iso-prepare-fail:$seekMs ${e.message}")
                return false
            }
            mediaSource = built
            pendingDiscPosition = seekMs.takeIf { it > 0L }
            isoSourceBuilt = true
            AppLog.i("echo-iso-prepare-rap:$seekMs")
            source = built
        } else {
            source = mediaSource ?: return false
        }
        if (isoSession && !retriedAsBdav) start = 0L
        speedPlaybackParameters?.let { exo.setPlaybackParameters(it) }
        prepareCpuMs = android.os.Process.getElapsedCpuTime()
        prepareClockMs = android.os.SystemClock.elapsedRealtime()
        firstFrameMs = -1L
        exo.setMediaSource(source, start)
        startPositionApplied = true
        exo.prepare()
        firstFrameHandler?.removeCallbacks(firstFrameCheck)
        firstFrameHandler = Handler(exo.applicationLooper).also { it.postDelayed(firstFrameCheck, 1000) }
        return true
    }

    fun start() {
        internalPlayer?.playWhenReady = true
    }

    fun setOptions() {
        internalPlayer?.playWhenReady = true
    }

    fun pause() {
        internalPlayer?.playWhenReady = false
    }

    fun stop() {
        (mediaSource as? RtspStartupSource)?.cancelRetry()
        endDecoderRefresh()
        firstFrameHandler?.removeCallbacks(firstFrameCheck)
        firstFrameWatchdog.resetWindow()
        internalPlayer?.stop()
    }

    // A disc without a usable CLPI can mount from zero even for a nonzero resume.
    // Wait for the concatenated timeline. Never apply the offset twice after a RAP start.
    private fun applyPendingDiscPosition() {
        val position = pendingDiscPosition ?: return
        val exo = internalPlayer ?: return
        if (!isoSession || !isoSourceBuilt || !IsoPlaylistState.seekable()) return
        if (IsoPlaylistState.baseOffsetMs() > 0L) {
            pendingDiscPosition = null
            return
        }
        val target = IsoPlaylistState.mountedWindow(position, exo.currentTimeline.windowCount) ?: return
        pendingDiscPosition = null
        exo.seekTo(target.first, target.second)
    }

    fun seekTo(positionMs: Long) {
        pendingDiscPosition = null
        (mediaSource as? RtspStartupSource)?.cancelRetry()
        stallGuard.reset()
        bufferedStall.reset()
        uhdRecovery.reset()
        firstFrameWatchdog.resetWindow()
        val exo = internalPlayer ?: return
        val action = isoSeekAction(
            isoSession,
            IsoPlaylistState.seekable(),
            positionMs,
            currentPosition,
            ISO_SEEK_ZERO_TOLERANCE_MS,
            ISO_SEEK_RAP_ENABLED,
        )
        when (action) {
            IsoSeekAction.ALLOW -> {
                if (firstFrameMs < 0) lastSeekBeforePicture = positionMs.coerceAtLeast(0)
                exo.seekTo(positionMs)
            }
            IsoSeekAction.BLOCK -> AppLog.i("echo-iso-seek-blocked:$positionMs")
            IsoSeekAction.REBUILD -> {
                // Cross-window jumps do not require CLPI when the target is already mounted.
                val target = IsoPlaylistState.mountedWindow(positionMs, exo.currentTimeline.windowCount)
                if (target != null && target.first != exo.currentMediaItemIndex) {
                    AppLog.i("echo-iso-seek-inperiod:$positionMs:window=${target.first}:local=${target.second}")
                    exo.seekTo(target.first, target.second)
                    return
                }
                val start = IsoPlaylistState.windowStartMs(exo.currentMediaItemIndex)
                val duration = IsoPlaylistState.windowDurationMs(exo.currentMediaItemIndex)
                val local = start?.let { positionMs - it }
                if (local != null && duration != null && local >= 0L && local < duration) {
                    AppLog.i("echo-iso-seek-inperiod:$positionMs:$local:$duration")
                    exo.seekTo(local)
                } else if (!rebuildIsoMediaSource(positionMs)) {
                    AppLog.i("echo-iso-seek-cross-fail:$positionMs:$start:$duration")
                }
            }
        }
    }

    internal fun activeIsoDisc() = if (isoSession && !retriedAsBdav && isoSourceBuilt && internalPlayer != null) {
        IsoPlaylistState.disc.value
    } else null

    internal fun switchIsoTitle(name: String): Boolean {
        val disc = activeIsoDisc() ?: return false
        if (disc.current.name == name || disc.titles.none { it.name == name }) return false
        if (!rebuildIsoMediaSource(0L, name)) return false
        selectedIsoPlaylist = name
        return true
    }

    private fun rebuildIsoMediaSource(positionMs: Long, playlistName: String? = selectedIsoPlaylist): Boolean {
        val exo = internalPlayer ?: return false
        if (retriedAsBdav) return false
        val path = currentPlayPath ?: return false
        val source = try {
            mediaSources.isoMediaSource(path, copyHeaders(currentHeaders), positionMs, playlistName)
        } catch (e: Exception) {
            AppLog.e("echo-iso-seek-rebuild-fail:$positionMs ${e.message}")
            return false
        }
        val keepPlaying = exo.playWhenReady
        mediaSource = source
        isoSourceBuilt = true
        speedPlaybackParameters?.let { exo.setPlaybackParameters(it) }
        pendingDiscPosition = positionMs.takeIf { it > 0L }
        exo.setMediaSource(source, 0L)
        startPositionApplied = true
        exo.prepare()
        exo.playWhenReady = keepPlaying
        AppLog.i("echo-iso-seek-rap:$positionMs playing=$keepPlaying")
        return true
    }

    fun reset() {
        pendingDiscPosition = null
        (mediaSource as? RtspStartupSource)?.cancelRetry()
        firstFrameHandler?.removeCallbacks(firstFrameCheck)
        internalPlayer?.let {
            it.stop()
            it.clearMediaItems()
        }
        resetSessionFlags()
    }

    fun release() {
        firstFrameHandler?.removeCallbacks(resumeVideoRenderer)
        decoderRefreshPending = false
        firstFrameHandler?.removeCallbacks(firstFrameCheck)
        firstFrameHandler = null
        activeOutputs.clear()
        audioOutputText = null
        internalPlayer?.let {
            it.removeListener(engineListener)
            it.removeAnalyticsListener(analyticsListener)
            it.release()
        }
        internalPlayer = null
        videoOutputInvalid = false
        videoRenderersDisabled = false
        pendingOutputWidth = 0
        pendingOutputHeight = 0
        boundSurface = null
        outputSurfacePresent = false
        speedPlaybackParameters = null
        config.videoCodecObserver?.onCodecReleased()
    }

    val isPlaying: Boolean
        get() {
            val exo = internalPlayer ?: return false
            return when (exo.playbackState) {
                Player.STATE_BUFFERING, Player.STATE_READY -> exo.playWhenReady
                else -> false
            }
        }

    val kernelPlayback: KernelPlayback
        get() = when (internalPlayer?.playbackState) {
            Player.STATE_BUFFERING -> KernelPlayback.BUFFERING
            Player.STATE_READY -> KernelPlayback.READY
            Player.STATE_ENDED -> KernelPlayback.ENDED
            else -> KernelPlayback.IDLE
        }

    val kernelPlayWhenReady: Boolean
        get() = internalPlayer?.playWhenReady == true

    val kernelIsPlaying: Boolean
        get() = internalPlayer?.isPlaying == true

    val kernelSuppressed: Boolean
        get() {
            val exo = internalPlayer ?: return false
            return exo.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE
        }

    val currentPosition: Long
        get() {
            val player = internalPlayer ?: return 0L
            val offset = isoWindowOffsetMs(player) ?: return player.currentPosition
            return offset + player.currentPosition
        }

    val duration: Long
        get() {
            val player = internalPlayer ?: return 0L
            if (isoSession || IsoSessionSignal.escalated()) {
                val known = IsoPlaylistState.durationMs()
                if (known > 0L) return known
            }
            val total = isoTotalDurationMs(player)
            return if (total > 0L) total else player.duration
        }

    private fun isoWindowOffsetMs(player: ExoPlayer): Long? {
        if (!isoSession && !IsoSessionSignal.escalated()) return null
        IsoPlaylistState.windowStartMs(player.currentMediaItemIndex)?.let { return it }
        val timeline = player.currentTimeline
        val count = timeline.windowCount
        if (count <= 1) return null
        val index = player.currentMediaItemIndex
        if (index <= 0) return 0L
        var offset = 0L
        val window = Timeline.Window()
        for (i in 0 until index) {
            timeline.getWindow(i, window)
            if (window.durationMs == C.TIME_UNSET) return null
            offset += window.durationMs
        }
        return offset
    }

    private fun isoTotalDurationMs(player: ExoPlayer): Long {
        val timeline = player.currentTimeline
        val count = timeline.windowCount
        if (count <= 0) return C.TIME_UNSET
        if (count == 1) return player.duration
        if (!isoSession && !IsoSessionSignal.escalated()) return C.TIME_UNSET
        var total = 0L
        val window = Timeline.Window()
        for (i in 0 until count) {
            timeline.getWindow(i, window)
            if (window.durationMs == C.TIME_UNSET) return C.TIME_UNSET
            total += window.durationMs
        }
        return total
    }

    val bufferedPercentage: Int
        get() = internalPlayer?.bufferedPercentage ?: 0

    val playbackState: Int
        get() = internalPlayer?.playbackState ?: Player.STATE_IDLE

    private var boundSurface: Surface? = null

    fun setVideoSurface(surface: Surface?) {
        if (surface != null && surface === boundSurface && surface.isValid && outputSurfacePresent && !videoOutputInvalid) {
            resendPendingOutputResolution()
            return
        }
        firstFrameWatchdog.resetWindow()
        val invalid = surface == null || !surface.isValid
        AppLog.i(
            "echo-surface-bind: valid=" + (surface != null && surface.isValid)
                + " invalid=" + invalid + " disabled=" + videoRenderersDisabled,
        )
        if (!invalid && (!outputSurfacePresent || boundSurface !== surface)) firstFrameWatchdog.reset()
        boundSurface = if (invalid) null else surface
        internalPlayer?.setVideoSurface(boundSurface)
        outputSurfacePresent = !invalid
        setVideoOutputInvalid(invalid)
        resendPendingOutputResolution()
        scheduleFirstFrameCheck()
    }

    private fun resendPendingOutputResolution() {
        if (!outputSurfacePresent) return
        val width = if (pendingOutputWidth > 0) pendingOutputWidth else lastOutputWidth
        val height = if (pendingOutputHeight > 0) pendingOutputHeight else lastOutputHeight
        pendingOutputWidth = 0
        pendingOutputHeight = 0
        if (width > 0 && height > 0) sendOutputResolution(width, height)
    }

    fun clearVideoOutput() {
        firstFrameWatchdog.resetWindow()
        internalPlayer?.clearVideoSurface()
        boundSurface = null
        outputSurfacePresent = false
        setVideoOutputInvalid(true)
    }

    fun detachVideoSurface() {
        firstFrameWatchdog.resetWindow()
        internalPlayer?.clearVideoSurface()
        boundSurface = null
        outputSurfacePresent = false
        AppLog.i("echo-exo-detach-surface: renderers kept")
    }

    private fun setVideoOutputInvalid(invalid: Boolean) {
        if (invalid == videoOutputInvalid) return
        videoOutputInvalid = invalid
        applyRendererEnablement()
    }

    fun setDisplay(holder: SurfaceHolder?) {
        if (holder == null) {
            setVideoSurface(null)
            return
        }
        val surface = holder.surface
        if (surface == null || !surface.isValid) {
            // 翻页/宿主窗口切换时 surface 可能已销毁：此时必须清空输出，否则解码器会绑定已释放的 surface。
            setVideoSurface(null)
            return
        }
        setVideoSurface(surface)
        val frame = holder.surfaceFrame
        if (frame != null) {
            notifyVideoOutputResolution(frame.width(), frame.height())
        }
    }

    fun setVolume(leftVolume: Float, rightVolume: Float) {
        internalPlayer?.setVolume((leftVolume + rightVolume) / 2f)
    }

    fun setLooping(isLooping: Boolean) {
        internalPlayer?.repeatMode = if (isLooping) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
    }

    fun setSpeed(speed: Float) {
        val params = PlaybackParameters(speed)
        speedPlaybackParameters = params
        internalPlayer?.setPlaybackParameters(params)
    }

    val speed: Float
        get() {
            val exo = internalPlayer
            // Media3 may have reset its own parameters while replacing the source.
            if (exo != null && Looper.myLooper() === exo.applicationLooper) return exo.playbackParameters.speed
            return speedPlaybackParameters?.speed ?: 1f
        }

    val tcpSpeed: Long
        get() = mediaSources.bytesPerSecond()

    fun addErrorListener(listener: ErrorListener) {
        if (!errorListeners.contains(listener)) {
            errorListeners.add(listener)
        }
    }

    fun removeErrorListener(listener: ErrorListener) {
        errorListeners.remove(listener)
    }

    private val requestedTunneling: Boolean
        get() = config.tunnelingRequested && config.surfaceRender && !config.pcmOnly

    private fun disableTunnelingForRetry() {
        if (!tunnelingEnabled) return
        tunnelingEnabled = false
        trackSelector.setParameters(trackSelector.buildUponParameters().setTunnelingEnabled(false))
    }

    private fun applyPlaybackParameters() {
        if (internalPlayer == null) return
        tunnelingEnabled = requestedTunneling
        val builder = trackSelector.buildUponParameters()
        builder.setTunnelingEnabled(tunnelingEnabled)
        builder.setConstrainAudioChannelCountToDeviceCapabilities(true)
        // Re-evaluate output capabilities when HDMI, speakers or a headset take over.
        builder.setAllowInvalidateSelectionsOnRendererCapabilitiesChange(true)
        if (config.preferAac) {
            builder.setPreferredAudioMimeTypes(MimeTypes.AUDIO_AAC)
        }
        trackSelector.setParameters(builder.build())
        AppLog.i(
            "echo-exo-tunnel-prefs: tunnel=${config.tunnelingRequested}, surfaceRender=${config.surfaceRender}, " +
                "preferAac=${config.preferAac}",
        )
    }

    val isTunnelingEnabled: Boolean
        get() = tunnelingEnabled

    private fun applyRendererEnablement() {
        val exo = internalPlayer ?: return
        if (videoRendererIndices.isEmpty()) return
        val disable = videoOutputInvalid || decoderRefreshPending
        if (disable == videoRenderersDisabled) return
        val rendererCount = exo.rendererCount
        val builder = trackSelector.buildUponParameters()
        var applied = 0
        for (index in videoRendererIndices) {
            if (index < 0 || index >= rendererCount) continue
            builder.setRendererDisabled(index, disable)
            applied++
        }
        if (applied == 0) return
        videoRenderersDisabled = disable
        trackSelector.setParameters(builder.build())
        AppLog.i(
            "echo-surface renderers disabled=$disable videoRenderers=$applied" +
                " outputInvalid=$videoOutputInvalid",
        )
    }

    val baseDovi: Boolean get() = audioRenderersFactory?.baseDovi == true
    val convertedDovi: Boolean get() = audioRenderersFactory?.convertedDovi == true

    val videoDecoderName: String
        get() = config.videoCodecObserver?.codecInfo?.decoderName.orEmpty()

    val videoDecodeKind: PlayerDecodeKind
        get() = config.videoCodecObserver?.codecInfo?.kind ?: PlayerDecodeKind.UNKNOWN

    val audioCodecChoice: AudioCodecChoice?
        get() = AudioCodecProbe.liveInfo(audioRenderersFactory?.audioRenderer)

    val audioRendererName: String?
        get() = AudioCodecProbe.rendererClassName(audioRenderersFactory?.audioRenderer)

    val lastErrorKind: Int
        get() = lastErrorKindValue

    val lastErrorTrackKind: Int
        get() = lastErrorTrackKindValue

    val lastErrorFormatId: String?
        get() = lastErrorFormatIdValue

    val lastErrorCodeName: String?
        get() = lastErrorCodeNameValue

    val lastErrorHttpStatus: Int
        get() = lastErrorHttpStatusValue

    val lastErrorExceedsDecodeCapability: Boolean
        get() = lastErrorExceedsDecodeCapabilityValue

    val lastErrorTenBitFormat: Boolean
        get() = lastErrorTenBitValue

    val droppedFrames: Long
        get() = droppedFramesTotal

    val rebufferCount: Int
        get() = rebufferCountTotal

    fun applyVideoEffects(effects: List<Effect>) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { applyVideoEffects(effects) }
            return
        }
        val exo = internalPlayer ?: return
        try {
            exo.setVideoEffects(effects)
        } catch (th: Throwable) {
            AppLog.e("PlayerEngine", "echo-picture-effects apply failed", th)
        }
    }

    val isPictureEffectsActive: Boolean
        get() = videoRenderers.any { it is ReplayableCacheVideoRenderer && it.state != Renderer.STATE_DISABLED && it.filtersActive }

    val isPictureProfileActive: Boolean
        get() = videoRenderers.any { it is ReplayableCacheVideoRenderer && it.pictureActive }

    fun pictureBlock() = videoRenderers.firstNotNullOfOrNull { (it as? ReplayableCacheVideoRenderer)?.pictureBlock }

    val isPictureHdrSource: Boolean
        get() = pictureHdrSource

    fun notifyVideoOutputResolution(width: Int, height: Int) {
        val exo = internalPlayer ?: return
        if (width <= 0 || height <= 0) return
        EffectCanvas.set(width, height)
        val sizeChanged = width != lastOutputWidth || height != lastOutputHeight
        lastOutputWidth = width
        lastOutputHeight = height
        AppLog.i(
            "echo-output-size: ${width}x$height changed=$sizeChanged" +
                " renderers=" + videoRenderers.size + " effects=" + isPictureEffectsActive +
                " outputInvalid=" + videoOutputInvalid + " surfacePresent=" + outputSurfacePresent,
        )
        if (!outputSurfacePresent) {
            pendingOutputWidth = width
            pendingOutputHeight = height
            return
        }
        pendingOutputWidth = 0
        pendingOutputHeight = 0
        sendOutputResolution(width, height)
        if (RedrawPolicy.shouldRedrawOnGeometry(sizeChanged, isPlaying, redrawReady())) {
            redrawVideoFrame()
        }
    }

    private fun sendOutputResolution(width: Int, height: Int) {
        val exo = internalPlayer ?: return
        for (renderer in videoRenderers) {
            try {
                exo.createMessage(renderer)
                    .setType(Renderer.MSG_SET_VIDEO_OUTPUT_RESOLUTION)
                    .setPayload(Size(width, height))
                    .send()
            } catch (th: Throwable) {
                AppLog.e("PlayerEngine", "echo-picture-output-resolution failed", th)
            }
        }
    }

    private fun redrawReady(): Boolean {
        if (!isPictureEffectsActive) return false
        for (renderer in videoRenderers) {
            if (renderer is ReplayableCacheVideoRenderer) return true
        }
        return false
    }

    fun redrawVideoFrame() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { redrawVideoFrame() }
            return
        }
        if (redrawScheduled || !redrawReady()) return
        redrawScheduled = true
        mainHandler.post {
            redrawScheduled = false
            val exo = internalPlayer ?: return@post
            if (!isPictureEffectsActive) return@post
            try {
                exo.setVideoEffects(VideoFrameProcessor.REDRAW)
            } catch (th: Throwable) {
                AppLog.e("PlayerEngine", "echo-picture-redraw failed", th)
            }
        }
    }

    private fun applyFrameRateMatching() {
        val exo = internalPlayer ?: return
        val strategy = if (config.seamlessFrameRate && android.os.Build.VERSION.SDK_INT >= 30 && config.surfaceRender)
            C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS else C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
        for (renderer in videoRenderers) {
            try {
                exo.createMessage(renderer)
                    .setType(Renderer.MSG_SET_CHANGE_FRAME_RATE_STRATEGY)
                    .setPayload(strategy)
                    .send()
                AppLog.i("echo-frameRate strategy=$strategy -> ${renderer.javaClass.simpleName}")
            } catch (th: Throwable) {
                AppLog.i("echo-frameRate strategy=$strategy failed: $th")
            }
        }
    }

    val measuredFrameRate: Float
        get() = measuredFrameRateValue

    fun sampleFrameRate() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (frameRateWindowStartMs == 0L) {
            frameRateWindowStartMs = now
            renderedFrameCount.set(0)
            return
        }
        val elapsed = now - frameRateWindowStartMs
        if (elapsed < 1000) return
        measuredFrameRateValue = renderedFrameCount.getAndSet(0) * 1000f / elapsed
        frameRateWindowStartMs = now
    }

    fun setFrameRateTracking(enabled: Boolean) {
        frameRateTracking = enabled
        frameRateWindowStartMs = 0
        renderedFrameCount.set(0)
        if (enabled) measuredFrameRateValue = 0f
        applyFrameRateTracking()
    }

    private fun applyFrameRateTracking() {
        val exo = internalPlayer ?: return
        if (frameRateTracking) {
            exo.setVideoFrameMetadataListener(videoFrameListener)
        } else {
            exo.clearVideoFrameMetadataListener(videoFrameListener)
        }
    }

    fun setOnCuesListener(listener: ((List<Cue>) -> Unit)?) {
        trackSelection.onCuesListener = listener
    }

    fun setInternalSubtitleDelay(milliseconds: Int) {
        trackSelection.setInternalSubtitleDelay(milliseconds)
    }

    fun badgeTokens(): String {
        val exo = internalPlayer ?: return ""
        val video = exo.videoFormat ?: getSelectedVideoFormat()
        val audio = exo.audioFormat ?: getSelectedAudioFormat()
        val tags = com.github.avbox.osc.player.mediaBadgeFormatTokens(video, audio)
        val path = currentPlayPath.orEmpty().substringBefore('?').substringBefore('#')
        val container = when {
            video?.containerMimeType == "video/x-matroska" -> "MKV"
            video?.containerMimeType == "video/mp4" -> "MP4"
            path.endsWith(".mp4", true) -> "MP4"
            path.endsWith(".mkv", true) -> "MKV"
            else -> ""
        }
        val sub = trackSelection.getSelectedTextFormat()
        val language = when (sub?.language?.lowercase()) {
            "zh-hans","zh-cn","zh-sg","chs" -> "简中 CHS"
            "zh-hant","zh-tw","zh-hk","cht" -> "繁中 CHT"
            "en","eng" -> "英文 ENG"
            else -> ""
        }
        return listOf(tags, container, language, sub?.label.orEmpty().take(64)).joinToString(" ").trim()
    }

    fun badgeFilename() = android.net.Uri.parse(currentPlayPath.orEmpty()).lastPathSegment.orEmpty().takeLast(200)

    fun getSelectedVideoFormat(): Format? {
        return trackSelection.getSelectedVideoFormat()
    }

    fun getSelectedAudioFormat(): Format? {
        return trackSelection.getSelectedAudioFormat()
    }

    private fun reportVideoSizeFromTracks(tracks: Tracks) {
        for (group in tracks.groups) {
            if (group.type != C.TRACK_TYPE_VIDEO || !group.isSelected) continue
            for (i in 0 until group.length) {
                if (!group.isTrackSelected(i)) continue
                val format = group.getTrackFormat(i)
                pictureHdrSource = format.isHdrPicture()
                if (!isPictureEffectsActive) {
                    if (pictureHdrSource) {
                        AppLog.i("echo-picture-hdr: source=true")
                    }
                    return
                }
                if (format.width <= 0 || format.height <= 0) return
                var width = format.width
                var height = format.height
                if (format.rotationDegrees == 90 || format.rotationDegrees == 270) {
                    val rotated = width
                    width = height
                    height = rotated
                }
                AppLog.i(
                    "echo-picture-size: ${width}x$height rotation=${format.rotationDegrees} hdr=$pictureHdrSource",
                )
                videoSizeListener?.onVideoSizeChanged(width, height, 0)
                return
            }
        }
    }

    private fun reportAudioFormat(tracks: Tracks) {
        if (!isoSession) return
        for (group in tracks.groups) {
            if (group.type != C.TRACK_TYPE_AUDIO || !group.isSelected) continue
            for (i in 0 until group.length) {
                if (!group.isTrackSelected(i)) continue
                val format = group.getTrackFormat(i)
                val key = format.id + "|" + format.sampleMimeType
                if (key == lastAudioFormatLogged) return
                lastAudioFormatLogged = key
                AppLog.i("echo-iso-audio-format:${format.id}:${format.sampleMimeType}:ch=${format.channelCount}")
                return
            }
        }
    }

    internal fun reportVideoFailure(failure: RuntimeException, videoTrack: Format?) {
        val exo = internalPlayer ?: return
        exo.pause()
        handlePlayerError(PlaybackException(failure.message, failure, PlaybackException.ERROR_CODE_DECODING_FAILED), videoTrack)
    }

    private fun recoverAudio(exo: ExoPlayer, failedFormat: Format?, code: String): Boolean {
        val factory = audioRenderersFactory ?: return false
        val params = trackSelector.parameters
        if (C.TRACK_TYPE_AUDIO in params.disabledTrackTypes || isoSession) return false
        if (!triedAlternateAudio && params.overrides.keys.none { it.type == C.TRACK_TYPE_AUDIO }) {
            triedAlternateAudio = true
            val groups = audioCandidates.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
            val selected = groups.firstNotNullOfOrNull { group ->
                (0 until group.length).firstOrNull(group::isTrackSelected)?.let(group::getTrackFormat)
            }
            val alternative = selected?.let { active ->
                groups.flatMap { group ->
                    (0 until group.length).mapNotNull { index ->
                        if (!group.isTrackSupported(index) || group.isTrackSelected(index)) return@mapNotNull null
                        val rank = alternateAudioRank(active, group.getTrackFormat(index)) ?: return@mapNotNull null
                        Triple(group, index, rank)
                    }
                }.minByOrNull { it.third }
            }
            if (alternative != null) {
                val (group, index) = alternative
                disableTunnelingForRetry()
                val builder = trackSelector.buildUponParameters()
                recoveredAudioGroup = group.mediaTrackGroup
                AudioOutput.selectTrack(builder, group.mediaTrackGroup, index)
                trackSelector.setParameters(builder)
                AppLog.i("audio recovery: alternate track")
                exo.prepare()
                return true
            }
        }
        val step = factory.audioRecovery.next(
            failedFormat ?: exo.audioFormat ?: getSelectedAudioFormat(),
            code.startsWith("ERROR_CODE_AUDIO_TRACK"), config.pcmOnly, activeAudioDecoder,
        ) { factory.hasFfmpegAudio && AudioDecoderLookup.extensionChoice(it) != null } ?: return false
        disableTunnelingForRetry()
        AppLog.i("audio recovery: step=$step code=$code")
        exo.prepare()
        return true
    }

    private fun handlePlayerError(error: PlaybackException, videoTrack: Format? = null) {
        val codeName = error.errorCodeName
        lastErrorKindValue = classifyPlaybackError(error)
        lastErrorTrackKindValue = classifyTrackKind(error)
        val failedFormat = videoTrack ?: (error as? ExoPlaybackException)?.rendererFormat
            ?: if (lastErrorTrackKindValue == ERROR_TRACK_VIDEO) internalPlayer?.videoFormat else null
        val exo = internalPlayer
        if (exo != null && exo.playerError === error && lastErrorKindValue == ERROR_KIND_DECODE) {
            if (lastErrorTrackKindValue == ERROR_TRACK_AUDIO && recoverAudio(exo, failedFormat, codeName)) return
            if (lastErrorTrackKindValue == ERROR_TRACK_VIDEO && failedFormat != null &&
                !decoderRefreshTried && automaticVideoRecovery() && videoSurfaceReady() &&
                failedFormat.drmInitData == null && !com.github.avbox.osc.player.core.CodecPreferences.preferSoftwareDecode
            ) {
                decoderRefreshTried = true
                rotateDecoder()
                if (firstFrameMs < 0) exo.seekTo(lastSeekBeforePicture ?: startPositionMs)
                firstFrameWatchdog.reset()
                AppLog.i("video recovery: reinitialize hardware decoder")
                exo.prepare()
                return
            }
        }
        // Before the first picture the audio clock may already be several seconds ahead.
        // Keep the last user seek (or initial resume point) instead of skipping unseen footage.
        videoRecoveryPositionMs = if (lastErrorKindValue == ERROR_KIND_DECODE &&
            lastErrorTrackKindValue == ERROR_TRACK_VIDEO && failedFormat != null &&
            UhdRecovery.isRecoveryCandidate(failedFormat) && automaticVideoRecovery() && videoSurfaceReady()
        ) {
            if (firstFrameMs < 0) lastSeekBeforePicture ?: startPositionMs else currentPosition.coerceAtLeast(0)
        } else null
        lastErrorFormatIdValue = failedFormat?.id
        lastErrorCodeNameValue = if (isoSession && error.isDiscRangeFailure()) "ISO_RANGE_UNSUPPORTED" else codeName
        lastErrorHttpStatusValue = RetryPolicy.httpStatusForTip(error, SourcePolicy.isLocalProxyUrl(currentPlayPath))
        lastErrorExceedsDecodeCapabilityValue = exceedsDecodeCapability(codeName, error.message)
        lastErrorTenBitValue = isTenBitFormat(failedFormat?.colorInfo)
        AppLog.e("echo-Exo player error: code=$codeName decoder=$videoDecoderName mime=${failedFormat?.sampleMimeType}")
        lastTransport = RetryPolicy.transport(lastErrorHttpStatusValue, error)
        AppLog.i("echo-exo-player-error: code=$codeName transport=$lastTransport status=$lastErrorHttpStatusValue cause=${error.cause?.javaClass?.simpleName}")
        if (retryAsDisc(error)) return
        if (retryAsBdav(error)) {
            return
        }
        if (retryAsHls(error)) {
            return
        }
        for (listener in ArrayList(errorListeners)) {
            listener.onPlayerError(error, lastErrorKindValue)
        }
    }

    private fun retryAsDisc(error: PlaybackException): Boolean {
        if (isoSession || liveSource || retriedAsHls || firstFrameMs >= 0 ||
            error.errorCode != PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED) return false
        val failure = error.cause as? androidx.media3.exoplayer.source.UnrecognizedInputFormatException
        if (!mediaSources.detectedIso && !MediaSources.isoResponseHint(failure?.uri?.path, null)) return false
        // Replay the original request with its headers. Never reuse a signed redirect URL.
        isoSession = true
        SlowOpenSignal.disarm()
        IsoSessionSignal.markEscalated()
        AppLog.i("echo-iso-prepare-rap:response hint")
        return prepare()
    }

    private fun retryAsBdav(error: PlaybackException): Boolean {
        val exo = internalPlayer ?: return false
        val path = currentPlayPath ?: return false
        if (retriedAsBdav || isoSession || MediaSources.isM2tsUri(path)) {
            return false
        }
        if (error.errorCode != PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED) {
            return false
        }
        retriedAsBdav = true
        isoSession = true
        startPositionMs = 0L
        AppLog.i("echo-iso-bdav-retry:$path")
        val bdavSource = mediaSources.bdavMediaSource(path, copyHeaders(currentHeaders))
        mediaSource = bdavSource
        exo.setMediaSource(bdavSource, 0)
        startPositionApplied = true
        exo.prepare()
        exo.playWhenReady = true
        return true
    }

    private fun retryAsHls(error: PlaybackException): Boolean {
        val exo = internalPlayer ?: return false
        val path = currentPlayPath ?: return false
        if ((isoSession && !retriedAsBdav) || retriedAsHls || !isParsingError(error)) {
            return false
        }
        retriedAsHls = true
        AppLog.i("echo-Exo retry as HLS: $path")
        val hlsSource = mediaSources.hlsMediaSource(path, copyHeaders(currentHeaders)) ?: return false
        mediaSource = hlsSource
        retryAsHlsListener?.invoke()
        exo.setMediaSource(hlsSource, startPositionMs)
        startPositionApplied = true
        exo.prepare()
        exo.playWhenReady = true
        return true
    }

    private fun copyHeaders(headers: Map<String, String>?): Map<String, String>? =
        headers?.let { HashMap(it) }

    companion object {

        const val ERROR_KIND_UNKNOWN = 0
        const val ERROR_KIND_NETWORK = 1
        const val ERROR_KIND_DECODE = 2

        const val ERROR_TRACK_UNKNOWN = 0
        const val ERROR_TRACK_AUDIO = 1
        const val ERROR_TRACK_VIDEO = 2

        @JvmStatic
        fun classifyTrackKind(error: PlaybackException): Int =
            if (hasVideoDecodeFailure(error)) ERROR_TRACK_VIDEO
            else if (error.errorCodeName.startsWith("ERROR_CODE_AUDIO_TRACK")) ERROR_TRACK_AUDIO
            else classifyTrackKind((error as? ExoPlaybackException)?.rendererFormat?.sampleMimeType)

        @JvmStatic
        fun classifyPlaybackError(error: PlaybackException): Int =
            if (hasVideoDecodeFailure(error)) ERROR_KIND_DECODE else classifyError(error.errorCodeName)

        private fun hasVideoDecodeFailure(error: Throwable): Boolean =
            generateSequence(error) { it.cause }.take(8).any { it is DolbyVisionSampleException || it is FirstFrameTimeoutException || it is VideoStallException }

        @JvmStatic
        fun classifyTrackKind(mimeType: String?): Int = when {
            mimeType == null -> ERROR_TRACK_UNKNOWN
            mimeType.startsWith("audio/") -> ERROR_TRACK_AUDIO
            mimeType.startsWith("video/") -> ERROR_TRACK_VIDEO
            else -> ERROR_TRACK_UNKNOWN
        }
        const val ISO_SEEK_ZERO_TOLERANCE_MS = 1000L
        const val TEN_BIT = 10
        const val ISO_SEEK_RAP_ENABLED = true

        @JvmStatic
        fun classifyError(codeName: String?): Int {
            if (codeName == null) return ERROR_KIND_UNKNOWN
            if (codeName.startsWith("ERROR_CODE_IO") || codeName.startsWith("ERROR_CODE_PARSING")) return ERROR_KIND_NETWORK
            if (codeName.startsWith("ERROR_CODE_DECOD") || codeName.startsWith("ERROR_CODE_AUDIO_TRACK")) return ERROR_KIND_DECODE
            return ERROR_KIND_UNKNOWN
        }

        @JvmStatic
        fun isTenBitFormat(colorInfo: ColorInfo?): Boolean {
            if (colorInfo == null) return false
            return colorInfo.lumaBitdepth >= TEN_BIT || colorInfo.chromaBitdepth >= TEN_BIT
        }

        @JvmStatic
        fun exceedsDecodeCapability(codeName: String?, message: String?): Boolean {
            if (classifyError(codeName) != ERROR_KIND_DECODE) return false
            if (codeName == "ERROR_CODE_DECODING_FORMAT_UNSUPPORTED") return true
            if (codeName == "ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES") return true
            return message != null && message.contains("NO_EXCEEDS_CAPABILITIES")
        }

        @JvmStatic
        fun isParsingError(error: PlaybackException?): Boolean {
            val errorCode = error?.errorCode ?: return false
            return errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED ||
                errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ||
                errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
                errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED ||
                errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED
        }
    }

    fun interface VideoSizeListener {
        fun onVideoSizeChanged(width: Int, height: Int, unappliedRotationDegrees: Int)
    }

    fun getTrackInfo(): TrackInfo {
        return trackSelection.getTrackInfo()
    }

    fun setTrack(track: TrackInfoBean?) {
        if (track != null && track.renderId in videoRendererIndices) restoreVideoLimit()
        trackSelection.setTrack(track)
    }

    fun selectTrack(track: TrackInfoBean?) {
        trackSelection.selectTrack(track)
    }

    fun restoreTracks() {
        trackSelection.restoreTracks()
    }

    fun loadDefaultSubtitleTrack() {
        trackSelection.loadDefaultSubtitleTrack()
    }

    fun ensureSubtitleTrackSelected() {
        trackSelection.ensureSubtitleTrackSelected()
    }

    fun resetTrackSelection() {
        trackSelection.resetTrackSelection()
    }

    fun setContentKey(key: String?) {
        trackSelection.setContentKey(key)
    }

}
