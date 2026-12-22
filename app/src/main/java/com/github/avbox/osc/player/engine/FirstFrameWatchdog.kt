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
    private var bufferedVideoSince = -1L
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
        bufferedVideoSince = -1L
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
        highSpecWithAudio: Boolean = false,
        videoRejected: Boolean = false,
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
            bufferedVideoSince = -1L
        }

        // A decoder can block READY itself. Start a separate clock only after it has
        // received video samples and there is enough media buffered to start playback.
        if (queuedVideoInputs <= 0 || bufferedDurationMs < minimumProgressMs) {
            stalledSince = -1L
        } else if (stalledSince < 0 || nowMs < stalledSince || positionMs != stalledPosition) {
            stalledSince = nowMs
            stalledPosition = positionMs
        }
        // A running audio clock alone cannot distinguish a slow network from a blocked decoder.
        // Only shorten the wait when the video was rejected or buffered samples reached it.
        if (!playing || !highSpecWithAudio || queuedVideoInputs <= 0 || bufferedDurationMs < minimumProgressMs) {
            bufferedVideoSince = -1L
        } else if (bufferedVideoSince < 0) bufferedVideoSince = nowMs
        val advanced = waitingSince >= 0 && positionMs - startPosition >= minimumProgressMs &&
            (nowMs - waitingSince >= timeoutMs ||
                (highSpecWithAudio && videoRejected && nowMs - waitingSince >= 3_000L) ||
                (bufferedVideoSince >= 0 && nowMs - bufferedVideoSince >= 5_000L))
        val stalled = stalledSince >= 0 && nowMs - stalledSince >= stalledTimeoutMs
        reported = advanced || stalled
        return reported
    }
}

internal class FirstFrameTimeoutException : RuntimeException("Video decoder did not render its first frame")
