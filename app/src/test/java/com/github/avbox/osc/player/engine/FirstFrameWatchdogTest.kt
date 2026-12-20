package com.github.avbox.osc.player.engine

import org.junit.Assert.*
import org.junit.Test

class FirstFrameWatchdogTest {
    private fun FirstFrameWatchdog.buffering(
        nowMs: Long,
        position: Long = 0L,
        buffered: Long = 3_000L,
        queued: Int = 1,
    ): Boolean = timedOut(
        nowMs, position, playing = false, hasVideo = true, surfaceReady = true,
        bufferingForPlayback = true, bufferedDurationMs = buffered, queuedVideoInputs = queued,
    )

    @Test fun decoderThatNeverReachesReadyTimesOutOnceWithBufferedInput() {
        val guard = FirstFrameWatchdog()
        assertFalse(guard.buffering(0))
        assertFalse(guard.buffering(9_999))
        assertTrue(guard.buffering(10_000))
        assertFalse(guard.buffering(40_000))
        assertFalse(guard.awaitingFrame)
    }

    @Test fun zeroProgressAtResumePositionAlsoDetectedAfterReady() {
        val guard = FirstFrameWatchdog()
        fun ready(now: Long) = guard.timedOut(
            now, 123_000L, true, true, true, bufferedDurationMs = 4_000L, queuedVideoInputs = 6,
        )
        assertFalse(ready(0))
        assertTrue(ready(10_000))
    }

    @Test fun waitingForNetworkOrDecoderInputDoesNotCountAsStalled() {
        val guard = FirstFrameWatchdog()
        assertFalse(guard.buffering(0))
        assertFalse(guard.buffering(11_000, buffered = 2_999))
        assertFalse(guard.buffering(24_000, buffered = 0))
        assertFalse(guard.buffering(36_000, queued = 0))
        assertFalse(guard.buffering(48_000))
        assertFalse(guard.buffering(57_999))
        assertTrue(guard.buffering(58_000))
    }

    @Test fun pausedSuppressedAudioOrMissingSurfaceResetBufferedWait() {
        for (condition in listOf(Triple(false, true, true), Triple(true, false, true), Triple(true, true, false))) {
            val guard = FirstFrameWatchdog()
            assertFalse(guard.buffering(0))
            assertFalse(guard.timedOut(
                11_000, 0, playing = false, hasVideo = condition.second, surfaceReady = condition.third,
                bufferingForPlayback = condition.first, bufferedDurationMs = 4_000L, queuedVideoInputs = 6,
            ))
            assertFalse(guard.buffering(30_000))
            assertTrue(guard.buffering(40_000))
        }
    }

    @Test fun seekingAndRenderingInvalidateStationaryTimeout() {
        val guard = FirstFrameWatchdog()
        assertFalse(guard.buffering(0))
        assertFalse(guard.buffering(10_000, position = 15_000))
        guard.resetWindow()
        assertFalse(guard.buffering(25_000, position = 15_000))
        guard.rendered()
        assertFalse(guard.buffering(50_000, position = 15_000))
    }

    @Test fun reportsOnlyOnceWhenVideoAdvancesWithoutAFrame() {
        val guard = FirstFrameWatchdog()
        assertTrue(guard.awaitingFrame)
        assertFalse(guard.timedOut(0, 100_000, true, true, true))
        assertFalse(guard.timedOut(14_999, 115_000, true, true, true))
        assertTrue(guard.timedOut(15_000, 115_001, true, true, true))
        assertFalse(guard.awaitingFrame)
        assertFalse(guard.timedOut(30_000, 130_000, true, true, true))
    }
    @Test fun pauseBufferingAudioAndMissingSurfaceDoNotAccumulateTime() {
        for (condition in listOf(Triple(false, true, true), Triple(true, false, true), Triple(true, true, false))) {
            val guard = FirstFrameWatchdog()
            guard.timedOut(0, 0, true, true, true)
            assertFalse(guard.timedOut(14_000, 14_000, condition.first, condition.second, condition.third))
            assertFalse(guard.timedOut(30_000, 15_000, true, true, true))
            assertTrue(guard.timedOut(45_000, 30_000, true, true, true))
        }
    }
    @Test fun renderedFrameAndStationaryPlaybackPreventFalseAlarms() {
        val guard = FirstFrameWatchdog()
        guard.timedOut(0, 0, true, true, true)
        assertFalse(guard.timedOut(30_000, 0, true, true, true))
        guard.rendered()
        assertFalse(guard.awaitingFrame)
        assertFalse(guard.timedOut(60_000, 60_000, true, true, true))
    }
    @Test fun surfaceChangesAndNewContentResetTheObservationWindow() {
        val guard = FirstFrameWatchdog()
        guard.timedOut(0, 0, true, true, true)
        guard.resetWindow()
        assertFalse(guard.timedOut(30_000, 30_000, true, true, true))
        guard.rendered()
        guard.reset()
        assertFalse(guard.timedOut(60_000, 60_000, true, true, true))
        assertTrue(guard.timedOut(75_000, 75_000, true, true, true))
    }
}
