package com.github.avbox.osc.player

internal data class MpvPlaybackProfile(
    val decoder: String,
    val budgetMb: Int,
    val cacheSeconds: Int,
    val readaheadSeconds: Int,
) {
    val options get() = mapOf(
        "hwdec" to decoder,
        "hwdec-codecs" to "h264,vc1,hevc,vp8,vp9,av1,mpeg2video,mpeg4",
        "video-sync" to "audio",
        "framedrop" to "vo",
        "cache" to "yes",
        "cache-secs" to cacheSeconds.toString(),
        "demuxer-readahead-secs" to readaheadSeconds.toString(),
        "demuxer-max-bytes" to "${budgetMb * 7 / 8}MiB",
        "demuxer-max-back-bytes" to "${budgetMb / 8}MiB",
    )

    companion object {
        const val DIRECT = "mediacodec,mediacodec-copy"
        const val COPY = "mediacodec-copy"

        fun choose(preference: String, directSupported: Boolean, memoryMb: Int, lowRam: Boolean,
                   requested: Int, freeMb: Long): MpvPlaybackProfile {
            val decoder = when (preference) {
                "no", COPY -> preference
                "mediacodec" -> DIRECT
                else -> if (directSupported) DIRECT else COPY
            }
            val ceiling = when {
                lowRam || memoryMb <= 128 || freeMb in 0..383 -> 32
                memoryMb <= 256 || freeMb in 384..767 -> 64
                freeMb in 768..1535 -> 128
                else -> 256
            }
            val budget = if (requested > 0) requested.coerceIn(32, ceiling) else minOf(128, ceiling)
            return when {
                budget <= 32 -> MpvPlaybackProfile(decoder, budget, 16, 6)
                budget <= 64 -> MpvPlaybackProfile(decoder, budget, 30, 10)
                else -> MpvPlaybackProfile(decoder, budget, 45, 15)
            }
        }
    }
}
