package com.github.avbox.osc.player

import com.github.avbox.osc.player.effect.PicturePreset
import com.github.avbox.osc.player.effect.PictureProfile
import org.junit.Assert.*
import org.junit.Test

class MpvPictureOutputTest {
    private val options = mutableMapOf<String, String>()
    private val profile = PictureProfile(
        saturation = 1.5f, contrast = 0.8f, brightness = 0.1f, gamma = 2f, hue = -90f, sharpness = 0.5f,
    )

    @Test fun fileLoadAppliesTheProfileOnlyOnceAndResetClearsAllSixNativeOptions() {
        var writes = 0
        val output = MpvPictureOutput(profile) { name, value ->
            writes++
            options[name] = value
        }
        output.onVideoOutput(false, "bt.1886")
        assertEquals(
            mapOf(
                "saturation" to "50", "contrast" to "-20", "brightness" to "10",
                "gamma" to "33", "hue" to "-50", "sharpen" to "0.5",
            ),
            options,
        )
        output.onVideoOutput(false, "srgb")
        output.select(profile)
        assertEquals(6, writes)
        output.select(profile.copy(hue = 180f))
        assertEquals("100", options["hue"])
        assertEquals(7, writes)
        output.select(PictureProfile.OFF)
        assertTrue(options.values.all { it.toFloat() == 0f })
        assertEquals(13, writes)
    }

    @Test fun hdrAndDolbyVisionBypassAndRestoreTheLatestSelection() {
        val output = MpvPictureOutput(profile) { key, value -> options[key] = value }
        output.onVideoOutput(false, "srgb")
        output.onVideoOutput(false, "pq")
        assertTrue(output.hdr)
        assertTrue(options.values.all { it.toFloat() == 0f })
        output.select(PictureProfile.of(PicturePreset.Vivid))
        output.onVideoOutput(false, null)
        output.onVideoOutput(false, "HLG")
        output.onVideoOutput(true, "srgb")
        assertTrue(output.hdr)
        assertTrue(options.values.all { it.toFloat() == 0f })
        output.onVideoOutput(false, "bt.709")
        assertFalse(output.hdr)
        assertEquals("26", options["saturation"])
        assertEquals("0", options["hue"])
    }

    @Test fun invalidValuesAreSanitizedBeforeCallingNativeCode() {
        val output = MpvPictureOutput(profile) { key, value -> options[key] = value }
        output.select(PictureProfile(saturation = 8f, gamma = Float.NaN, contrast = -2f, hue = -300f))
        assertTrue(options.isEmpty())
        output.onVideoOutput(false, "srgb")
        assertEquals(mapOf("saturation" to "100", "contrast" to "-50", "hue" to "-100"), options)
    }
}
