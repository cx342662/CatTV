package com.github.avbox.osc.api

import com.github.avbox.osc.bean.AbsJson
import com.github.avbox.osc.bean.SkipMetadata
import com.github.avbox.osc.bean.TmdbSearchHit
import com.github.avbox.osc.bean.TmdbSeason
import com.github.avbox.osc.bean.VodInfo
import com.google.gson.Gson
import org.junit.Assert.*
import org.junit.Test

class TmdbWorkTest {
    private val film = TmdbSearchHit(9, "movie", "同名", "", 2025, "/film.jpg")
    private val show = film.copy(id = 2, mediaType = "tv", posterPath = "/show.jpg")
    private val hits = listOf(show, film.copy(id = 1, year = 1998), film)

    @Test fun categoryAndYearDisambiguate() {
        val movie = TmdbPoster.Work("同名", null, 2025, "动作电影", null, null)
        assertEquals(film, movie.pick(hits, "同名"))
        assertNull(movie.pick(hits.dropLast(1), "同名"))
        val tv = TmdbPoster.Work("同名", null, 2025, "电视剧", null, null)
        assertEquals(show, tv.pick(hits, "同名"))
        assertNull(tv.pick(listOf(film), "同名"))
    }

    @Test fun explicitTypeOverridesCategoryAndLocalYear() {
        val ids = SkipMetadata(mediaType = "movie", tmdbYear = 2025)
        val work = TmdbPoster.Work("同名", null, 1998, "国产剧", ids, null)
        assertEquals(film, work.pick(hits, "同名"))
        assertNull(work.pick(hits, "另一部"))
    }

    @Test fun directIdRequiresTypeAndRespectsManualBinding() {
        val ids = SkipMetadata(tmdb = 9)
        assertNull(TmdbPoster.Work("同名", null, 2025, "剧情", ids, null).fixed)
        assertEquals(9, TmdbPoster.Work("同名", null, 2025, "电影", ids, null).fixed?.id)
        assertEquals(show, TmdbPoster.Work("同名", null, 2025, "电影", ids, show).fixed)
    }

    @Test fun sourceHintsPreserveDisplayTitle() {
        val raw = """{"list":[{"vod_id":"abc","vod_name":"站点名","vod_year":"2024-01-02","tmdb_name":"同名","tmdb_type":"电影","tmdb_year":2025,"tmdb_id":"9"}]}"""
        val video = requireNotNull(Gson().fromJson(raw, AbsJson::class.java).list).single().toXmlVideo()
        val info = VodInfo.fromVideo(video)
        assertEquals(2024, info.year)
        assertEquals("站点名", info.name)
        val match = TmdbPoster.Work(info.name, null, info.year, info.type, info.skipMetadata, null).fixed
        assertEquals("同名", match?.title)
        assertEquals("movie", match?.mediaType)
        assertEquals(2025, match?.year)
    }

    @Test fun fullPremiereDateCorrectsConflictingYear() {
        val raw = """{"list":[{"vod_name":"蝙蝠侠","vod_year":"2019","vod_remarks":"1989年06月22日上映"}]}"""
        val video = requireNotNull(Gson().fromJson(raw, AbsJson::class.java).list).single().toXmlVideo()
        assertEquals(1989, video.year)
        val info = VodInfo.fromVideo(video)
        val original = film.copy(year = 1989, title = "蝙蝠侠")
        val work = TmdbPoster.Work(info.name, null, info.year, "电影", null, null)
        assertEquals(original, work.pick(listOf(original.copy(year = 2019, id = 12), original), "蝙蝠侠"))
    }

    @Test fun unrelatedDatesNeverOverrideYear() {
        listOf("1989年02月29日上映", "2024年06月22日更新", "1989年06月22日重映", "2025-01-02").forEach {
            assertNull(com.github.avbox.osc.bean.premiereYear(it))
        }
        assertEquals(2000, com.github.avbox.osc.bean.premiereYear("2000-02-29上映"))
    }

    @Test fun firstCastRequestsAreBoundedAndUnique() {
        val cast = listOf("/a", "", "/a", "/b", "/c").map {
            com.github.avbox.osc.bean.TmdbCastMember(0, "", "", it)
        }
        assertEquals(listOf("/a", "/b"), com.github.avbox.osc.ui.firstCastPaths(cast))
    }

    @Test fun movieUsesLandscapeImageWhenAvailable() {
        val art = TmdbPoster.movieArtwork(listOf("", "/wide.jpg"), 1).single()
        assertTrue(art.backdrop)
        assertEquals("/wide.jpg", art.stillPath)
        assertTrue(TmdbPoster.movieArtwork(emptyList(), 1).isEmpty())
    }

    @Test fun airingSeasonAndPartialNumberingStayInSelectedSeason() {
        val seasons = listOf(TmdbSeason(1, 3), TmdbSeason(2, 12))
        assertEquals(listOf(2, 2, 2), TmdbPoster.seasonRefs(seasons, 2, listOf(1, 2, 3))?.map { it.seasonNumber })
        assertEquals(listOf(5, 3), TmdbPoster.seasonRefs(seasons, 2, listOf(5, 3))?.map { it.episodeNumber })
        assertNull(TmdbPoster.seasonRefs(seasons, 2, listOf(13)))
    }
}
