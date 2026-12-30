package com.github.avbox.osc.player

import com.github.avbox.osc.player.core.RetryPolicy
import com.github.avbox.osc.player.core.RetryPolicy.Transport
import com.github.avbox.osc.player.engine.AdaptiveBufferProfile
import com.github.avbox.osc.player.engine.StreamBudget
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import org.junit.Assert.*
import org.junit.Test

class PlaybackNetworkPolicyTest {
    @Test fun authenticationAndTlsAreTerminal() {
        assertEquals(Transport.AUTH, RetryPolicy.transport(401))
        assertNull(RetryPolicy.liveDelay(0, Transport.AUTH))
        assertEquals(Transport.TLS, RetryPolicy.transport(0, Exception(SSLHandshakeException("test"))))
        assertNull(RetryPolicy.liveDelay(0, Transport.TLS))
    }

    @Test fun reconnectBackoffIsBounded() {
        assertEquals(Transport.DNS, RetryPolicy.transport(0, Exception(UnknownHostException())))
        assertEquals(Transport.TIMEOUT, RetryPolicy.transport(0, SocketTimeoutException()))
        assertEquals(Transport.SERVER, RetryPolicy.transport(503))
        assertEquals(2000L, RetryPolicy.liveDelay(0, RetryPolicy.transport(429)))
        assertEquals(500L, RetryPolicy.liveDelay(0, Transport.TIMEOUT))
        assertEquals(1500L, RetryPolicy.liveDelay(1, Transport.TIMEOUT))
        assertNull(RetryPolicy.liveDelay(2, Transport.TIMEOUT))
    }

    @Test fun autoSwitchStopsWhenAllChannelsLoopOrReachLimit() {
        val cycle = RetryPolicy.LiveCycle()
        assertTrue(cycle.allowSwitch(0, 0, 0))
        assertTrue(cycle.allowSwitch(0, 0, 1))
        assertFalse(cycle.allowSwitch(0, 0, 0))
        cycle.reset()
        repeat(8) { assertTrue(cycle.allowSwitch(0, it, 0)) }
        assertFalse(cycle.allowSwitch(0, 8, 0))
    }

    @Test fun repeatedEpisodeAndLineTransitionsResetErrors() {
        var state = PlaybackAttemptState()
        for (episode in 1..20) {
            if (episode % 2 == 0) state = state.onLineSwitched()
            state = state.beginNewPlay()
            assertEquals(0, state.lastHttpStatus)
            assertNull(state.videoRecoveryPositionMs)
            val code = listOf(403, 404, 410, 416)[episode % 4]
            val key = "episode-$episode"
            val rejected = state.copy(lastHttpStatus = code)
            assertTrue(rejected.isAddressError())
            state = requireNotNull(rejected.refreshRejectedAddress(key))
            assertNull(state.copy(lastHttpStatus = code).refreshRejectedAddress(key))
        }
    }

    @Test fun speculativeWorkOnlyStartsNearEndWithEnoughData() {
        assertFalse(PreloadCachePolicy.ready(-1, 1, 9000, 1f))
        assertFalse(PreloadCachePolicy.ready(3600000, 1200000, 9000, 1f))
        assertFalse(PreloadCachePolicy.ready(3600000, 3550000, 3000, 1f))
        assertFalse(PreloadCachePolicy.ready(3600000, 3550000, 9000, 2f))
        assertTrue(PreloadCachePolicy.ready(3600000, 3550000, 9000, 1f))
        assertTrue(PreloadCachePolicy.ready(60000, 58000, 2000, 1f))
    }

    @Test fun unusableMediaRefreshesOnceAndKeepsPlaybackPosition() {
        val state = PlaybackAttemptState(playbackStarted = true, usedPreloadedResult = true)
        assertNull(state.refreshRejectedAddress("ep1"))
        assertNull(state.copy(isoSession = true).refreshRejectedAddress("ep1", invalidContent = true))
        val refreshed = requireNotNull(state.refreshRejectedAddress("ep1", invalidContent = true))
        assertTrue(refreshed.refreshKeepsProgress)
        assertFalse(refreshed.usedPreloadedResult)
        assertFalse(refreshed.canUsePreload("ep1"))
        assertNull(refreshed.beginNewPlay().refreshRejectedAddress("ep1", invalidContent = true))
        assertNotNull(refreshed.onLineSwitched().refreshRejectedAddress("ep1", invalidContent = true))
        assertNotNull(refreshed.beginNewPlay().refreshRejectedAddress("ep2", invalidContent = true))
    }

    @Test fun stallsRaiseTimeTargetWithinDeviceLimits() {
        val profile = AdaptiveBufferProfile.forDevice(512, false)
        val budget = StreamBudget()
        budget.reset("a.mp4", false)
        budget.bitrate = 25_000_000
        assertEquals(22000, budget.ceilingMs(profile, 60_000_000))
        budget.stalls = 2
        assertEquals(45000, budget.ceilingMs(profile, 60_000_000))
        budget.reset("b", false)
        assertEquals(0, budget.stalls)
    }
}
