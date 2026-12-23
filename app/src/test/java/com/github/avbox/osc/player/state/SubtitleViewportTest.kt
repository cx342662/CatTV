package com.github.avbox.osc.player.state

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleViewportTest {
    @Test fun sizeTracksTheShortSideInPortraitAndInLandscape() {
        val settings = SubtitleLayout(sizeSp = 18)
        val landscape = settings.fit(800f, 360f, false, 1f)
        val portrait = settings.fit(360f, 800f, false, 1f)
        assertEquals(landscape.internalSize * 360, portrait.internalSize * 800, .01f)
        assertEquals(landscape.textSp, portrait.textSp, .01f)
        assertTrue(settings.fit(320f, 140f, true, 1f).textSp < landscape.textSp)
        assertTrue(SubtitleLayout(60, 0f, .4f, 2f, -.8f).fit(320f, 200f, false, 2f).internalBottom > 0f)
        assertTrue(SubtitleLayout(60, 0f, -.4f, 2f, .8f).fit(320f, 200f, false, 2f).internalBottom <= .8f)
    }
}
