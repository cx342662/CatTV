package com.github.avbox.osc.player

object VideoOrientation {
    fun fullscreen(portrait: Boolean?, automatic: Boolean): Int? = when {
        !automatic -> null
        portrait == true -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        else -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    @JvmStatic
    fun isPortrait(width: Int, height: Int): Boolean = width > 0 && height > width

    @JvmStatic
    fun isUsableSize(width: Int, height: Int): Boolean = width > 0 && height > 0
}
