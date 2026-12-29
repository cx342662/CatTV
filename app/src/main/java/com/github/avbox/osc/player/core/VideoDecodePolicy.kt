package com.github.avbox.osc.player.core

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes

internal object VideoDecodePolicy {
    fun expensive(width: Int, height: Int, fps: Float, bitrate: Int, tenBit: Boolean, hdr: Boolean, av1: Boolean): Boolean {
        val pixels = width.coerceAtLeast(0).toLong() * height.coerceAtLeast(0)
        return pixels > 2560L * 1440 || maxOf(width, height) >= 3840 ||
            bitrate >= 40_000_000 || (pixels >= 1920L * 1080 && (fps > 50 || tenBit || hdr || av1))
    }

    fun expensive(format: Format): Boolean {
        val color = format.colorInfo
        return expensive(
            format.width, format.height, format.frameRate, format.bitrate,
            (color?.lumaBitdepth ?: 0) >= 10 || (color?.chromaBitdepth ?: 0) >= 10,
            color?.colorTransfer == C.COLOR_TRANSFER_ST2084 || color?.colorTransfer == C.COLOR_TRANSFER_HLG ||
                format.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION,
            format.sampleMimeType == MimeTypes.VIDEO_AV1,
        )
    }
}
