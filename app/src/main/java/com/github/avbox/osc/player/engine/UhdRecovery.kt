package com.github.avbox.osc.player.engine

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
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
        private val compatibleDolbyHevc = Regex("""dv(?:he|h1)\.0[78]\.\d{2}""", RegexOption.IGNORE_CASE)

        fun canRefreshDecoder(format: Format): Boolean =
            isRecoveryCandidate(format) && isUhd(format.width, format.height) &&
                (format.sampleMimeType == MimeTypes.VIDEO_H265 ||
                    format.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION &&
                    format.codecs.orEmpty().split(',').any { compatibleDolbyHevc.matches(it.trim()) })

        // Audio can start even when every renderer rejected the only video stream.
        fun unsupportedVideo(tracks: Tracks, videoEnabled: Boolean): Format? {
            if (!videoEnabled || !tracks.isTypeSelected(C.TRACK_TYPE_AUDIO) ||
                tracks.isTypeSelected(C.TRACK_TYPE_VIDEO) || tracks.isTypeSupported(C.TRACK_TYPE_VIDEO)) return null
            val exceedsCapabilities = tracks.isTypeSupported(C.TRACK_TYPE_VIDEO, true)
            var uhd: Format? = null
            for (group in tracks.groups) {
                if (group.type != C.TRACK_TYPE_VIDEO) continue
                for (index in 0 until group.length) {
                    val format = group.getTrackFormat(index)
                    if (format.drmInitData != null || group.getTrackSupport(index) == C.FORMAT_UNSUPPORTED_DRM) return null
                    // Keep normal selection for streams Exo can still attempt. On a
                    // Matroska remux with only audio selected, wait for the audio
                    // clock to advance before recovering the over-limit video.
                    if (exceedsCapabilities && (group.getTrackSupport(index) != C.FORMAT_EXCEEDS_CAPABILITIES ||
                            format.containerMimeType != MimeTypes.VIDEO_MATROSKA || !canRefreshDecoder(format))) continue
                    if (isRecoveryCandidate(format)) uhd = format
                }
            }
            return uhd
        }

        // A rejected Dolby Vision track may never publish a decoded video size.
        fun isRecoveryCandidate(format: Format): Boolean =
            format.drmInitData == null && format.cryptoType == C.CRYPTO_TYPE_NONE &&
                format.roleFlags and C.ROLE_FLAG_TRICK_PLAY == 0 &&
                (isUhd(format.width, format.height) || format.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION)

        fun isUhd(width: Int, height: Int) = maxOf(width, height) >= 3200 && minOf(width, height) >= 1200
        fun lowerRendition(width: Int, height: Int) =
            maxOf(width, height) in 1..1920 && minOf(width, height) in 1..1080
    }
}
