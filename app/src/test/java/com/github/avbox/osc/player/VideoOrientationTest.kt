package com.github.avbox.osc.player

import android.content.pm.ActivityInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoOrientationTest {
    @Test
    fun normalPhoneFullscreenStartsAndStaysLandscapeByDefault() {
        val mode = VideoOrientation.entryMode(phone = true)
        assertEquals(VideoOrientation.Mode.Landscape, mode)
        for (portrait in listOf(null, true, false)) {
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
                VideoOrientation.initialFullscreen(mode, portrait))
            assertNull(VideoOrientation.fullscreen(portrait, automatic = mode == VideoOrientation.Mode.Video))
        }
    }

    @Test
    fun followingThePhoneKeepsFullscreenLandscapeAndUsesInlineForPortrait() {
        val mode = VideoOrientation.entryMode(phone = true, followDevice = true)
        assertEquals(VideoOrientation.Mode.Device, mode)
        for (portrait in listOf(null, true, false)) {
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
                VideoOrientation.initialFullscreen(mode, portrait))
            assertNull(VideoOrientation.fullscreen(portrait, automatic = mode == VideoOrientation.Mode.Video))
        }
        assertEquals(VideoOrientation.Mode.Video, VideoOrientation.entryMode(phone = false, followDevice = true))
    }

    @Test
    fun tabletAndShortDramaKeepVideoOrientationWithLandscapeFallback() {
        val mode = VideoOrientation.entryMode(phone = false)
        assertEquals(VideoOrientation.Mode.Video, mode)
        assertEquals(mode, VideoOrientation.entryMode(phone = true, shortDrama = true))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            VideoOrientation.initialFullscreen(mode, portrait = null))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            VideoOrientation.initialFullscreen(mode, portrait = false))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT,
            VideoOrientation.initialFullscreen(mode, portrait = true))
    }

    @Test
    fun videoSizeOnlyChangesOrientationInVideoMode() {
        for (portrait in listOf(null, true, false)) {
            assertNull(VideoOrientation.fullscreen(portrait, automatic = false))
        }
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, VideoOrientation.fullscreen(true, true))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, VideoOrientation.fullscreen(false, true))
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
