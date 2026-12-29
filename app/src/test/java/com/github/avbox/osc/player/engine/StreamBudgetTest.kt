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
