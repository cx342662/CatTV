package com.github.avbox.osc.util

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object TmdbImages {

    private const val POSTER_SIZE_SMALL = "w342"
    private const val POSTER_SIZE_LARGE = "w780"
    private const val POSTER_SIZE_FULL = "original"
    private const val BACKDROP_SIZE_LARGE = "w1280"
    private const val PROFILE_SIZE = "w185"
    private const val STILL_SIZE = "w300"

    private val configEpochFlow = MutableStateFlow(0)

    val configEpoch: StateFlow<Int> = configEpochFlow.asStateFlow()

    fun notifyConfigChanged() {
        configEpochFlow.value = configEpochFlow.value + 1
    }

    internal fun selectKey(personal: String, base: String, bundled: String): String =
        personal.trim().ifEmpty {
            if (base.trim().trimEnd('/') in setOf("", KVKeys.TMDB_API_BASE_DEFAULT, "https://api.themoviedb.org")) bundled else ""
        }

    fun apiKey(personal: String = KV.get(KVKeys.TMDB_API_KEY, ""),
               base: String = KV.get(KVKeys.TMDB_API_BASE, "")): String =
        selectKey(personal, base, com.github.avbox.osc.BuildConfig.TMDB_DEFAULT_KEY)

    fun enabled(): Boolean = KV.get(KVKeys.TMDB_ENABLE, true)

    fun isActive(): Boolean = try {
        enabled() && apiKey().isNotBlank()
    } catch (e: Exception) {
        AppLog.e("TmdbImages", e)
        false
    }

    fun imageBaseUrl(configured: String): String =
        configured.trim().trimEnd('/').ifEmpty { KVKeys.TMDB_IMAGE_BASE_DEFAULT }

    internal fun discoveryBase(configured: String = readImageBase()): String {
        val base = imageBaseUrl(configured)
        return if (base == KVKeys.TMDB_IMAGE_BASE_DEFAULT) "https://image.tmdb.org/t/p" else base
    }

    fun imageUrl(configuredImageBase: String, posterPath: String, large: Boolean): String =
        imageBaseUrl(configuredImageBase) + "/" + (if (large) POSTER_SIZE_LARGE else POSTER_SIZE_SMALL) + posterPath

    fun fullPosterUrl(configuredImageBase: String, posterPath: String): String =
        imageBaseUrl(configuredImageBase) + "/" + POSTER_SIZE_FULL + posterPath

    fun backdropUrl(configuredImageBase: String, backdropPath: String): String =
        imageBaseUrl(configuredImageBase) + "/" + BACKDROP_SIZE_LARGE + backdropPath

    fun profileUrl(configuredImageBase: String, profilePath: String): String =
        imageBaseUrl(configuredImageBase) + "/" + PROFILE_SIZE + profilePath

    fun stillUrl(configuredImageBase: String, stillPath: String): String =
        imageBaseUrl(configuredImageBase) + "/" + STILL_SIZE + stillPath

    fun logoUrl(configuredImageBase: String, logoPath: String): String =
        imageBaseUrl(configuredImageBase) + "/" + POSTER_SIZE_FULL + logoPath

    fun imageUrl(posterPath: String, large: Boolean): String =
        imageUrl(readImageBase(), posterPath, large)

    fun fullPosterUrl(posterPath: String): String =
        fullPosterUrl(readImageBase(), posterPath)

    fun backdropUrl(backdropPath: String): String =
        backdropUrl(readImageBase(), backdropPath)

    fun profileUrl(profilePath: String): String =
        profileUrl(readImageBase(), profilePath)

    fun stillUrl(stillPath: String): String =
        stillUrl(readImageBase(), stillPath)

    fun companyBadgeUrl(path:String):String = imageBaseUrl(readImageBase()) + "/w185" + path

    fun logoCandidates(path: String): List<String> = logoCandidates(readImageBase(), path)

    internal fun logoCandidates(base: String, path: String): List<String> {
        if (path.isBlank()) return emptyList()
        val png = if (path.endsWith(".svg", ignoreCase = true)) path.dropLast(4) + ".png" else path
        return listOf(imageBaseUrl(base) + "/w500" + png, logoUrl(base, png)).distinct()
    }

    fun logoUrl(logoPath: String): String =
        logoUrl(readImageBase(), logoPath)

    private fun readImageBase(): String = try {
        KV.get(KVKeys.TMDB_IMAGE_BASE, "")
    } catch (e: Exception) {
        AppLog.e("TmdbImages", e)
        ""
    }
}
