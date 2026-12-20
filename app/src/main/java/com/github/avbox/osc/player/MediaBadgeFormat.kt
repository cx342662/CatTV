package com.github.avbox.osc.player

import androidx.media3.common.C
import androidx.media3.common.Format

internal fun mediaBadgeFormatTokens(video: Format?, audio: Format?): String {
    val tags = mutableListOf<String>()
    if (video != null) {
        val quality = com.github.avbox.osc.player.state.VideoSizeGate.qualityTag(video.width, video.height)
        when (quality) {
            "8K" -> tags.add("8K")
            "2160P", "4K" -> tags.add("4K")
            "1440P", "1080P", "720P", "480P" -> tags.add(quality.lowercase())
        }
        video.colorInfo?.lumaBitdepth?.takeIf { it in 8..16 }?.let { tags.add("$it-bit") }
        if (video.frameRate > 0f) tags.add("${Math.round(video.frameRate)}fps")
    }
    when (video?.sampleMimeType) {
        "video/hevc" -> tags.add("HEVC H.265")
        "video/avc" -> tags.add("AVC H.264")
        "video/av01" -> tags.add("AV1")
        "video/x-vnd.on2.vp9" -> tags.add("VP9")
        "video/dolby-vision" -> tags.add("Dolby Vision")
    }
    if (video?.sampleMimeType != "video/dolby-vision") when (video?.colorInfo?.colorTransfer) {
        C.COLOR_TRANSFER_ST2084 -> tags.add("HDR")
        C.COLOR_TRANSFER_HLG -> tags.add("HLG")
        C.COLOR_TRANSFER_SDR -> tags.add("SDR")
    }
    when (audio?.sampleMimeType) {
        "audio/mp4a-latm" -> tags.add("AAC")
        "audio/ac3" -> tags.add("AC3 Dolby Digital")
        "audio/eac3" -> tags.add("EAC3 DDP")
        "audio/eac3-joc" -> tags.add("EAC3 JOC")
        "audio/true-hd" -> tags.add("TrueHD")
        "audio/vnd.dts" -> tags.add("DTS")
        "audio/vnd.dts.hd" -> tags.add("DTS-HD")
        "audio/flac" -> tags.add("FLAC")
        "audio/opus" -> tags.add("Opus")
        "audio/mpeg" -> tags.add("MP3")
    }
    when (audio?.channelCount) {
        1 -> tags.add("1.0")
        2 -> tags.add("2.0")
        6 -> tags.add("6ch")
        8 -> tags.add("8ch")
    }
    return tags.joinToString(" ")
}
