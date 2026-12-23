package com.github.avbox.osc.player.gesture

import kotlin.math.abs

/** Distance change and movement of the two fingertips in player coordinates. */
data class VideoPinch(
    val factor: Float = 1f,
    val focusX: Float = 0f,
    val focusY: Float = 0f,
    val panX: Float = 0f,
    val panY: Float = 0f,
    val finished: Boolean = false,
) {
    internal fun scale(current: Float): Float {
        if (finished && abs(current - 1f) <= .05f) return 1f
        if (!factor.isFinite() || factor <= 0f) return current
        return (current * factor).coerceIn(.5f, 3f)
    }

    // Keep the point under the fingers stationary and never pan past the picture edge.
    internal fun offset(
        previous: Float, focus: Float, pan: Float, viewport: Int, picture: Int, oldScale: Float, newScale: Float,
    ): Float {
        if (newScale <= 1f) return 0f
        val limit = ((picture * newScale - viewport) * .5f).coerceAtLeast(0f)
        val pivot = focus - viewport * .5f
        return (pivot + (previous - pivot) * (newScale / oldScale) + pan).coerceIn(-limit, limit)
    }
}
