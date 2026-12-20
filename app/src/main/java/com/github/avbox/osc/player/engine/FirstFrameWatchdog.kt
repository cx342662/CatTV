package com.github.avbox.osc.player.engine

internal class FirstFrameWatchdog(
    private val timeoutMs: Long = 15_000,
    private val minimumProgressMs: Long = 3_000,
    private val stalledTimeoutMs: Long = 10_000,
) {
    private var firstFrame = false
    private var reported = false
    private var waitingSince = -1L
    private var startPosition = 0L
    private var stalledSince = -1L
    private var stalledPosition = 0L
    val awaitingFrame: Boolean get() = !firstFrame && !reported

    fun reset() {
        firstFrame = false
        reported = false
        resetWindow()
    }

    fun rendered() { firstFrame = true; resetWindow() }

    fun resetWindow() {
        waitingSince = -1L
        stalledSince = -1L
    }

    fun timedOut(
        nowMs: Long,
        positionMs: Long,
        playing: Boolean,
        hasVideo: Boolean,
        surfaceReady: Boolean,
        bufferingForPlayback: Boolean = false,
        bufferedDurationMs: Long = 0L,
        queuedVideoInputs: Int = 0,
    ): Boolean {
        if (!awaitingFrame) return false
        if ((!playing && !bufferingForPlayback) || !hasVideo || !surfaceReady) {
            resetWindow()
            return false
        }
        if (!playing) {
            waitingSince = -1L
        } else if (waitingSince < 0 || positionMs < startPosition || nowMs < waitingSince) {
            waitingSince = nowMs
            startPosition = positionMs
        }

        // A decoder can block READY itself. Start a separate clock only after it has
        // received video samples and there is enough media buffered to start playback.
        if (queuedVideoInputs <= 0 || bufferedDurationMs < minimumProgressMs) {
            stalledSince = -1L
        } else if (stalledSince < 0 || nowMs < stalledSince || positionMs != stalledPosition) {
            stalledSince = nowMs
            stalledPosition = positionMs
        }
        val advanced = waitingSince >= 0 && nowMs - waitingSince >= timeoutMs &&
            positionMs - startPosition >= minimumProgressMs
        val stalled = stalledSince >= 0 && nowMs - stalledSince >= stalledTimeoutMs
        reported = advanced || stalled
        return reported
    }
}

internal class FirstFrameTimeoutException : RuntimeException("Video decoder did not render its first frame")
