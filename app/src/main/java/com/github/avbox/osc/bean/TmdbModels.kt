package com.github.avbox.osc.bean

const val TMDB_SOURCE_KEY = "tmdb"

data class TmdbSearchHit(
    val id: Int,
    val mediaType: String,
    val title: String,
    val originalTitle: String,
    val year: Int,
    val posterPath: String,
    val originalLanguage: String? = null,
    val selectedSeason: Int? = null,
    val animation: Boolean = false,
)

data class TmdbCastMember(
    val id: Int,
    val name: String,
    val character: String,
    val profilePath: String,
)

data class TmdbDetail(
    val ageHint: Int? = null,
    val certifications: Map<String, String>? = emptyMap(),
    val overview: String,
    val rating: Double,
    val genres: List<String>,
    val cast: List<TmdbCastMember>,
    val seasons: List<TmdbSeason>,
    val releaseDate: String? = null,
    val tmdbId: Int = 0,
    val mediaType: String? = null,
    val suggestions:List<TmdbSearchHit>? = null,
    val badgeCompanies: Map<String,String>? = null,
    val badgeCompanyLogos: Map<String,String>? = null,
    val badgeNetworks: Map<String,String>? = null,
    val originalLanguage: String? = null,
    val imdbId: String? = null,
    val runtimeMinutes: Int? = null,
)

data class TmdbSeason(
    val seasonNumber: Int,
    val episodeCount: Int,
)

data class TmdbEpisode(
    val name: String,
    val stillPath: String,
    val seasonNumber: Int = 0,
    val episodeNumber: Int = 0,
    val overview: String? = null,
    val airDate: String? = null,
    val backdrop: Boolean = false,
)

data class TmdbEpisodeRef(
    val seasonNumber: Int,
    val episodeNumber: Int,
)

data class PersonWork(
    val id: Int, val type: String, val title: String, val date: String,
    val poster: String, val score: Double, val role: String, val department: String,
)

data class TmdbPerson(
    val name: String,
    val biography: String,
    val birthday: String,
    val placeOfBirth: String,
    val profilePath: String,
    val works: List<PersonWork> = emptyList(),
)
