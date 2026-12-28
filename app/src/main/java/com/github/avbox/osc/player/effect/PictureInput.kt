package com.github.avbox.osc.player.effect

import androidx.media3.common.ColorInfo
import androidx.media3.common.Format

internal fun Format.isHdrPicture(): Boolean =
    ColorInfo.isTransferHdr(colorInfo) || sampleMimeType == "video/dolby-vision" ||
        codecs?.startsWith("dv", ignoreCase = true) == true

internal fun pictureInputBlock(formats: Array<Format>, tunneling: Boolean): PictureEffectUnavailableReason? = when {
    tunneling -> PictureEffectUnavailableReason.Tunneling
    formats.isEmpty() || formats.any { it.drmInitData != null } -> PictureEffectUnavailableReason.DecoderUnsupported
    formats.any { it.isHdrPicture() } -> PictureEffectUnavailableReason.Hdr
    else -> null
}
