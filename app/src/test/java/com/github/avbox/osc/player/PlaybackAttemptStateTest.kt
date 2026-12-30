package com.github.avbox.osc.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackAttemptStateTest {

    @Test fun videoOnlyPlaybackEndsSwitchOnlyAfterNewPlaybackStarts() {
        val resolving = PlaybackAttemptState(switchingPlayback = true)
        assertFalse(resolving.canFinishSwitch(hasAudio = false, playing = true))
        val started = resolving.copy(playbackStarted = true)
        assertFalse(started.canFinishSwitch(hasAudio = false, playing = false))
        assertTrue(started.canFinishSwitch(hasAudio = false, playing = true))
        assertFalse(started.stoppedForSourceSwitch().canFinishSwitch(hasAudio = false, playing = true))
        assertTrue(started.canFinishSwitch(hasAudio = true, playing = false))
    }

    @Test fun interruptResumesOnceEvenAfterRefreshingSameEpisode() {
        val state = PlaybackAttemptState(playbackStarted = true)
            .interruptedAt("episode1", 1860L, live = false)
        val first = state.beginNewPlay().takeRetryPosition("episode1")
        assertEquals(1860L, first.value)
        assertEquals(null, first.state.takeRetryPosition("episode1").value)
        val other = state.takeRetryPosition("episode2")
        assertEquals(null, other.value)
        assertEquals(null, other.state.retryPosition)
        assertEquals(null, state.beginSession().retryPosition)
        assertEquals(null, state.stoppedForSourceSwitch().retryPosition)
        assertEquals(null, state.onLineSwitched().retryPosition)
        assertEquals(null, state.userSelfRescue().retryPosition)
    }

    @Test fun liveStreamsAndFailedOpensNeverInheritRelativePositions() {
        val state = PlaybackAttemptState(playbackStarted = true)
        assertEquals(state, state.interruptedAt("live", 8000L, live = true))
        assertEquals(state, state.interruptedAt("vod", 0L, live = false))
        assertEquals(state, state.interruptedAt(null, 12000L, live = false))
        val opening = state.beginNewPlay()
        assertEquals(opening, opening.interruptedAt("vod", 12000L, live = false))
    }

    private fun bootRetriedState(): PlaybackAttemptState =
        PlaybackAttemptState(hasRetriedSameUrlOnBoot = true)

    @Test
    fun sameUrlRetry_defaultsToFalse() {
        assertFalse(PlaybackAttemptState().hasRetriedSameUrlOnBoot)
    }

    @Test
    fun sameUrlRetry_clearedByBeginNewPlay() {
        assertFalse(bootRetriedState().beginNewPlay().hasRetriedSameUrlOnBoot)
    }

    @Test
    fun sameUrlRetry_clearedByUserSelfRescue() {
        assertFalse(bootRetriedState().userSelfRescue().hasRetriedSameUrlOnBoot)
    }

    @Test
    fun sameUrlRetry_clearedByLadderReset() {
        assertFalse(bootRetriedState().resetAutoRetryLadder().hasRetriedSameUrlOnBoot)
    }

    @Test
    fun sameUrlRetry_keptBySessionBoundary() {
        assertTrue(bootRetriedState().beginSession().hasRetriedSameUrlOnBoot)
    }

    @Test
    fun preloadedResultFlag_clearedByBeginNewPlay() {
        val st = PlaybackAttemptState(usedPreloadedResult = true).beginNewPlay()
        assertFalse(st.usedPreloadedResult)
    }

    @Test
    fun httpStatus_clearedByBeginNewPlay() {
        assertEquals(0, PlaybackAttemptState(lastHttpStatus = 403).beginNewPlay().lastHttpStatus)
    }

    @Test
    fun httpStatus_clearedBySessionBoundary() {
        assertEquals(0, PlaybackAttemptState(lastHttpStatus = 500).beginSession().lastHttpStatus)
    }

    @Test
    fun triedLines_clearedByLadderReset() {
        val st = PlaybackAttemptState(triedLineFlags = setOf("a", "b")).resetAutoRetryLadder()
        assertTrue(st.triedLineFlags.isEmpty())
    }

    @Test
    fun triedLine_addedWithoutMutatingSource() {
        val base = PlaybackAttemptState()
        val next = base.withTriedLine("line1")
        assertTrue(base.triedLineFlags.isEmpty())
        assertEquals(setOf("line1"), next.triedLineFlags)
    }

    @Test
    fun skipEndLatch_defaultsArmedAndConsumedOnce() {
        val base = PlaybackAttemptState()
        assertTrue(base.skipEndPending)
        val consumed = base.consumeSkipEnd()
        assertFalse(consumed.skipEndPending)
        assertTrue(base.skipEndPending)
    }

    @Test
    fun skipEndLatch_notRearmedByBeginNewPlay() {
        assertFalse(PlaybackAttemptState(skipEndPending = false).beginNewPlay().skipEndPending)
    }

    @Test fun rejectedMediaAddressRefreshesOnceAndKeepsProgress() {
        val rejected = PlaybackAttemptState(lastHttpStatus = 403, playbackStarted = true, usedPreloadedResult = true)
        assertTrue(rejected.isAddressError())
        assertTrue(rejected.copy(lastHttpStatus = 410).isAddressError())
        assertFalse(rejected.copy(lastHttpStatus = 401).isAddressError())
        assertFalse(rejected.copy(lastHttpStatus = 500).isAddressError())
        assertFalse(rejected.copy(isoSession = true).isAddressError())
        val refresh = requireNotNull(rejected.refreshRejectedAddress("episode-1"))
        assertTrue(refresh.consumeRefreshKeepsProgress().value)
        assertFalse(rejected.isForbiddenRefresh("episode-1"))
        assertTrue(refresh.isForbiddenRefresh("episode-1"))
        assertFalse(refresh.isForbiddenRefresh("episode-2"))
        assertFalse(refresh.copy(lastHttpStatus = 410).isForbiddenRefresh("episode-1"))
        assertFalse(refresh.beginNewPlay().isForbiddenRefresh("episode-1"))
        assertFalse(refresh.userSelfRescue().isForbiddenRefresh("episode-1"))
        assertFalse(refresh.usedPreloadedResult)
        assertFalse(refresh.playbackStarted)
        val retry = refresh.beginNewPlay()
        assertEquals("episode-1", retry.refreshedHttpKey)
        assertFalse(retry.canUsePreload("episode-1"))
        assertTrue(retry.canUsePreload("episode-2"))
        assertFalse(PlaybackAttemptState(recoveredOpenKey = "episode-2").canUsePreload("episode-2"))
        assertFalse(retry.isAddressError())
        assertEquals(null, retry.copy(lastHttpStatus = 403).refreshRejectedAddress("episode-1"))
        assertEquals(null, retry.onLineSwitched().refreshedHttpKey)
        assertEquals(null, retry.beginSession().refreshedHttpKey)
        assertEquals(null, retry.userSelfRescue().refreshedHttpKey)
    }
}
