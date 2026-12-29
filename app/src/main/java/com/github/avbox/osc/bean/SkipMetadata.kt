package com.github.avbox.osc.bean

import java.io.Serializable

data class SkipMetadata(
    val tmdb: Int? = null,
    val imdb: String? = null,
    val tvdb: Int? = null,
    val season: Int? = null,
    val mediaType: String? = null,
    val tmdbTitle: String? = null,
    val tmdbYear: Int? = null,
) : Serializable {
    companion object {
        private val imdbFormat = Regex("tt[0-9]{7,8}")

        fun imdbId(value: String?): String? = value?.trim()?.lowercase()?.takeIf { imdbFormat.matches(it) }
    }
}
