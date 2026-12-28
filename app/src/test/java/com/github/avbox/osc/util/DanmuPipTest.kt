package com.github.avbox.osc.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmuPipTest {
    private val settings = DanmuSettingsConfig(true, DanmuStyle(), "")

    @Test fun enteringAndLeavingPipDoesNotChangeNormalVisibility() {
        assertTrue(settings.canDisplay(false, false, false))
        assertFalse(settings.canDisplay(true, false, false))
        assertTrue(settings.canDisplay(false, false, false))
        assertTrue(settings.copy(showInPip = true).canDisplay(true, false, false))
    }

    @Test fun optInCannotOverrideOtherReasonsForHidingDanmu() {
        val optedIn = settings.copy(showInPip = true)
        for (pip in listOf(true, false)) {
            assertFalse(optedIn.copy(open = false).canDisplay(pip, false, false))
            assertFalse(optedIn.canDisplay(pip, true, false))
            assertFalse(optedIn.canDisplay(pip, false, true))
        }
    }
}
