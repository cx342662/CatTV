package com.github.avbox.osc.player.engine

import android.os.Build
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.extractor.text.CuesWithTiming

internal const val RETRY_EMPTY_RTSP = false

internal typealias SubtitleConsumer = androidx.media3.common.util.Consumer<CuesWithTiming>

internal fun MediaCodecVideoRenderer.Builder.configureVideoScheduling(dynamic: Boolean) = apply {
    experimentalSetParseAv1SampleDependencies(true)
    setEnableDurationToProgressUs(dynamic)
    if (Build.VERSION.SDK_INT >= 34) experimentalSetEnableMediaCodecBufferDecodeOnlyFlag(false)
}
