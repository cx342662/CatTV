package com.github.avbox.osc.player

/**
 * Android's ordinary playback Surface is SDR. Let libplacebo reshape Dolby Vision
 * from FFmpeg's frame metadata before mapping to the display. Keep input primaries,
 * transfer and matrix untouched, in particular for non-backward-compatible P5.
 */
internal class MpvVideoOutput(private val recovery: Boolean, private val decoder: String) {
    companion object {
        const val PROFILE = "current-tracks/video/dolby-vision-profile"
        const val MATRIX = "video-params/colormatrix"
        private const val DOVI = "dolbyvision"
        private const val NEXT = "gpu-next"
        private val displayOptions = mapOf(
            "target-prim" to "bt.709",
            "target-trc" to "srgb",
            "target-colorspace-hint" to "no",
            "tone-mapping" to "auto",
            "gamut-mapping-mode" to "perceptual",
            // Last because a live VO change restarts video output. Keep a fallback
            // for ordinary video on older drivers that cannot initialize gpu-next.
            "vo" to "$NEXT,gpu",
        )

        fun initialOptions(recovery: Boolean): Map<String, String> =
            if (recovery) displayOptions else mapOf("vo" to "gpu")
    }

    var hasDolbyVision = false
        private set
    private var profile: Int? = null
    private var software = decoder == "no"
    private var copyRequested = false

    fun needsCopy(actual: String?, transfer: String?): Boolean {
        if (software || copyRequested || actual != "mediacodec") return false
        if (!hasDolbyVision && transfer != "pq" && transfer != "hlg") return false
        copyRequested = true
        return true
    }

    fun onTrackChange() {
        profile = null
        hasDolbyVision = false
    }

    // Called on FILE_LOADED and again when the first decoded frame supplies its
    // matrix. Change each option at most once even if it triggers VIDEO_RECONFIG.
    fun fileOptions(trackProfile: Int?, matrix: String?): Map<String, String> {
        if (trackProfile != null && trackProfile in 1..10) profile = trackProfile
        if (profile == null && matrix != DOVI) return emptyMap()
        val first = !hasDolbyVision
        hasDolbyVision = true
        return buildMap {
            // MediaCodec can discard the RPU. P7/P8 also have a compatible base
            // layer, so keep the user's hardware preference for those tracks.
            if (!software && (profile == null || profile == 5)) {
                software = true
                put("hwdec", "no")
            }
            if (first && !recovery) putAll(displayOptions)
        }
    }

    fun incompatibleColor(renderer: String?, matrix: String?): Boolean {
        if (!hasDolbyVision || renderer.isNullOrBlank() || matrix.isNullOrBlank()) return false
        return when (profile) {
            5 -> renderer != NEXT || matrix != DOVI
            null -> matrix == DOVI && renderer == "gpu"
            else -> false
        }
    }
}
