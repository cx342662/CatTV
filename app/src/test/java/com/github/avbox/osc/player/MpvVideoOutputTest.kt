package com.github.avbox.osc.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MpvVideoOutputTest {
    @Test fun compatibilityRecoveryHasAReshapingRendererBeforeTheFirstFrame() {
        val init = MpvVideoOutput.initialOptions(recovery = true)
        assertEquals("gpu-next,gpu", init["vo"])
        assertEquals("bt.709", init["target-prim"])
        assertEquals("srgb", init["target-trc"])
        assertEquals("no", init["target-colorspace-hint"])
        assertEquals("auto", init["tone-mapping"])
        assertEquals("perceptual", init["gamut-mapping-mode"])
        val output = MpvVideoOutput(true, "no")
        assertTrue(output.fileOptions(5, null).isEmpty())
        assertTrue(output.hasDolbyVision)
        assertFalse(output.incompatibleColor("gpu-next", "dolbyvision"))
    }

    @Test fun lowMemoryRecoveryWithP5SwitchesOffMediaCodecOnce() {
        val output = MpvVideoOutput(true, "mediacodec-copy")
        assertEquals(mapOf("hwdec" to "no"), output.fileOptions(5, null))
        assertTrue(output.fileOptions(5, "dolbyvision").isEmpty())
    }

    @Test fun manualP5UsesTheSameDisplayMappingAsRecoveryAndChangesVoLast() {
        val output = MpvVideoOutput(false, "mediacodec")
        val options = output.fileOptions(5, "bt.2020-ncl")
        assertEquals("no", options["hwdec"])
        assertEquals(MpvVideoOutput.initialOptions(true), options - "hwdec")
        assertEquals("vo", options.keys.last())
        assertTrue(output.fileOptions(5, "dolbyvision").isEmpty())
        assertTrue(output.fileOptions(null, "dolbyvision").isEmpty())
    }

    @Test fun detectsLateFrameMetadataEvenWithoutContainerProfile() {
        val output = MpvVideoOutput(false, "mediacodec-copy")
        assertTrue(output.fileOptions(null, null).isEmpty())
        assertFalse(output.hasDolbyVision)
        assertEquals("gpu-next,gpu", output.fileOptions(null, "dolbyvision")["vo"])
        assertTrue(output.hasDolbyVision)
        assertTrue(output.fileOptions(5, "dolbyvision").isEmpty())
    }

    @Test fun ordinarySdrAndHdrAreUnchangedEvenFollowingADolbyEpisode() {
        assertEquals(mapOf("vo" to "gpu"), MpvVideoOutput.initialOptions(false))
        val previous = MpvVideoOutput(false, "no")
        previous.fileOptions(null, "dolbyvision")
        val output = MpvVideoOutput(false, "mediacodec-copy")
        assertTrue(output.fileOptions(null, "bt.709").isEmpty())
        assertTrue(output.fileOptions(0, "bt.2020-ncl").isEmpty())
        assertFalse(output.hasDolbyVision)
        assertFalse(output.incompatibleColor("gpu", "bt.709"))
    }

    @Test fun acceptsBackwardCompatibleBaseLayerWithHardwareDecoding() {
        for (profile in listOf(7, 8)) {
            val output = MpvVideoOutput(false, "mediacodec-copy")
            val options = output.fileOptions(profile, "bt.2020-ncl")
            assertFalse("hwdec" in options)
            assertFalse(output.incompatibleColor("gpu", "bt.2020-ncl"))
        }
    }

    @Test fun videoTrackChangeDoesNotCarryOverTheProfile5ErrorCheck() {
        val output = MpvVideoOutput(true, "no")
        output.fileOptions(5, "dolbyvision")
        output.onTrackChange()
        assertTrue(output.fileOptions(null, "bt.709").isEmpty())
        assertFalse(output.incompatibleColor("gpu-next", "bt.709"))
    }

    @Test fun legacyRendererWithRawDolbyMetadataIsReportedAsIncompatible() {
        val output = MpvVideoOutput(false, "no")
        output.fileOptions(null, "dolbyvision")
        assertTrue(output.incompatibleColor("gpu", "dolbyvision"))
        assertFalse(output.incompatibleColor("gpu-next", "dolbyvision"))
    }

    @Test fun metadataAloneDoesNotProveThatProfile5WasRenderedCorrectly() {
        val output = MpvVideoOutput(true, "no")
        output.fileOptions(5, null)
        assertFalse(output.incompatibleColor(null, "dolbyvision"))
        assertFalse(output.incompatibleColor("gpu-next", null))
        assertTrue(output.incompatibleColor("gpu", "dolbyvision"))
        assertTrue(output.incompatibleColor("gpu-next", "bt.2020-ncl"))
        assertFalse(output.incompatibleColor("gpu-next", "dolbyvision"))
    }
}
