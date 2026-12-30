package com.github.avbox.osc.ui

import org.junit.Assert.*
import org.junit.Test

class AdaptiveTest {
    @Test fun resize() {
        for ((w,h) in listOf(360 to 800, 800 to 360, 915 to 412, 599 to 960, 1024 to 420)) {
            assertFalse(Adaptive(w,h,"auto").tablet)
            assertTrue(Adaptive(w,h,"tablet").tablet)
        }
        for ((w,h) in listOf(600 to 960, 720 to 820, 800 to 1280, 1024 to 1366, 900 to 1440)) {
            assertTrue(Adaptive(w,h,"auto").tablet)
            assertTrue(Adaptive(h,w,"auto").split)
            assertFalse(Adaptive(h,w,"phone").tablet)
        }
    }
    @Test fun televisionSwitchesToWideLayoutAfterRotation() {
        for ((width, height) in listOf(640 to 360, 800 to 450, 960 to 540, 1280 to 720)) {
            assertFalse(Adaptive(width, height, "phone", television = true).split)
            assertFalse(Adaptive(height, width, "tablet", television = true).split)
            assertTrue(Adaptive(width, height, "tablet", television = true).split)
        }
        assertFalse(Adaptive(640, 360, "auto", television = true).split)
        assertFalse(Adaptive(640, 360, "tablet").split)
        assertFalse(Adaptive(480, 320, "tablet", television = true).split)
    }

    @Test fun cards() {
        val l = Adaptive(1280,800,"auto")
        assertEquals(9,l.columns(1248))
        assertEquals(5,l.columns(1248,true))
        assertTrue(l.hero in 480f..540f)
        assertTrue(l.card(true)>l.card())
    }

    @Test fun tabletHomeDensity() {
        for (width in listOf(1152, 1280, 1366, 1440)) {
            val layout = Adaptive(width, 800, "auto")
            val count = (width - layout.homeInset * 2 + 12) / (layout.card() + 12)
            assertTrue(count in 5.99f..7.01f)
            assertTrue(layout.heroExtension > 0)
        }
        assertEquals(0f, Adaptive(900, 412, "auto").heroExtension, .01f)
    }
}
