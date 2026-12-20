package com.github.avbox.osc.player.engine

import androidx.media3.common.C
import org.junit.Assert.*
import org.junit.Test

class AdvancedPlaybackTest {
    @Test fun twoOverloadedWindowsRequired() {
        val guard = UhdRecovery()
        assertFalse(guard.sample(0, 0, 0, true))
        assertFalse(guard.sample(3000, 60, 15, true))
        assertTrue(guard.sample(6000, 120, 30, true))
    }

    @Test fun normalFramesSeeksAndStarvationNeverTriggerQualityLoss() {
        val guard = UhdRecovery()
        repeat(12) { assertFalse(guard.sample(it * 3000L, 70 * it, 2 * it, true)) }
        assertFalse(guard.sample(36000, 900, 190, true))
        assertFalse(guard.sample(39000, 925, 230, false))
        assertFalse(guard.sample(42000, 960, 280, true))
        guard.reset()
        assertFalse(guard.sample(45000, 990, 320, true))
        assertFalse(guard.sample(48000, 3, 2, true))
    }

    @Test fun scopeIncludesCinematicUhdAndValidHdOnly() {
        assertTrue(UhdRecovery.isUhd(3840, 1608))
        assertTrue(UhdRecovery.isUhd(2160, 3840))
        assertFalse(UhdRecovery.isUhd(2560, 1440))
        assertFalse(UhdRecovery.lowerRendition(-1, 1080))
        assertTrue(UhdRecovery.lowerRendition(1920, 804))
    }

    @Test fun audioAdvancesWhileTheVideoDecoderIsWedged() {
        val stall = VideoStallGuard()
        for (t in 0L..7000L step 1000) assertFalse(stall.sample(t, t, 35, 42, true))
        assertTrue(stall.sample(8000, 8000, 35, 42, true))
        stall.reset()
        for (t in 0L..20000L step 1000) assertFalse(stall.sample(t, t, 35, 42, false))
        for (t in 0L..20000L step 1000) assertFalse(stall.sample(t, t, (t / 1000).toInt(), 42, true))
    }

    @Test fun outputUsesTheSinkRatherThanTheSourceCodec() {
        val pcm = AudioOutput.describe(C.ENCODING_PCM_16BIT, 48000, 12, false)
        assertEquals("PCM 16-bit · 2ch · 48000 Hz", pcm)
        assertTrue(AudioOutput.describe(C.ENCODING_PCM_FLOAT, 48000, 252, false).contains("6ch"))
        assertFalse(AudioOutput.describe(C.ENCODING_DTS_HD, 48000, 12, false).contains("2ch"))
        assertTrue(AudioOutput.describe(C.ENCODING_OPUS, 48000, 12, true).contains("硬件卸载"))
        assertFalse(AudioOutput.describe(C.ENCODING_E_AC3_JOC, 48000, 12, false).contains("Atmos"))
    }
}
