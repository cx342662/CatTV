package com.github.avbox.osc.bean

import org.junit.Assert.assertEquals
import org.junit.Test

class SourceEpisodeListTest {
    private fun episodes(vararg names: String): List<String?> {
        val video = Movie.Video()
        video.urlBean = Movie.Video.UrlBean().apply {
            infoList = arrayListOf(Movie.Video.UrlBean.UrlInfo().apply {
                flag = "line"
                beanList = names.map { Movie.Video.UrlBean.UrlInfo.InfoBean(it, it) }.toMutableList()
            })
        }
        return VodInfo.fromVideo(video).seriesMap?.get("line").orEmpty().map { it.name }
    }

    @Test fun largeNumericFilenameDoesNotAbortOpeningTheDetailsPage() {
        val names = arrayOf("202612240001.mp4", "202612240002.mp4", "202612240003.mp4")
        assertEquals(names.toList(), episodes(*names))
    }

    @Test fun matchingUsesEpisodeNotFileSizeOrYearWhenDetectingOrder() {
        val names = (1..3).map { "[${730 - it}.5MB] Show.2026.S04E0$it.2160p.mp4" }
        assertEquals(names, episodes(*names.toTypedArray()))
        assertEquals(names, episodes(*names.reversed().toTypedArray()))
    }

    @Test fun seasonBoundaryDoesNotReverseAnAscendingList() {
        val names = listOf("S01E10", "S02E01", "S02E10", "S03E01")
        assertEquals(names, episodes(*names.toTypedArray()))
    }
}
