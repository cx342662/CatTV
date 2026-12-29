package com.github.avbox.osc.player

import com.github.avbox.osc.player.PhonePlaybackRotation.Action
import com.github.avbox.osc.player.PhonePlaybackRotation.Tilt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhonePlaybackRotationTest {
    private val rotation = PhonePlaybackRotation()

    private fun full(tilt: Tilt) = rotation.onTilt(tilt, full = true, inline = true, rotateToExpand = false)
    private fun inline(tilt: Tilt, rotate: Boolean = false) =
        rotation.onTilt(tilt, full = false, inline = true, rotateToExpand = rotate)

    @Test fun landscapePlaybackCollapsesAndRestoresWithoutTheSeparateAutoExpandSetting() {
        rotation.enterFullscreen(follow = true)
        assertNull(full(Tilt.Portrait)) // The phone was upright when the user tapped play.
        assertNull(full(Tilt.Landscape))
        assertEquals(Action.Collapse, full(Tilt.Portrait))
        assertNull(full(Tilt.Portrait))
        rotation.leaveFullscreen(landscape = true)
        assertNull(inline(Tilt.Portrait))
        assertEquals(Action.Expand, inline(Tilt.Landscape))
        assertTrue(rotation.shouldResumeFollowing())
        rotation.enterFullscreen(follow = rotation.shouldResumeFollowing())
        assertEquals(Action.Collapse, full(Tilt.Portrait))
    }

    @Test fun manualExitStaysInlineUntilTheNextDeliberateRotation() {
        rotation.enterFullscreen(follow = true)
        full(Tilt.Landscape)
        rotation.leaveFullscreen(landscape = true)
        assertNull(inline(Tilt.Landscape, rotate = true))
        assertNull(inline(Tilt.Portrait))
        assertNull(inline(Tilt.Landscape))
        assertEquals(Action.Expand, inline(Tilt.Landscape, rotate = true))
    }

    @Test fun manualDirectionAndClosingPlaybackCancelFollowing() {
        rotation.enterFullscreen(follow = true)
        full(Tilt.Landscape)
        rotation.enterFullscreen(follow = false)
        assertNull(full(Tilt.Portrait))
        rotation.enterFullscreen(follow = true)
        full(Tilt.Landscape)
        assertEquals(Action.Collapse, full(Tilt.Portrait))
        rotation.reset()
        assertFalse(rotation.shouldResumeFollowing())
        assertNull(inline(Tilt.Landscape))
        assertNull(rotation.onTilt(Tilt.Landscape, full = false, inline = false, rotateToExpand = true))
    }

    @Test fun ambiguousAnglesDoNotChangePlayback() {
        for (degrees in listOf(-1, 45, 135, 225, 315)) assertNull(PhonePlaybackRotation.tilt(degrees))
        for (degrees in listOf(0, 180, 359)) assertEquals(Tilt.Portrait, PhonePlaybackRotation.tilt(degrees))
        for (degrees in listOf(90, 270)) assertEquals(Tilt.Landscape, PhonePlaybackRotation.tilt(degrees))
    }
}
