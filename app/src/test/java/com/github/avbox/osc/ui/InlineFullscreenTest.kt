package com.github.avbox.osc.ui

import org.junit.Assert.*
import org.junit.Test

class InlineFullscreenTest {
    @Test fun inlineEntryIsImmediateWithoutSlide() {
        val next = DetailFullScreenSlide.enterInline(DetailFullScreenSlideState())
        assertTrue(next?.fullScreen == true)
        assertFalse(next?.entering == true)
        assertFalse(next?.exiting == true)
    }
    @Test fun repeatedTapAndExitDoNotStartAnotherTransition() {
        assertNull(DetailFullScreenSlide.enterInline(DetailFullScreenSlideState(fullScreen = true)))
        assertNull(DetailFullScreenSlide.enterInline(DetailFullScreenSlideState(exiting = true)))
    }
    @Test fun sourceActorsAreDistinctAndExcludePlaceholderValues() {
        assertEquals(listOf("演员甲", "演员乙", "演员丙"), sourceCastNames("演员甲,演员乙 /演员丙、演员甲;未知"))
        assertTrue(sourceCastNames(null).isEmpty())
        assertTrue(sourceCastNames("暂无").isEmpty())
    }
}
