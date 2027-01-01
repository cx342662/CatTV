package com.github.avbox.osc.player.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamBudgetTest {
    private val stream = StreamBudget()
    private val profile = AdaptiveBufferProfile.forDevice(512, false)
    @Test fun liveAndWeakNetwork() {
        stream.reset("https://example.org/live.M3U8?token=abc", true)
        assertEquals(45000, stream.ceilingMs(profile, 50000000))
        stream.bitrate = 4000000
        assertEquals(18000, stream.ceilingMs(profile, 50000000))
        assertEquals(45000, stream.ceilingMs(profile, 4500000))
        assertEquals(16000, stream.ceilingMs(AdaptiveBufferProfile.forDevice(128,true), 50000000))
    }
    @Test fun onlyFirstHealthyHttpStartGetsShorterPreroll() {
        fun fast(us: Long = 260000L, estimate: Long = 18000000L, speed: Float = 1f,
                 stalled: Boolean = false, memory: Int = 512) =
            stream.canStartEarly(AdaptiveBufferProfile.forDevice(memory, false), estimate, us, speed, stalled)
        for (path in listOf("file:///local","p2p://x","https://example.org/live")) {
            stream.reset(path, path.endsWith("live"))
            stream.videoFormat(4000000,1920,1080)
            assertEquals(false, fast())
        }
        stream.reset("https://example.org/vod",false)
        assertEquals(false,fast())
        stream.videoFormat(4000000,3840,2160)
        assertEquals(false,fast())
        stream.videoFormat(4000000,1920,1080)
        assertEquals(false,fast(259999L))
        assertEquals(false,fast(estimate=5000000L))
        assertEquals(false,fast(speed=2f))
        assertEquals(false,fast(stalled=true))
        assertEquals(false,fast(650000L,memory=128))
        assertEquals(true,fast())
        assertEquals(true,fast(360000L,memory=256))
        stream.ready()
        assertEquals(false,fast())
    }

    @Test fun episodeAndPeer() {
        stream.reset("p2p://live", true)
        stream.bitrate = 25000000
        assertEquals(45000, stream.ceilingMs(profile, 60000000))
        stream.reset("https://example.org/vod", false)
        assertEquals(-1, stream.bitrate)
        stream.bitrate = 25000000
        assertEquals(22000, stream.ceilingMs(profile, 60000000))
    }
}
