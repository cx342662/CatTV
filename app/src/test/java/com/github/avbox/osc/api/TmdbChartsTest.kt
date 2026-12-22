package com.github.avbox.osc.api

import com.github.avbox.osc.bean.ChartFeed
import com.github.avbox.osc.bean.PlatformFilter
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class TmdbChartsTest {
    @Test fun topicQueriesUseSeparateRegionsGenresAndReleaseDates() {
        val date = LocalDate.parse("2026-12-21")
        val topics = ChartFeed.charts.filter { it.isTopic }
        val queries = topics.map { topicParams(it, date) }
        assertEquals(topics.size, queries.distinct().size)
        assertTrue(queries.all { it["sort_by"] == "popularity.desc" && it["include_adult"] == "false" && "with_networks" !in it })
        val anime = topicParams(ChartFeed.JP_ANIME, date)
        assertEquals("16", anime["with_genres"])
        assertEquals("JP", anime["with_origin_country"])
        assertEquals(date.toString(), anime["first_air_date.lte"])
        assertFalse("primary_release_date.lte" in anime)
        val movie = topicParams(ChartFeed.SCIFI, date)
        assertEquals("878", movie["with_genres"])
        assertEquals(date.toString(), movie["primary_release_date.lte"])
        assertFalse("first_air_date.lte" in movie)
        assertFalse("with_origin_country" in movie)
        assertFalse("with_genres" in topicParams(ChartFeed.CN_MOVIE, date))
        ChartFeed.platforms.forEach { feed ->
            assertEquals(feed.network.toString(), platformParams(feed, null)["with_networks"])
        }
    }

    private val first = """{"page":1,"total_pages":10,"results":[
        {"id":2,"media_type":"movie","title":"First","release_date":"2021-08-12","poster_path":"/first.jpg","vote_average":9.2},
        {"id":2,"media_type":"tv","name":"Second","first_air_date":"2023","vote_average":100,"poster_path":"https://example.test/m.jpg"},
        {"id":2,"media_type":"movie","title":"Duplicate"},
        {"id":3,"media_type":"person","name":"Skip"},
        {"id":4,"media_type":"movie","adult":true,"title":"Skip"},
        {"id":-1,"media_type":"movie","title":"Skip"},
        null, {"id":5,"media_type":"movie","original_title":"Original","poster_path":null}
    ]}"""

    @Test fun trendingKeepsOrderAndRejectsPeopleDuplicatesAndAdultContent() {
        val page = parseChart(first, ChartFeed.TODAY, 1)
        assertEquals(listOf("First", "Second", "Original"), page.items.map { it.name })
        assertEquals(listOf(2021, 2023, 0), page.items.map { it.year })
        assertEquals(listOf("/first.jpg", "", ""), page.items.map { it.poster })
        assertEquals(listOf(9.2, 0.0, 0.0), page.items.map { it.rating })
        assertTrue(page.more)
    }

    @Test fun singleMediaListsDoNotRequireMediaTypeAndDoNotMixShowsWithFilms() {
        val json = """{"page":2,"total_pages":2,"results":[{"id":1,"name":"TV","title":"Movie"}]}"""
        assertEquals("TV", parseChart(json, ChartFeed.TOP_SERIES, 2).items.single().name)
        assertEquals("Movie", parseChart(json, ChartFeed.MOVIES, 2).items.single().name)
        assertFalse(parseChart(json, ChartFeed.TOP_MOVIES, 2).more)
        assertEquals("Second", parseChart(first, ChartFeed.SERIES, 1).items.single().name)
        assertTrue(runCatching { parseChart(json, ChartFeed.SERIES, 1) }.isFailure)
        assertTrue(runCatching { parseChart("{}", ChartFeed.SERIES, 1) }.isFailure)
    }

    @Test fun backdropPathsAreOptionalAndExternalUrlsNeverBecomeTmdbPaths() {
        val json = """{"results":[
          {"id":10,"name":"A","backdrop_path":"/still.jpg"},
          {"id":11,"name":"B","backdrop_path":"https://example.com/pic.jpg"},
          {"id":12,"name":"C","backdrop_path":"/../secret.png"}]}"""
        val rows = parseChart(json, ChartFeed.HBO, 1).items
        assertEquals(listOf("/still.jpg", "", ""), rows.map { it.still })
    }

    @Test fun chartArtworkUsesTheOfficialImageBaseUnlessUsersSetTheirOwn() {
        val images = com.github.avbox.osc.util.TmdbImages
        val official = "https://image.tmdb.org/t/p"
        assertEquals(official, images.discoveryBase(""))
        assertEquals(official, images.discoveryBase(com.github.avbox.osc.util.KVKeys.TMDB_IMAGE_BASE_DEFAULT))
        assertEquals("https://example.test/pics", images.discoveryBase(" https://example.test/pics/ "))
        assertEquals("$official/w780/wide.jpg", images.imageUrl(images.discoveryBase(""), "/wide.jpg", true))
        assertEquals("$official/w300/small.jpg", images.stillUrl(images.discoveryBase(""), "/small.jpg"))
    }

    @Test fun callbacksUseTheExpectedPaths() {
        assertEquals(setOf("trending/all/day", "trending/all/week", "movie/popular", "tv/popular",
            "movie/top_rated", "tv/top_rated", "discover/tv", "discover/movie"), ChartFeed.entries.map { it.path }.toSet())
    }

    @Test fun twoEntryPointsReuseTheSameFeedButSettingsChangesAndManualRefreshInvalidateIt() = runBlocking {
        var requests = 0
        var now = 0L
        val charts = TmdbCharts({ _, _, _ -> requests++; first }, { now })
        repeat(2) { assertNotNull(charts.load(ChartFeed.TODAY, 1, 3, false)) }
        assertEquals(1, requests)
        charts.load(ChartFeed.WEEK, 1, 3, false)
        charts.load(ChartFeed.TODAY, 1, 3, true)
        charts.load(ChartFeed.TODAY, 1, 4, false)
        now = 1_300_000
        charts.load(ChartFeed.TODAY, 1, 4, false)
        assertEquals(5, requests)
    }

    @Test fun invalidAndFailedRefreshCannotOverwriteGoodDataOrBleedAcrossFeeds() = runBlocking {
        var step = 0
        val charts = TmdbCharts({ _, _, _ ->
            when (step++) {
                0 -> first
                1 -> "<html>"
                else -> throw IOException()
            }
        })
        assertFalse(requireNotNull(charts.load(ChartFeed.MOVIES, 1, 1, false)).stale)
        assertTrue(requireNotNull(charts.load(ChartFeed.MOVIES, 1, 1, true)).stale)
        assertNull(charts.load(ChartFeed.MOVIES, 2, 1, false))
        assertNull(charts.load(ChartFeed.WEEK, 1, 1, false))
        assertNull(charts.load(ChartFeed.MOVIES, 1, 2, false))
        assertTrue(requireNotNull(charts.load(ChartFeed.MOVIES, 1, 1, true)).stale)
    }

    @Test(expected = CancellationException::class)
    fun cancellationPropagatesToTheCaller() {
        runBlocking { TmdbCharts({ _, _, _ -> throw CancellationException() }).load(ChartFeed.TODAY, 1, 0, false) }
    }

    @Test fun firstAiredRangesAreInclusiveAndRespectLeapYearAndToday() {
        val today = LocalDate.of(2024, 3, 1)
        val thirty = PlatformFilter(true, -30, today)
        val query = platformParams(ChartFeed.HULU, thirty)
        assertEquals("453", query["with_networks"])
        assertEquals("first_air_date.desc", query["sort_by"])
        assertEquals("2024-02-01", query["first_air_date.gte"])
        assertEquals("2024-03-01", query["first_air_date.lte"])
        assertEquals("2023-12-03", thirty.copy(period = -90).first)
        assertEquals("2023-01-01", thirty.copy(period = 2023).first)
        assertEquals("2023-12-31", thirty.copy(period = 2023).last)
        assertEquals("2024-03-01", thirty.copy(period = 2024).last)
        assertFalse(platformParams(ChartFeed.PRIME, thirty.copy(period = 0)).containsKey("first_air_date.gte"))
        assertEquals("popularity.desc", platformParams(ChartFeed.PRIME, thirty.copy(latest = false))["sort_by"])
        assertTrue(runCatching { thirty.copy(period = 2025) }.isFailure)
        val shows = listOf("2024-02-01", "2024-03-02", "2024-02-29", "2024-01-31", "2024-03-01", "").mapIndexed { i, date ->
            com.github.avbox.osc.bean.ChartTitle(i, "tv", "sample", 2024, "", 0.0, aired = date)
        }
        assertEquals(listOf(4, 2, 0), thirty.filterPicks(shows).map { it.id })
        assertEquals(listOf(0, 2, 4), thirty.copy(latest = false).filterPicks(shows).map { it.id })
    }

    @Test fun dateAndSortCachesNeverBleedIntoPopularOrAnotherPage() = runBlocking {
        val seen = mutableListOf<Pair<Int,PlatformFilter?>>()
        val charts = TmdbCharts(fetch = { _, page, filter ->
            seen.add(page to filter)
            """{"page":$page,"total_pages":4,"results":[{"id":$page,"name":"row","first_air_date":"2023-08-05"}]}"""
        })
        val time = PlatformFilter(true, 2023, LocalDate.parse("2026-12-21"))
        val hot = time.copy(latest = false)
        listOf(null, time, time, hot, hot, null).forEach { filter ->
            val answer = requireNotNull(charts.load(ChartFeed.PRIME, 1, 3, false, filter))
            assertEquals("2023-08-05", answer.page.items.single().aired)
        }
        charts.load(ChartFeed.PRIME, 2, 3, false, time)
        assertEquals(listOf(1 to null, 1 to time, 1 to hot, 2 to time), seen)
    }
}
