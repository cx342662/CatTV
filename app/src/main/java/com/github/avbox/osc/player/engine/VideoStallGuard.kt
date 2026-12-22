package com.github.avbox.osc.player.engine

internal class VideoStallException : RuntimeException("Video output stalled while input advanced")

// A clock alone cannot distinguish a decoder stall from a sparse video track.
internal class VideoStallGuard {
    private var start = -1L
    private var position = 0L
    private var frames = 0
    private var input = 0
    private var previous = 0L
    private var reported = false
    private var bufferedSince = -1L

    fun reset() { start = -1; reported = false; bufferedSince = -1L }

    fun sample(now: Long, pos: Long, rendered: Int, queued: Int, bufferedUhd: Boolean = false): Boolean {
        if (reported) return false
        if (start < 0 || rendered != frames || queued < input || pos <= previous ||
            pos - previous > 5000 || now < start) {
            bufferedSince = -1L
            start = now
            position = pos
            frames = rendered
            input = queued
        }
        previous = pos
        // Some hardware decoders stop accepting new buffers while audio continues normally.
        if (!bufferedUhd) bufferedSince = -1L else if (bufferedSince < 0) bufferedSince = now
        val wedged = bufferedSince >= 0 && now - bufferedSince >= 8000 && queued > 0
        reported = pos - position >= 6000 && (wedged || (now - start >= 15000 && queued - input >= 24))
        return reported
    }
}

internal class BufferedVideoStall {
    private var since = -1L
    private var lastSample = -1L
    private var lastPosition = -1L
    private var lastRendered = -1
    private var reported = false

    fun reset() {
        since = -1L
        reported = false
    }

    fun sample(now: Long, position: Long, rendered: Int, inputs: Int, bufferedMs: Long, eligible: Boolean): Boolean {
        if (!eligible || rendered <= 0 || inputs <= 0 || bufferedMs < 3000) {
            reset()
            return false
        }
        if (reported) return false
        if (since < 0 || now - lastSample !in 0L..3000L || position != lastPosition || rendered != lastRendered) {
            since = now
        }
        lastSample = now
        lastPosition = position
        lastRendered = rendered
        reported = now - since >= 12_000L
        return reported
    }
}
