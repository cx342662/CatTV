package com.github.avbox.osc.player.engine

import androidx.media3.common.Flags
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.extractor.text.CuesWithTiming

internal const val RETRY_EMPTY_RTSP = true

internal typealias SubtitleConsumer = java.util.function.Consumer<CuesWithTiming>

internal fun MediaCodecVideoRenderer.Builder.configureVideoScheduling(dynamic: Boolean) = apply {
    val progress = Flags.FLAG_VIDEO_RENDERER_DURATION_TO_PROGRESS
    if (dynamic) Flags.enableFlag(progress) else Flags.disableFlag(progress)
    Flags.disableFlag(Flags.FLAG_ENABLE_MEDIACODEC_BUFFER_DECODE_ONLY)
}
