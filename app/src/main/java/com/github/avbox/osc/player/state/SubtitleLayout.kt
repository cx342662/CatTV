package com.github.avbox.osc.player.state

/** Fractions of the visible player. No source-image dimensions enter this calculation. */
internal data class SubtitleLayout(
    val sizeSp: Int = 16,
    val horizontal: Float = 0f,
    val vertical: Float = 0f,
    val internalScale: Float = 1f,
    val internalLift: Float = 0f,
) {
    fun fit(width: Float, height: Float, preview: Boolean, fontScale: Float): SubtitleFrame {
        val short = minOf(width, height).coerceAtLeast(1f)
        val h = height.coerceAtLeast(1f)
        val bottom = minOf(.08f, .12f * short / h) - vertical
        val cap = (short * .085f / fontScale.coerceAtLeast(1f)).coerceAtLeast(10f)
        val requested = sizeSp * if (preview) .6f else 1f
        return SubtitleFrame(
            textSp = requested.coerceIn(10f, cap),
            bottom = bottom.coerceIn(.01f, .8f),
            internalBottom = (bottom + internalLift).coerceIn(.01f, .8f),
            internalSize = (.0533f * short * internalScale).coerceIn(9f, maxOf(9f, short * .11f)) / h,
        )
    }
}

internal data class SubtitleFrame(
    val textSp: Float,
    val bottom: Float,
    val internalBottom: Float,
    val internalSize: Float,
)
