package com.github.avbox.osc.player.effect

import androidx.media3.container.NalUnitUtil

/** Capability is not proof that every frame is interlaced. Also check for combing in the shader. */
internal object InterlacePolicy {
    fun eligible(width: Int, height: Int, rate: Float, lowRam: Boolean): Boolean =
        width in 16..1920 && height in 16..1080 && height % 2 == 0 &&
            (rate == -1f || rate > 0f && rate <= 31f) && (!lowRam || width <= 720 && height <= 576)

    fun interlaced(mime: String?, data: List<ByteArray>): Boolean {
        if (mime != "video/avc" && mime != "video/mpeg2") return false
        if (data.size > 16) return false
        for (bytes in data) {
            if (bytes.size > 16_384) return false
            // Media3 supplies Annex B AVC parameter sets, or the MPEG-2 sequence header.
            for (i in 0 until bytes.size - 3) {
                if (bytes[i] != 0.toByte() || bytes[i + 1] != 0.toByte() || bytes[i + 2] != 1.toByte()) continue
                val header = i + 3
                val code = bytes[header].toInt() and 0xff
                if (mime == "video/avc" && (code and 0x9f) == 7) {
                    return try {
                        val sps = NalUnitUtil.parseSpsNalUnit(bytes, header, bytes.size)
                        !sps.frameMbsOnlyFlag && sps.bitDepthLumaMinus8 == 0 && sps.bitDepthChromaMinus8 == 0
                    } catch (_: RuntimeException) {
                        false
                    }
                }
                if (mime == "video/mpeg2" && code == 0xb5 && header + 6 < bytes.size &&
                    (bytes[header + 1].toInt() and 0xf0) == 0x10) {
                    // sequence_extension_id (4), profile_and_level_indication (8), progressive_sequence (1).
                    return (bytes[header + 2].toInt() and 0x08) == 0
                }
            }
        }
        return false
    }
}
