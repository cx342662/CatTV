package com.github.avbox.osc.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoOrientationTest {
    @Test fun fullscreenLoadsLandscapeAndRespectsManualRotation() {
        org.junit.Assert.assertEquals(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            VideoOrientation.fullscreen(null, true))
        org.junit.Assert.assertNull(VideoOrientation.fullscreen(null, false))
        org.junit.Assert.assertNull(VideoOrientation.fullscreen(true, false))
        org.junit.Assert.assertNull(VideoOrientation.fullscreen(false, false))
        org.junit.Assert.assertEquals(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT,
            VideoOrientation.fullscreen(true, true))
        org.junit.Assert.assertEquals(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            VideoOrientation.fullscreen(false, true))
    }


    @Test
    fun portraitWhenTallerThanWide() {
        assertTrue(VideoOrientation.isPortrait(1080, 1920))
    }

    @Test
    fun landscapeWhenWiderThanTall() {
        assertFalse(VideoOrientation.isPortrait(1920, 1080))
    }

    @Test
    fun notPortraitWhenSizeUnavailable() {
        assertFalse(VideoOrientation.isPortrait(0, 0))
        assertFalse(VideoOrientation.isPortrait(0, 1920))
        assertFalse(VideoOrientation.isPortrait(1080, 0))
    }

    @Test
    fun notPortraitWhenSquare() {
        assertFalse(VideoOrientation.isPortrait(1080, 1080))
    }

    @Test
    fun usableSizeRequiresBothDimensions() {
        assertTrue(VideoOrientation.isUsableSize(1080, 1920))
        assertTrue(VideoOrientation.isUsableSize(1920, 1080))
        assertFalse(VideoOrientation.isUsableSize(0, 0))
        assertFalse(VideoOrientation.isUsableSize(0, 1920))
        assertFalse(VideoOrientation.isUsableSize(1080, 0))
    }
}
