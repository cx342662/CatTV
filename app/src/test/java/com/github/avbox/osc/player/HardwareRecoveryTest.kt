package com.github.avbox.osc.player

import com.github.avbox.osc.player.core.VideoDecodePolicy
import com.github.avbox.osc.player.engine.PlayerEngine
import org.junit.Assert.*
import org.junit.Test

class HardwareRecoveryTest {
    @Test fun respectsExplicitChoicesAndLimitsMemory() {
        fun profile(decoder: String, free: Long, low: Boolean = false) =
            MpvPlaybackProfile.choose(decoder, true, 512, low, 256, free)
        assertEquals("no", profile("no", 1024).decoder)
        assertEquals("mediacodec-copy", profile("mediacodec-copy", 1024).decoder)
        assertEquals("mediacodec,mediacodec-copy", profile("auto", 1024, true).decoder)
        assertEquals(32, profile("auto", 1024, true).budgetMb)
        assertEquals(32, profile("auto", 200).budgetMb)
        assertEquals(128, profile("auto", 1200).budgetMb)
        assertEquals(256, profile("auto", 2048).budgetMb)
        val older = MpvPlaybackProfile.choose("auto", false, 256, false, 0, 900)
        assertEquals("mediacodec-copy", older.decoder)
        assertEquals("56MiB", older.options["demuxer-max-bytes"])
        assertEquals("8MiB", older.options["demuxer-max-back-bytes"])
    }

    @Test fun hdrPrefersCopyOnlyOncePerFile() {
        val video = MpvVideoOutput(false, MpvPlaybackProfile.DIRECT)
        assertFalse(video.needsCopy("mediacodec", "bt.709"))
        assertTrue(video.needsCopy("mediacodec", "pq"))
        assertFalse(video.needsCopy("mediacodec", "pq"))
        assertFalse(MpvVideoOutput(false, "no").needsCopy("mediacodec", "hlg"))
    }

    @Test fun rejectsUnmeasuredSoftwareFallbackForHeavyContent() {
        fun heavy(width: Int = 1920, fps: Float = 24f, rate: Int = 0, ten: Boolean = false, hdr: Boolean = false, av1: Boolean = false) =
            VideoDecodePolicy.expensive(width, 1080, fps, rate, ten, hdr, av1)
        assertFalse(heavy())
        assertTrue(heavy(width = 3840))
        assertTrue(heavy(fps = 60f))
        assertTrue(heavy(rate = 51_000_000))
        assertTrue(heavy(ten = true))
        assertTrue(heavy(hdr = true))
        assertTrue(heavy(av1 = true))
    }

    @Test fun audioSinkFailureIsIndependentOfVideo() {
        assertEquals(PlayerEngine.ERROR_KIND_DECODE, PlayerEngine.classifyError("ERROR_CODE_AUDIO_TRACK_WRITE_FAILED"))
        assertEquals(PlayerEngine.ERROR_KIND_NETWORK, PlayerEngine.classifyError("ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT"))
    }
}
