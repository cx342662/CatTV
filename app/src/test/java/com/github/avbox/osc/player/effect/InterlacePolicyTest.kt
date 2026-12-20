package com.github.avbox.osc.player.effect

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InterlacePolicyTest {
    // Sequence headers generated from FFmpeg testsrc2, 720x576 at 25 fps, with and without +ilme+ildct.
    private fun header(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test fun distinguishesAvcProgressiveAndFieldCapableSps() {
        val progressive = header("000000016764001eacd940b4126c0440000003004000000c83c58b6580")
        val field = header("000000016764001eacd940b424d8088000000300800000190f8a14cb")
        assertTrue(InterlacePolicy.interlaced("video/avc", listOf(field)))
        assertTrue(InterlacePolicy.interlaced("video/avc", listOf(field.copyOfRange(1, field.size))))
        assertFalse(InterlacePolicy.interlaced("video/avc", listOf(progressive)))
        assertFalse(InterlacePolicy.interlaced("video/hevc", listOf(field)))
        assertFalse(InterlacePolicy.interlaced("video/avc", listOf(field.copyOf(6))))
    }

    @Test fun requiresMpegSequenceExtensionWithProgressiveFlagClear() {
        val field = header("000001b32d024013ffffe018000001b5148200010000")
        val progressive = header("000001b32d024013ffffe018000001b5148a00010000")
        assertTrue(InterlacePolicy.interlaced("video/mpeg2", listOf(field)))
        assertFalse(InterlacePolicy.interlaced("video/mpeg2", listOf(progressive)))
        assertFalse(InterlacePolicy.interlaced("video/mpeg2", listOf(field.copyOf(18))))
        assertFalse(InterlacePolicy.interlaced("video/mpeg2", listOf(ByteArray(16_385))))
    }

    @Test fun limitsWorkToStandardRateAndSupportedFrameSize() {
        assertTrue(InterlacePolicy.eligible(720, 576, 25f, lowRam = true))
        assertTrue(InterlacePolicy.eligible(1920, 1080, 29.97f, lowRam = false))
        assertFalse(InterlacePolicy.eligible(1920, 1080, 30f, lowRam = true))
        assertFalse(InterlacePolicy.eligible(1920, 1080, 50f, lowRam = false))
        assertFalse(InterlacePolicy.eligible(3840, 2160, 25f, lowRam = false))
        assertFalse(InterlacePolicy.eligible(720, 575, 25f, lowRam = false))
        assertFalse(InterlacePolicy.eligible(-1, -1, -1f, lowRam = false))
    }

    @Test fun overloadNeedsABurstAndLastsUntilRendererReset() {
        val load = VideoFilterLoad()
        load.dropped(6, 5000)
        load.dropped(6, 8000)
        assertFalse(load.overloaded)
        load.dropped(2, 8200)
        assertTrue(load.overloaded)
        load.dropped(1, 12000)
        assertTrue(load.overloaded)
        load.reset()
        assertFalse(load.overloaded)
    }
}
