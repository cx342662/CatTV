package com.github.avbox.osc.bean

import java.time.LocalDate

internal enum class ChartFeed(
    val path: String, val type: String? = null, val network: Int = 0,
    val origin: String = "", val genre: Int = 0,
) {
    TODAY("trending/all/day"),
    WEEK("trending/all/week"),
    MOVIES("movie/popular", "movie"),
    SERIES("tv/popular", "tv"),
    TOP_MOVIES("movie/top_rated", "movie"),
    TOP_SERIES("tv/top_rated", "tv"),
    VARIETY("discover/tv", "tv"),
    NETFLIX("discover/tv", "tv", 213),
    DISNEY("discover/tv", "tv", 2739),
    APPLE("discover/tv", "tv", 2552),
    HBO("discover/tv", "tv", 49),
    PRIME("discover/tv", "tv", 1024),
    PARAMOUNT("discover/tv", "tv", 4330),
    TENCENT("discover/tv", "tv", 2007),
    IQIYI("discover/tv", "tv", 1330),
    YOUKU("discover/tv", "tv", 1419),
    MANGO("discover/tv", "tv", 1631),
    BILIBILI("discover/tv", "tv", 1605),
    HULU("discover/tv", "tv", 453),
    HUNAN("discover/tv", "tv", 952),
    DRAGON("discover/tv", "tv", 1056),
    TVB("discover/tv", "tv", 48),
    TVN("discover/tv", "tv", 866),
    JTBC("discover/tv", "tv", 885),
    SBS("discover/tv", "tv", 156),
    TVTOKYO("discover/tv", "tv", 98),
    FUJI("discover/tv", "tv", 1),
    TBS("discover/tv", "tv", 160),
    NHK("discover/tv", "tv", 469),
    BBC("discover/tv", "tv", 4),
    AMC("discover/tv", "tv", 174),
    FX("discover/tv", "tv", 88),
    MAX("discover/tv", "tv", 6783),
    PEACOCK("discover/tv", "tv", 3353),
    CN_DRAMA("discover/tv", "tv", origin = "CN", genre = 18),
    HK_DRAMA("discover/tv", "tv", origin = "HK", genre = 18),
    KR_DRAMA("discover/tv", "tv", origin = "KR", genre = 18),
    JP_DRAMA("discover/tv", "tv", origin = "JP", genre = 18),
    US_DRAMA("discover/tv", "tv", origin = "US", genre = 18),
    CN_ANIME("discover/tv", "tv", origin = "CN", genre = 16),
    JP_ANIME("discover/tv", "tv", origin = "JP", genre = 16),
    DOCS("discover/tv", "tv", genre = 99),
    CN_MOVIE("discover/movie", "movie", origin = "CN"),
    ACTION("discover/movie", "movie", genre = 28),
    SCIFI("discover/movie", "movie", genre = 878),
    ANIMATED("discover/movie", "movie", genre = 16),
    MYSTERY("discover/movie", "movie", genre = 9648);

    val isTopic get() = origin.isNotEmpty() || genre > 0

    companion object {
        val platforms = listOf(NETFLIX, TENCENT, DISNEY, IQIYI, APPLE, YOUKU,
            HBO, MANGO, PRIME, BILIBILI, PARAMOUNT, HULU,
            HUNAN, DRAGON, TVB, TVN, JTBC, SBS, TVTOKYO, FUJI,
            TBS, NHK, BBC, AMC, FX, MAX, PEACOCK)
        val charts = listOf(MOVIES, TODAY, SERIES, VARIETY, WEEK, TOP_MOVIES, TOP_SERIES) +
            entries.filter { it.isTopic }
        val allCharts = charts + platforms
    }
}

internal data class ChartTitle(
    val id: Int,
    val type: String,
    val name: String,
    val year: Int,
    val poster: String,
    val rating: Double,
    val still: String = "",
    val aired: String = "",
)

internal data class ChartPage(val items: List<ChartTitle>, val more: Boolean)

internal data class PlatformFilter(val latest: Boolean, val period: Int, val today: LocalDate) {
    init {
        require(period in listOf(0, -30, -90) || period in 1940..today.year)
    }

    val first: String? = when {
        period < 0 -> today.plusDays(period + 1L).toString()
        period > 0 -> LocalDate.of(period, 1, 1).toString()
        else -> null
    }
    val last: String = if (period in 1 until today.year) LocalDate.of(period, 12, 31).toString() else today.toString()

    fun filterPicks(items: List<ChartTitle>): List<ChartTitle> {
        val rows = items.filter {
            if (it.aired.isEmpty()) period == 0 else (first == null || it.aired >= first) && it.aired <= last
        }
        return if (latest) rows.sortedByDescending { it.aired } else rows
    }
}
