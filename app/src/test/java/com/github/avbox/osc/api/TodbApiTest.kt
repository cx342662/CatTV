package com.github.avbox.osc.api

import com.github.avbox.osc.bean.TmdbDetail
import com.github.avbox.osc.bean.TmdbEpisodeRef
import com.github.avbox.osc.bean.TmdbSeason
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.player.SkipLookup
import com.github.avbox.osc.player.SkipSegment
import com.github.avbox.osc.player.SkipSegmentKind
import com.github.avbox.osc.player.SkipSegmentPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class TodbApiTest {
    private val third = SkipTarget("tv", TmdbEpisodeRef(1, 3), tmdb = 310818)
    private val intro = SkipSegment(SkipSegmentKind.INTRO, 0, 96_000)
    private val outro = SkipSegment(SkipSegmentKind.OUTRO, 2_553_000, 2_705_000)
    private val opening = """{"marker_type":"intro","time_start":0,"time_end":96}"""
    private val credits = """{"marker_type":"credits","time_start":2553,"time_end":2705}"""
    private val info = VodInfo(
        name = "云初令", year = 2026, playFlag = "4K", playIndex = 2,
        seriesMap = linkedMapOf("4K" to MutableList(19) { VodInfo.VodSeries("第${it + 1}集") }),
    )
    private val detail = TmdbDetail(
        overview = "", rating = 0.0, genres = emptyList(), cast = emptyList(),
        seasons = listOf(TmdbSeason(1, 24)), tmdbId = 310818, mediaType = "tv",
    )

    private fun edition(ep: Int = 3, season: Int = 1, runtime: Int = 2705, markers: String = "$opening,$credits") =
        """{"video_type":"tv","base_video_season":{"season_number":$season},
            "base_video_episode":{"episode_number":$ep},"version_runtime":$runtime,"marker":[$markers]}"""

    private suspend fun lookup(vararg items: String) =
        TodbApi.lookup(third, 2_705_000) { _, _ -> """{"items":[${items.joinToString()}]}""" }

    @Test fun episodeAndRuntimeWinOverOtherEditsAndThePromptIsActiveAt25Seconds() = runBlocking {
        val wrong = opening.replace("96", "117")
        val result = lookup(edition(runtime = 2707, markers = wrong), edition(ep = 18, markers = wrong), edition())
        assertEquals(SkipLookup.Found(listOf(intro, outro)), result)
        val segments = (result as SkipLookup.Found).segments
        assertEquals(intro, SkipSegmentPolicy.active(segments, 25_000))
        assertNull(SkipSegmentPolicy.active(segments, 96_000))
        assertEquals(outro, SkipSegmentPolicy.active(segments, 2_553_000))
    }

    @Test fun rejectedVersionsCannotMovePlayback() = runBlocking {
        assertEquals(SkipLookup.NoData, lookup(edition(ep = 2), edition(season = 2), edition(runtime = 2728)))
        assertEquals(SkipLookup.NoData, lookup(edition(markers = opening.replace("96", "null"))))
        assertEquals(SkipLookup.NoData, lookup(edition(markers = opening.replace("96", "2706"))))
        val conflicting = opening.replace("96", "117")
        assertEquals(SkipLookup.NoData, lookup(edition(markers = "$opening,$conflicting")))
        assertEquals(SkipLookup.Found(listOf(outro)), lookup(edition(), edition(markers = "$conflicting,$credits")))
        val scene = """{"marker_type":"post_credits","time_start":2690}"""
        assertEquals(SkipLookup.Found(listOf(intro)), lookup(edition(markers = "$opening,$credits,$scene")))
    }

    @Test fun requestUsesOnlyThePublicIdAndEpisodeAndIsReusedAcrossFullscreen() = runBlocking {
        var requests = 0
        val matcher = SkipMatcher(versionLookup = { target, duration ->
            requests++
            TodbApi.lookup(target, duration) { url, body ->
                val query = JSONObject(body)
                assertEquals("https://playback.theotherdb.org/api/metadata", url)
                assertEquals("tmdb_id_tv", query.getString("platform_type"))
                assertEquals("310818", query.getString("platform_value"))
                assertEquals(3, query.getInt("episode_number"))
                assertEquals(1, query.getInt("season_number"))
                assertTrue(query.getJSONArray("includes").toString().contains("marker"))
                assertFalse(body.contains("云初令"))
                """{"items":[${edition()}]}"""
            }
        }) { _, _, _ -> error("Both markers already available") }
        repeat(2) {
            val plan = matcher.prepare(info, detail, false)
            assertEquals(SkipLookup.Found(listOf(intro, outro)), plan.lookup(2_705_000) {})
        }
        assertEquals(1, requests)
    }

    @Test fun partialAnswerIsShownImmediatelyAndOutageFallsBack() = runBlocking {
        val preferred = SkipLookup.Found(listOf(intro))
        val fallback = SkipLookup.Found(listOf(intro.copy(endMs = 117_277), outro))
        val partial = mutableListOf<SkipLookup.Found>()
        val matcher = SkipMatcher(versionLookup = { _, _ -> preferred }) { _, _, _ ->
            assertEquals(listOf(preferred), partial)
            fallback
        }
        assertEquals(SkipLookup.Found(listOf(intro, outro)),
            matcher.prepare(info, detail, false).lookup(2_705_000) { partial.add(it) })
        val offline = SkipMatcher(versionLookup = { target, duration ->
            TodbApi.lookup(target, duration) { _, _ -> throw IOException("offline") }
        }) { _, _, _ -> fallback }
        assertEquals(fallback, offline.prepare(info, detail, false).lookup(2_705_000) {})
        assertEquals(SkipLookup.Failed, TodbApi.lookup(third, 2_705_000) { _, _ -> "not json" })
        assertEquals(SkipLookup.Unmatched, TodbApi.lookup(third.copy(tmdb = null), 2_705_000) { _, _ -> error("invalid id") })
    }

    @Test(expected = CancellationException::class)
    fun cancellationIsPropagated() {
        runBlocking { TodbApi.lookup(third, 2_705_000) { _, _ -> throw CancellationException() } }
    }
}
