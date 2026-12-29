package com.github.avbox.osc.player.effect

import android.content.Context
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.Format
import androidx.media3.common.VideoFrameProcessor
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererConfiguration
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.source.SampleStream
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.PlaybackVideoGraphWrapper
import androidx.media3.exoplayer.video.VideoFrameReleaseControl
import com.github.avbox.osc.player.core.DecodeKindRule
import com.github.avbox.osc.player.core.VideoCodecObserver
import com.github.avbox.osc.player.core.CodecPreferences
import com.github.avbox.osc.player.core.VideoDecodePolicy
import com.github.avbox.osc.player.effect.anime4k.Anime4kEffect
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys

class ReplayableCacheVideoRenderer(
    builder: MediaCodecVideoRenderer.Builder,
    private val lateThresholdToDropDecoderInputUs: Long,
    private val videoCodecObserver: VideoCodecObserver?,
    private val displayContext: Context,
) : MediaCodecVideoRenderer(builder) {

    private val load = VideoFilterLoad()
    @Volatile internal var retryAfterDecoder: String? = null
    @Volatile internal var lastDecoder: String? = null
        private set

    override fun getDecoderInfos(selector: MediaCodecSelector, format: Format, requiresSecureDecoder: Boolean): List<MediaCodecInfo> {
        val decoders = super.getDecoderInfos(selector, format, requiresSecureDecoder)
        if (requiresSecureDecoder || format.drmInitData != null || CodecPreferences.preferSoftwareDecode) return decoders
        val expensive = VideoDecodePolicy.expensive(format)
        val failed = retryAfterDecoder
        val candidates = if (expensive) decoders.filter { it.hardwareAccelerated && !it.softwareOnly } else decoders
        val ranked = candidates.sortedBy { codec ->
            when {
                !codec.hardwareAccelerated || codec.softwareOnly -> 3
                !runCatching { codec.isFormatSupported(displayContext, format) }.getOrDefault(false) -> 2
                codec.name == failed -> 1
                else -> 0
            }
        }
        AppLog.i("video candidates=${ranked.size} first=${ranked.firstOrNull()?.name} protected=$expensive " +
            "size=${format.width}x${format.height} fps=${format.frameRate} bitrate=${format.bitrate} " +
            "codec=${format.codecs} bits=${format.colorInfo?.lumaBitdepth} transfer=${format.colorInfo?.colorTransfer}")
        return ranked
    }
    private var interlace: InterlaceEffect? = null
    private var userEffects = emptyList<Effect>()
    private var inputReady = false
    @Volatile internal var pictureBlock: PictureEffectUnavailableReason? = null
        private set
    @Volatile internal var pictureActive = false
        private set
    @Volatile internal var filtersActive = false
        private set

    // Media3 creates the graph during onEnabled, before onInputFormatChanged.
    // Inspect the original formats here, even when Dolby Vision is adapted later.
    internal fun withInputInspection(target: Renderer): Renderer = object : ForwardingRenderer(target) {
        override fun enable(configuration: RendererConfiguration, formats: Array<Format>, stream: SampleStream,
            positionUs: Long, joining: Boolean, mayRenderStartOfStream: Boolean, startPositionUs: Long,
            offsetUs: Long, mediaPeriodId: MediaPeriodId) {
            prepareFilters(formats, configuration.tunneling)
            super.enable(configuration, formats, stream, positionUs, joining, mayRenderStartOfStream,
                startPositionUs, offsetUs, mediaPeriodId)
        }
    }

    private fun prepareFilters(formats: Array<Format>, tunnel: Boolean) {
        load.reset()
        inputReady = true
        interlace?.permitted = false
        interlace = null
        // Keep secure video and HDR on the platform path, even if the SDR user profile is enabled.
        pictureBlock = pictureInputBlock(formats, tunnel)
        if (pictureBlock == null && formats.size <= 16 && KV.get(KVKeys.AUTO_DEINTERLACE, false)) {
            val memory = displayContext.getSystemService(android.app.ActivityManager::class.java)
            val candidate = InterlaceEffect(load, memory?.isLowRamDevice == true)
            if (formats.all(candidate::accepts)) {
                interlace = candidate
                candidate.permitted = true
                AppLog.i("echo-deinterlace: spatial comb filter enabled")
            }
        }
        applyFilters()
    }

    override fun setVideoEffects(videoEffects: List<Effect>) {
        if (videoEffects == VideoFrameProcessor.REDRAW) {
            super.setVideoEffects(videoEffects)
            return
        }
        userEffects = videoEffects.map { effect ->
            if (effect is Anime4kEffect) Anime4kEffect(load).also { it.tier = effect.tier } else effect
        }
        // Delay opening the graph until enable() supplies the selected source metadata.
        if (inputReady) applyFilters()
    }

    private fun applyFilters() {
        val first = interlace
        val effects = when {
            pictureBlock != null -> emptyList()
            first == null -> userEffects
            else -> listOf(first) + userEffects
        }
        if (effects.isNotEmpty() || filtersActive) super.setVideoEffects(effects)
        filtersActive = effects.isNotEmpty()
    }

    override fun onInputFormatChanged(formatHolder: FormatHolder): androidx.media3.exoplayer.DecoderReuseEvaluation? {
        val format = formatHolder.format
        interlace?.let { it.permitted = format != null && it.accepts(format) }
        return super.onInputFormatChanged(formatHolder)
    }

    override fun setPlaybackSpeed(currentPlaybackSpeed: Float, targetPlaybackSpeed: Float) {
        load.speed = currentPlaybackSpeed
        super.setPlaybackSpeed(currentPlaybackSpeed, targetPlaybackSpeed)
    }

    override fun updateDroppedBufferCounters(droppedInputBufferCount: Int, droppedBufferCount: Int) {
        super.updateDroppedBufferCounters(droppedInputBufferCount, droppedBufferCount)
        load.dropped(droppedInputBufferCount + droppedBufferCount, SystemClock.elapsedRealtime())
    }

    override fun getMediaCodecConfiguration(
        codecInfo: androidx.media3.exoplayer.mediacodec.MediaCodecInfo,
        format: androidx.media3.common.Format,
        crypto: android.media.MediaCrypto?,
        codecOperatingRate: Float,
    ): MediaCodecAdapter.Configuration {
        val config = super.getMediaCodecConfiguration(codecInfo, format, crypto, codecOperatingRate)
        val mode = com.github.avbox.osc.player.state.PlaybackSettingsState.config.hdrMode
        if (mode != 1 && android.os.Build.VERSION.SDK_INT >= 31 && !codecInfo.secure &&
            format.sampleMimeType != "video/dolby-vision" && format.colorInfo?.colorTransfer in listOf(C.COLOR_TRANSFER_ST2084, C.COLOR_TRANSFER_HLG) &&
            !config.mediaFormat.containsKey(android.media.MediaFormat.KEY_COLOR_TRANSFER_REQUEST)) {
            val displays = displayContext.getSystemService(android.hardware.display.DisplayManager::class.java)
            val types = runCatching { displays?.displays?.singleOrNull()?.hdrCapabilities?.supportedHdrTypes }.getOrNull()
            val transfer = format.colorInfo?.colorTransfer
            if (HdrOutput.requestSdr(transfer, types, mode) &&
                format.codecs?.contains("dv", ignoreCase = true) != true &&
                !androidx.media3.common.util.Util.isTv(displayContext)) {
                config.mediaFormat.setInteger(android.media.MediaFormat.KEY_COLOR_TRANSFER_REQUEST, android.media.MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                AppLog.i("echo-hdr: requested platform SDR mapping")
            }
        }
        return config
    }

    override fun createPlaybackVideoGraphWrapper(
        context: Context,
        videoFrameReleaseControl: VideoFrameReleaseControl,
    ): PlaybackVideoGraphWrapper =
        PlaybackVideoGraphWrapper.Builder(context, videoFrameReleaseControl)
            .setEnablePlaylistMode(true)
            .experimentalSetLateThresholdToDropInputUs(
                if (lateThresholdToDropDecoderInputUs != C.TIME_UNSET) {
                    -lateThresholdToDropDecoderInputUs
                } else {
                    C.TIME_UNSET
                },
            )
            .setClock(clock)
            .setEnableReplayableCache(true)
            .build()

    override fun onCodecInitialized(
        name: String,
        configuration: MediaCodecAdapter.Configuration,
        initializedTimestampMs: Long,
        initializationDurationMs: Long,
    ) {
        super.onCodecInitialized(name, configuration, initializedTimestampMs, initializationDurationMs)
        val info = configuration.codecInfo
        lastDecoder = name
        val kind = DecodeKindRule.kindOf(name, info.hardwareAccelerated, info.softwareOnly)
        videoCodecObserver?.onCodecInitialized(name, kind)
        AppLog.i(
            "echo-exo-codec-init: name=$name kind=$kind hw=${info.hardwareAccelerated}" +
                " swOnly=${info.softwareOnly} preferSoft=${CodecPreferences.preferSoftwareDecode} initMs=$initializationDurationMs",
        )
    }

    override fun onEnabled(joining: Boolean, mayRenderFirstFrame: Boolean) {
        super.onEnabled(joining, mayRenderFirstFrame)
        pictureActive = pictureBlock == null && userEffects.isNotEmpty()
        AppLog.i("echo-exo-renderer: enabled joining=$joining firstFrame=$mayRenderFirstFrame")
    }

    override fun onDisabled() {
        inputReady = false
        pictureActive = false
        pictureBlock = null
        interlace?.permitted = false
        AppLog.i("echo-exo-renderer: disabled")
        super.onDisabled()
    }

    override fun onReset() {
        AppLog.i("echo-exo-renderer: reset")
        super.onReset()
    }

    override fun handleMessage(messageType: Int, message: Any?) {
        if (messageType == Renderer.MSG_SET_VIDEO_OUTPUT_RESOLUTION && getSurface() == null) {
            AppLog.i("echo-exo-renderer: drop output-size (surface null)")
            return
        }
        super.handleMessage(messageType, message)
    }
}
