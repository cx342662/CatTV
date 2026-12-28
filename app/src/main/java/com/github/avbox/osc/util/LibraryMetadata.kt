package com.github.avbox.osc.util

import org.json.JSONObject

internal data class LibraryMetadata(
    val title: String = "",
    val original: String = "",
    val genre: String = "",
    val actors: String = "",
    val director: String = "",
    val season: Int? = null,
    val episode: Int? = null,
    val tmdbId: Int? = null,
    val mediaType: String = "",
    val quality: String = "",
) {
    val episodeLabel: String
        get() = buildString {
            season?.let { append("S").append(it.toString().padStart(2, '0')) }
            episode?.let { append("E").append(it.toString().padStart(2, '0')) }
        }

    companion object {
        fun fromEmby(data: JSONObject, type: String): LibraryMetadata {
            val genres = data.optJSONArray("Genres")
            val people = data.optJSONArray("People")
            fun names(role: String) = (0 until (people?.length() ?: 0)).mapNotNull { index ->
                people?.optJSONObject(index)?.takeIf { it.optString("Type") == role }
                    ?.optString("Name")?.takeIf { it.isNotBlank() }
            }.distinct().joinToString(", ")
            val episode = type == "Episode"
            return LibraryMetadata(
                title = if (episode) data.optString("SeriesName") else "",
                original = if (episode) "" else data.optString("OriginalTitle"),
                genre = (0 until (genres?.length() ?: 0)).mapNotNull { genres?.optString(it) }.joinToString(", "),
                actors = names("Actor"),
                director = names("Director"),
                season = when (type) {
                    "Episode" -> data.optInt("ParentIndexNumber", -1).takeIf { it >= 0 }
                    "Season" -> data.optInt("IndexNumber", -1).takeIf { it >= 0 }
                    else -> null
                },
                episode = data.optInt("IndexNumber", -1).takeIf { episode && it >= 0 },
                tmdbId = data.optJSONObject("ProviderIds")?.optInt("Tmdb")
                    ?.takeIf { it > 0 && (type == "Movie" || type == "Series") },
                mediaType = when (type) {
                    "Series", "Season", "Episode" -> "tv"
                    "Movie" -> "movie"
                    else -> ""
                },
            )
        }
    }
}
