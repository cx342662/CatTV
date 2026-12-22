package com.github.avbox.osc.api

import com.github.avbox.osc.bean.TmdbEpisodeRef
import com.github.avbox.osc.bean.TmdbSeason
import com.github.avbox.osc.bean.VodInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IntroDbEpisodeTest {
    private val seasons = listOf(TmdbSeason(0, 3), TmdbSeason(1, 7), TmdbSeason(2, 13))

    private fun show(label: String, count: Int = 1, index: Int = 0, reversed: Boolean = false): VodInfo {
        val entries = MutableList(count) { i ->
            VodInfo.VodSeries(if (i == index) label else "E" + (if (reversed) count - i else i + 1))
        }
        return VodInfo(name = "普通剧名", playFlag = "线路", playIndex = index, reverseSort = reversed,
            seriesMap = linkedMapOf("线路" to entries))
    }

    @Test fun aSingleSeasonWorksWithoutSeasonInTitleAndKeepsActualEpisodeNumber() {
        val partial = show("第12集", 4, 1)
        assertEquals(TmdbEpisodeRef(2, 12), IntroDbEpisode.resolve(partial, seasons.drop(2)))
        assertEquals(TmdbEpisodeRef(1, 3), IntroDbEpisode.resolve(show("第三集"), seasons.take(2)))
    }

    @Test fun embeddedCoordinatesTakePriorityOverSeriesName() {
        val info = show("S02E04 1080P").copy(name = "剧名 第一季")
        assertEquals(TmdbEpisodeRef(2, 4), IntroDbEpisode.resolve(info, seasons))
        assertEquals(TmdbEpisodeRef(2, 8), IntroDbEpisode.resolve(show("第2季 第8集"), seasons))
        assertEquals(TmdbEpisodeRef(1, 2), IntroDbEpisode.resolve(show("02").copy(name = "剧名 第一季"), emptyList()))
    }

    @Test fun completePlaylistAndReverseOrderMapToTheSameEpisode() {
        assertEquals(TmdbEpisodeRef(2, 2), IntroDbEpisode.resolve(show("09", 20, 8), seasons))
        assertEquals(TmdbEpisodeRef(2, 2), IntroDbEpisode.resolve(show("09", 20, 11, true), seasons))
        assertEquals(TmdbEpisodeRef(2, 4), IntroDbEpisode.resolve(show("04", 13, 3), seasons))
    }

    @Test fun trailersDoNotOffsetRealEpisodesOrCountAsPartOfASeason() {
        val mixed = show("第3集", 8, 3)
        requireNotNull(mixed.seriesMap?.get(mixed.playFlag))[0] = VodInfo.VodSeries("预告片")
        assertEquals(TmdbEpisodeRef(1, 3), IntroDbEpisode.resolve(mixed, seasons))
        assertEquals(TmdbEpisodeRef(1, 3), IntroDbEpisode.resolve(mixed, seasons.take(2)))
        assertNull(IntroDbEpisode.resolve(mixed.copy(playIndex = 0), seasons))
    }

    @Test fun ambiguousMetadataExtrasAndSplitEpisodesDoNotInventTimestamps() {
        assertNull(IntroDbEpisode.resolve(show("01"), seasons))
        assertNull(IntroDbEpisode.resolve(show("01", 7), seasons + TmdbSeason(3, 7)))
        assertNull(IntroDbEpisode.resolve(show("第1集预告"), seasons.take(2)))
        assertNull(IntroDbEpisode.resolve(show("4K"), seasons.take(2)))
        assertNull(IntroDbEpisode.resolve(show("第1集", 14), seasons.take(2)))
        assertNull(IntroDbEpisode.resolve(show("第8集"), seasons.take(2)))
    }
}
