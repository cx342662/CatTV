package com.github.avbox.osc.player.engine

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Tracks

/** Sampling uses decoder counters on the existing one-second playback tick. */
internal class UhdRecovery {
    private var since = -1L
    private var shown = 0
    private var lost = 0
    private var badWindows = 0

    fun reset() {
        since = -1L
        badWindows = 0
    }

    fun sample(nowMs: Long, rendered: Int, dropped: Int, eligible: Boolean): Boolean {
        if (!eligible || rendered < shown || dropped < lost || nowMs < since || nowMs - since > 6000) reset()
        if (!eligible) return false
        if (since < 0) {
            since = nowMs
            shown = rendered
            lost = dropped
            return false
        }
        if (nowMs - since < 3000) return false
        val misses = dropped - lost
        val total = misses + rendered - shown
        badWindows = if (total >= 48 && misses * 100L >= total * 15L) badWindows + 1 else 0
        since = nowMs
        lost = dropped
        shown = rendered
        return badWindows >= 2
    }

    companion object {
        // Audio can start even when every renderer rejected the only video stream.
        fun unsupportedVideo(tracks: Tracks, videoEnabled: Boolean): Format? {
            if (!videoEnabled || !tracks.isTypeSelected(C.TRACK_TYPE_AUDIO) ||
                tracks.isTypeSelected(C.TRACK_TYPE_VIDEO) || tracks.isTypeSupported(C.TRACK_TYPE_VIDEO, true)) return null
            var uhd: Format? = null
            for (group in tracks.groups) {
                if (group.type != C.TRACK_TYPE_VIDEO) continue
                for (index in 0 until group.length) {
                    val format = group.getTrackFormat(index)
                    if (format.drmInitData != null || group.getTrackSupport(index) == C.FORMAT_UNSUPPORTED_DRM) return null
                    if (isUhd(format.width, format.height) && format.roleFlags and C.ROLE_FLAG_TRICK_PLAY == 0) uhd = format
                }
            }
            return uhd
        }

        fun isUhd(width: Int, height: Int) = maxOf(width, height) >= 3200 && minOf(width, height) >= 1200
        fun lowerRendition(width: Int, height: Int) =
            maxOf(width, height) in 1..1920 && minOf(width, height) in 1..1080
    }
}
