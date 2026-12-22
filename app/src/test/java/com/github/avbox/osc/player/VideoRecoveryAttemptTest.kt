package com.github.avbox.osc.player

import org.junit.Assert.*
import org.junit.Test

class VideoRecoveryAttemptTest {
    private val url = "https://media.example.test/movie.mkv"
    private val started = PlaybackAttemptState(playbackStarted = true, usedPreloadedResult = true)

    @Test fun recoveryIsLimitedToOneAttemptAndResetsOnNewContent() {
        val attempt = requireNotNull(started.recoverVideo(12000L, url, 2))
        assertEquals(12000L, attempt.videoRecoveryPositionMs)
        assertTrue(attempt.hasAutoSwitchedPlayer)
        assertFalse(attempt.allowSwitchPlayer)
        assertFalse(attempt.playbackStarted)
        assertFalse(attempt.usedPreloadedResult)
        assertTrue(attempt.hasRetriedAfterStart)
        assertTrue(attempt.hasRetriedSameUrlOnBoot)
        assertNull(attempt.recoverVideo(23000, url, 2))
        assertNull(attempt.resetAutoRetryLadder().recoverVideo(23000, url, 2))
        assertNull(attempt.beginSession().videoRecoveryPositionMs)
        assertNull(attempt.onLineSwitched().videoRecoveryPositionMs)
        val next = attempt.beginNewPlay()
        assertNull(next.videoRecoveryPositionMs)
        assertEquals(0L, next.recoverVideo(0, url, 2)?.videoRecoveryPositionMs)
    }

    @Test fun protectedPathsCastStoppedPlaybackAndExplicitChoicesDoNotSwitch() {
        for (attempt in listOf(started.copy(castPrepareOnly = true), started.copy(castAborted = true),
            started.copy(isoSession = true), started.copy(switchStopPending = true), started.copy(lastHttpStatus = 403),
            started.copy(hasAutoSwitchedPlayer = true), started.copy(hasAutoSwitchedDecode = true),
            started.copy(allowSwitchPlayer = false))) {
            assertNull(attempt.recoverVideo(0, url, 2))
        }
        for (player in listOf(3, 13)) assertNull(started.recoverVideo(0, url, player))
        for (target in listOf("", "data:application/dash+xml;base64,abcd", "content://example/tree/bdmv", "fd://3")) {
            assertNull(started.recoverVideo(0, target, 2))
        }
        for (target in listOf("http://127.0.0.1/proxy", "/storage/test.mp4", "file:///storage/test.mkv")) {
            assertNotNull(started.recoverVideo(0, target, 2))
        }
    }
}
