package com.github.avbox.osc.api

import com.github.avbox.osc.bean.AbsJson
import com.github.avbox.osc.bean.SkipMetadata
import com.github.avbox.osc.bean.TmdbEpisodeRef
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.player.SkipLookup
import com.github.avbox.osc.player.SkipSegment
import com.github.avbox.osc.player.SkipSegmentKind
import com.github.avbox.osc.util.SmartSkipSettings
import com.google.gson.Gson
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SkipMatcherTest {
    private val intro = SkipSegment(SkipSegmentKind.INTRO, 0, 95_000)
    private val outro = SkipSegment(SkipSegmentKind.OUTRO, 2_600_000, 2_700_000)
    private val first = SkipLookup.Found(listOf(intro))
    private val last = SkipLookup.Found(listOf(outro))
    private val show = VodInfo(
        name = "庆余年", year = 2019, playFlag = "line",
        seriesMap = linkedMapOf("line" to MutableList(46) { VodInfo.VodSeries("第" + (it + 1) + "集") }),
    )
    private val tagged = show.copy(skipMetadata = SkipMetadata(imdb = "tt11273352", season = 1))
    private suspend fun SkipMatcher.resolve(
        info: VodInfo,
        detail: com.github.avbox.osc.bean.TmdbDetail?,
        duration: Long,
        search: Boolean,
        onPartial: (SkipLookup.Found) -> Unit = {},
    ) = prepare(info, detail, search).lookup(duration, onPartial)

    private fun source(fields: String): VodInfo {
        val json = """{"list":[{"vod_id":"1396","vod_douban_id":"123",$fields}]}"""
        val video = requireNotNull(Gson().fromJson(json, AbsJson::class.java).list).single().toXmlVideo()
        return VodInfo.fromVideo(video)
    }

    @Test fun explicitSiteIdsAndSeasonSurviveParsingWithoutUsingLocalIds() {
        val ids = source(""""vod_tmdb_id":"1396","imdbId":"TT0903747","tvdb_id":81189,"season_number":"2","media_type":"tv"""")
        assertEquals(SkipMetadata(1396, "tt0903747", 81189, 2, "tv"), ids.skipMetadata)
        val malformed = source(""""tmdb_id":[],"imdb_id":"tt1234567&season=0","tvdb_id":-3,"season":{}""")
        assertEquals(SkipMetadata(), malformed.skipMetadata)
        assertNull(source(""""vod_name":"Example"""").skipMetadata)
    }

    @Test fun siteDoesNotNeedTmdbAndSkipsTitleSearch() = runBlocking {
        val source = source(""""tvdb_id":"372881","season":"1"""")
        val matcher = SkipMatcher(TvMazeSeries { error("Site identity already provided") }) { target, length, alt ->
            assertFalse(alt)
            assertEquals(TmdbEpisodeRef(1, 2), target.episode)
            IntroDbApi.lookup(target, length) { url ->
                assertTrue(url.contains("tvdb_id=372881&duration_ms=2700000&season=1&episode=2"))
                """{"tvdb_id":372881,"type":"tv","season":1,"episode":2,"intro":[{"start_ms":null,"end_ms":95000}]}"""
            }
        }
        val info = show.copy(playIndex = 1, skipMetadata = source.skipMetadata)
        assertEquals(first, matcher.resolve(info, null, 2_700_000, true))
    }

    @Test fun tmdbExternalIdsUseTheExistingDetailResponse() {
        assertEquals("tt0903747", TmdbApi.parseDetail("""{"external_ids":{"imdb_id":"tt0903747"}}""")?.imdbId)
        assertEquals("tt0111161", TmdbApi.parseDetail("""{"imdb_id":"tt0111161"}""")?.imdbId)
        assertNull(TmdbApi.parseDetail("""{"external_ids":{"imdb_id":"broken"}}""")?.imdbId)
    }

    @Test fun titleLookupDefaultsOnWithoutEnablingAutomaticSkips() {
        val defaults = SmartSkipSettings.Config()
        assertTrue(defaults.tvmaze)
        assertFalse(defaults.autoIntro)
        assertFalse(defaults.autoOutro)
    }

    @Test fun disabledLookupOrUnsafeNameDoesNotSendAnything() = runBlocking {
        val matcher = SkipMatcher(TvMazeSeries { error("Unexpected title request") }) { _, _, _ -> error("Unexpected lookup") }
        assertEquals(SkipLookup.TitleSearchAvailable, matcher.resolve(show, null, 2_700_000, false))
        for (title in listOf("https://example.invalid/play?id=3", "content://videos/4", "file.mp4", "D:\\Temp\\1.mkv")) {
            assertEquals(SkipLookup.MissingMetadata, matcher.resolve(show.copy(name = title), null, 2_700_000, true))
        }
        assertEquals(SkipLookup.TitleSearchAvailable, matcher.resolve(tagged.copy(skipMetadata = SkipMetadata(tvdb = 372881)), null, 2_700_000, false))
    }

    @Test fun aliasMustBeExactAndSeasonMetadataIsReusedForOtherEpisodes() = runBlocking {
        val calls = java.util.Collections.synchronizedList(mutableListOf<String>())
        val maze = TvMazeSeries { url ->
            val address = url.toHttpUrl()
            calls.add(address.encodedPath)
            when (address.encodedPath) {
                "/search/shows" -> {
                    assertEquals(setOf("q"), address.queryParameterNames)
                    assertEquals("庆余年", address.queryParameter("q"))
                    """[{"show":{"id":45302,"name":"Joy of Life","premiered":"2019-11-26","externals":{"thetvdb":372881}}}]"""
                }
                "/shows/45302/akas" -> """[{"name":"庆余年"}]"""
                "/shows/45302/seasons" -> """[{"number":1,"episodeOrder":46},{"number":2,"episodeOrder":36}]"""
                else -> error("Unrecognized request")
            }
        }
        val episodes = mutableListOf<Int>()
        val matcher = SkipMatcher(maze) { target, _, _ ->
            assertEquals(372881, target.tvdb)
            episodes.add(requireNotNull(target.episode).episodeNumber)
            first
        }
        assertEquals(first, matcher.resolve(show, null, 2_700_000, true))
        assertEquals(first, matcher.resolve(show, null, 2_700_000, true))
        assertEquals(first, matcher.resolve(show.copy(playIndex = 1), null, 2_700_000, true))
        assertEquals(3, calls.size)
        assertEquals(listOf(1, 2), episodes)
    }

    @Test fun rejectUnconfirmedNamesWrongYearsAndAmbiguousHits() = runBlocking {
        val row = """{"show":{"id":11,"name":"Other","premiered":"2019-03-01","externals":{"thetvdb":123}}}"""
        var results = "[$row]"
        val maze = TvMazeSeries { if ("/search/" in it) results else "[]" }
        val matcher = SkipMatcher(maze) { _, _, _ -> error("Invalid identity") }
        assertEquals(SkipLookup.MissingMetadata, matcher.resolve(show, null, 2_700_000, true))
        results = "[$row,$row]".replace("Other", "庆余年")
        assertEquals(SkipLookup.MissingMetadata, matcher.resolve(show, null, 2_700_000, true))
        results = "[$row]".replace("Other", "庆余年")
        assertEquals(SkipLookup.MissingMetadata, matcher.resolve(show.copy(year = 2022), null, 2_700_000, true))
    }

    @Test fun firstUsableSegmentsAreVisibleWhileSecondDatabaseIsPending() = runBlocking {
        val pending = CompletableDeferred<SkipLookup>()
        val matcher = SkipMatcher { _, _, other -> if (other) first else pending.await() }
        val result = withTimeout(3000) {
            matcher.resolve(tagged, null, 2_700_000, false) {
                assertEquals(first, it)
                pending.complete(last)
            }
        }
        assertEquals(SkipLookup.Found(listOf(intro, outro)), result)
    }

    @Test fun outageOrConflictingResultCannotRemoveGoodMarkers() = runBlocking {
        for (other in listOf(SkipLookup.Failed, SkipLookup.NoData, SkipLookup.Found(listOf(outro.copy(startMs = 1000))))) {
            val gate = CompletableDeferred<SkipLookup>()
            val matcher = SkipMatcher { _, _, alt -> if (alt) gate.await() else first }
            val result = withTimeout(3000) { matcher.resolve(tagged, null, 2_700_000, false) { gate.complete(other) } }
            assertEquals(first, result)
        }
    }

    @Test fun secondDatabaseRequiresCorrectEpisodeAndProtectsPostCreditScenes() = runBlocking {
        val target = SkipTarget("tv", TmdbEpisodeRef(1, 2), imdb = "tt11273352")
        val body = """{"imdb_id":"tt11273352","media_type":"tv","season":1,"episode":2,"intro":{"start_ms":0,"end_ms":95000}}"""
        assertEquals(first, IntroDbApi.lookup(target, 2_700_000, true) { url ->
            assertEquals("https://api.introdb.app/segments?imdb_id=tt11273352&season=1&episode=2", url)
            body
        })
        assertEquals(SkipLookup.Failed, IntroDbApi.lookup(target.copy(episode = TmdbEpisodeRef(1, 3)), 2_700_000, true) { body })
        val movie = SkipTarget("movie", null, imdb = "tt0111161")
        assertEquals(SkipLookup.NoData, IntroDbApi.lookup(movie, 2_700_000, true) { url ->
            assertTrue("is_movie=true" in url && "season=" !in url)
            """{"imdb_id":"tt0111161","media_type":"movie","outro":{"start_ms":2600000,"end_ms":2700000},"post_credits":{"start_ms":2650000}}"""
        })
    }
}
