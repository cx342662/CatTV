package com.github.avbox.osc.player

import android.content.pm.ActivityInfo

object VideoOrientation {
    enum class Mode { Landscape, Device, Video }

    fun entryMode(phone: Boolean, followDevice: Boolean = false, shortDrama: Boolean = false): Mode = when {
        !phone -> Mode.Video
        followDevice -> Mode.Device
        shortDrama -> Mode.Video
        else -> Mode.Landscape
    }

    fun initialFullscreen(mode: Mode, portrait: Boolean?): Int = when (mode) {
        // Phone rotation changes the player layout. Portrait belongs to the inline detail page.
        Mode.Device, Mode.Landscape -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        Mode.Video -> videoDirection(portrait)
    }

    fun fullscreen(portrait: Boolean?, automatic: Boolean): Int? =
        if (automatic) videoDirection(portrait) else null

    private fun videoDirection(portrait: Boolean?): Int =
        if (portrait == true) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE

    @JvmStatic
    fun isPortrait(width: Int, height: Int): Boolean = width > 0 && height > width

    @JvmStatic
    fun isUsableSize(width: Int, height: Int): Boolean = width > 0 && height > 0
}
