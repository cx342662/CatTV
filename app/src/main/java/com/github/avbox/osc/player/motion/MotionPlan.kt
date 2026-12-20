package com.github.avbox.osc.player.motion

import kotlin.math.abs
import kotlin.math.min

internal data class MotionLevels(val at48: Int, val at60: Int) {
    private fun validated(height: Int) = height.takeIf { it == 360 || it == 540 } ?: 0
    fun height(fps: Int) = when (fps) {
        48 -> validated(at48)
        60 -> validated(at60)
        else -> 0
    }

    fun choices() = buildList {
        add(0)
        if (height(48) > 0 || height(60) > 0) add(1)
        if (height(48) > 0) add(48)
        if (height(60) > 0) add(60)
    }

    companion object {
        fun qualified(microsPerSecond: Int) = microsPerSecond in 1..680_000
    }
}

internal data class MotionPlan(val fps: Int, val width: Int, val height: Int, val scaled: Boolean) {
    fun filter() = buildString {
        append("@catmotion:lavfi=[")
        if (scaled) append("scale=w=$width:h=$height:flags=fast_bilinear,")
        append("format=pix_fmts=yuv420p,minterpolate=fps=$fps:mi_mode=mci:mc_mode=obmc:")
        append("me_mode=bilat:me=epzs:mb_size=16:search_param=16:scd=fdiff]")
    }

    companion object {
        fun choose(levels: MotionLevels, mode: Int, input: Double, w: Int, h: Int, refresh: Float): MotionPlan? {
            if (mode == 0 || !input.isFinite() || !refresh.isFinite() ||
                w !in 160..1920 || h !in 120..1080 || w % 2 != 0 || h % 2 != 0) return null
            val cinema = abs(input - 24.0) < .15
            if (!cinema && abs(input - 25.0) >= .15 && abs(input - 30.0) >= .15) return null
            val fps = if (mode == 1) {
                if (cinema && levels.height(48) > 0) 48 else 60
            } else mode
            val limit = levels.height(fps)
            if (limit == 0 || refresh + .5f < fps || fps <= input) return null
            val maxWidth = limit * 16 / 9
            val scale = min(1.0, min(maxWidth.toDouble() / w, limit.toDouble() / h))
            val width = (w * scale).toInt() and -2
            val height = (h * scale).toInt() and -2
            if (width < 160 || height < 120) return null
            return MotionPlan(fps, width, height, scale < 1.0)
        }
    }
}

internal class MotionGuard {
    private var drops: Int? = null
    private var previousTime: Double? = null
    private var bad = 0
    fun reset() {
        drops = null
        previousTime = null
        bad = 0
    }
    /** One sample per second. A seek, a pause or a network wait invalidates the window. */
    fun stop(time: Double, lost: Int?, avSync: Double?, measuredFps: Double?, target: Int): Boolean {
        val before = previousTime
        val last = drops
        drops = lost
        previousTime = time
        if (before == null || time < before || time - before > 2.5) {
            bad = 0
            return false
        }
        val fallingBehind = time - before < .65 ||
            (lost != null && last != null && lost - last >= 4) ||
            (avSync != null && abs(avSync) >= .13) ||
            (measuredFps != null && measuredFps > 0 && measuredFps < target * .78)
        bad = if (fallingBehind) bad + 1 else 0
        return bad >= 2
    }
}
