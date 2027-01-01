package com.github.avbox.osc.player.engine.iso

import com.github.avbox.osc.player.engine.MediaSources
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IsoRangeGuardTest {
    @org.junit.Test
    fun rangeFailureSurvivesLoaderWrapping() {
        val wrapped = java.io.IOException(IsoFormatException("parse").apply { initCause(DiscRangeException()) })
        org.junit.Assert.assertTrue(wrapped.isDiscRangeFailure())
        org.junit.Assert.assertFalse(java.net.SocketTimeoutException().isDiscRangeFailure())
    }

    @Test fun preventsLinearSkippingOfMultiGigabyteResponses() {
        val request = "bytes=40000000000-40000004095"
        assertFalse(IsoRangeGuard.accepts(request, 200, null))
        assertFalse(IsoRangeGuard.accepts(request, 206, "bytes 0-4095/50000000000"))
        assertFalse(IsoRangeGuard.accepts(request, 206, null))
        assertTrue(IsoRangeGuard.accepts(request, 206, "bytes 40000000000-40000004095/50000000000"))
        assertTrue(IsoRangeGuard.accepts(request, 403, null))
        assertTrue(IsoRangeGuard.accepts("bytes=0-4095", 200, null))
    }

    @Test fun m2tsIsRecognizedFromTheActualPathRatherThanQueryStrings() {
        assertTrue(MediaSources.isM2tsUri("https://disc.example/BDMV/STREAM/00100.M2TS?t=1"))
        assertTrue(MediaSources.isM2tsUri("file:///media/00000.m2ts"))
        assertFalse(MediaSources.isM2tsUri("https://disc.example/index.m3u8?next=00100.m2ts"))
    }
}
