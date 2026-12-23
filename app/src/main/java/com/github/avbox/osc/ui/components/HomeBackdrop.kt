package com.github.avbox.osc.ui.components

import android.graphics.Color

private const val MAX_SATURATION = 0.14f
private const val LIGHT_VALUE = 0.96f
private const val DARK_VALUE = 0.24f

internal object HomeBackdrop {

    private val seeds = PosterSeedCache()

    fun has(pic: String?): Boolean = !pic.isNullOrEmpty() && seeds.has(pic)

    fun seedOf(pic: String?): Int? = pic?.takeIf { it.isNotEmpty() }?.let { seeds.get(it) }

    fun put(pic: String?, seed: Int?) {
        val key = pic?.takeIf { it.isNotEmpty() } ?: return
        seeds.put(key, seed)
    }

    fun categoryColor(seedArgb: Int, whiteText: Boolean): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(seedArgb, hsv)
        hsv[1] = if (whiteText) (hsv[1] * .82f).coerceAtMost(.72f) else (hsv[1] * .22f).coerceAtMost(.15f)
        hsv[2] = if (whiteText) .19f + hsv[2] * .11f else .97f
        return Color.HSVToColor(hsv)
    }

    fun surfaceOf(seedArgb: Int, isDark: Boolean): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(seedArgb, hsv)
        hsv[1] = hsv[1].coerceAtMost(MAX_SATURATION)
        hsv[2] = if (isDark) DARK_VALUE else LIGHT_VALUE
        return Color.HSVToColor(hsv)
    }
}
