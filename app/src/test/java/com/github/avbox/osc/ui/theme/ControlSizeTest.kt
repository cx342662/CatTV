package com.github.avbox.osc.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Test

class ControlSizeTest {
    @Test fun boundariesAndRecommendedValues() {
        listOf(60, 75, 80, 85, 95, 100, 120).forEach { assertEquals(it, normalizeControlSize(it)) }
        assertEquals(60, normalizeControlSize(0))
        assertEquals(120, normalizeControlSize(200))
        assertEquals(85, normalizeControlSize(83))
        assertEquals(80, normalizeControlSize(82))
    }
}
