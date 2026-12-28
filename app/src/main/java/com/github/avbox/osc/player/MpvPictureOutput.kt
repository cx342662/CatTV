package com.github.avbox.osc.player

import com.github.avbox.osc.player.effect.PictureProfile
import kotlin.math.ln
import kotlin.math.roundToInt

internal class MpvPictureOutput(
    private var selected: PictureProfile,
    private val write: (String, String) -> Unit,
) {
    private var applied = properties(PictureProfile.OFF)
    private var ready = false
    var hdr = false
        private set

    fun onVideoOutput(dolbyVision: Boolean, transfer: String?) {
        val blocked = dolbyVision || when (transfer?.lowercase()) {
            null, "" -> hdr
            "pq", "hlg", "st2084", "smpte2084", "smpte-st-2084", "arib-std-b67" -> true
            else -> false
        }
        if (ready && blocked == hdr) return
        ready = true
        hdr = blocked
        update()
    }

    fun select(profile: PictureProfile) {
        selected = profile
        if (ready) update()
    }

    private fun update() {
        val next = properties(if (hdr) PictureProfile.OFF else selected.clamped())
        val previous = applied
        applied = next
        for ((name, value) in next) {
            if (previous[name] != value) write(name, value)
        }
    }

    private fun properties(profile: PictureProfile): Map<String, String> {
        fun percent(value: Float) = (value * 100f).roundToInt().coerceIn(-100, 100).toString()
        return mapOf(
            "saturation" to percent(profile.saturation - 1f),
            "contrast" to percent(profile.contrast - 1f),
            "brightness" to percent(profile.brightness),
            "gamma" to percent(ln(profile.gamma) / ln(8f)),
            "hue" to percent(profile.hue / 180f),
            "sharpen" to profile.sharpness.toString(),
        )
    }
}
