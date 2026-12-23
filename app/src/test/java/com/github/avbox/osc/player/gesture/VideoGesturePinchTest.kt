package com.github.avbox.osc.player.gesture

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoGesturePinchTest {
    @Test fun scaleBoundsSnapAndFocus() {
        assertEquals(.5f, VideoPinch(.1f).scale(1f), .001f)
        assertEquals(3f, VideoPinch(2f).scale(2f), .001f)
        assertEquals(1f, VideoPinch(finished = true).scale(.97f), .001f)
        assertEquals(1f, VideoPinch(Float.NaN).scale(1f), .001f)
        val zoom = VideoPinch(2f)
        assertEquals(100f, zoom.offset(0f, 400f, 0f, 1000, 1000, 1f, 2f), .001f)
        assertEquals(500f, zoom.offset(100f, 0f, 1200f, 1000, 1000, 2f, 2f), .001f)
        assertEquals(0f, zoom.offset(100f, 0f, 0f, 1000, 400, 1f, 2f), .001f)
    }
}
