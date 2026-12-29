package com.github.avbox.osc.sourcedata

import com.github.avbox.osc.bean.AbsSortJson
import com.github.avbox.osc.bean.AbsSortXml
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.MovieSort
import com.github.avbox.osc.bean.SourceBean
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicHomeRecommendationsTest {
    private val site = SourceBean().apply { name = "音乐" }

    @Test fun emptyCategoryContainerAllowsMusicRecommendations() {
        val result = AbsSortJson().toAbsSortXml()
        assertTrue(shouldFetchHomeRecommendations(site, result))
        assertFalse(shouldFetchHomeRecommendations(SourceBean().apply { name = "影视" }, result))
        result.classes?.sortList?.add(MovieSort.SortData("1", "歌曲"))
        assertFalse(shouldFetchHomeRecommendations(site, result))
    }

    @Test fun neverRefetchesExistingTracksOrOpensConfigurationSources() {
        val populated = AbsSortJson().toAbsSortXml().apply { videoList = mutableListOf(Movie.Video()) }
        assertFalse(shouldFetchHomeRecommendations(site, populated))
        for (result in listOf(AbsSortJson().toAbsSortXml(), AbsSortXml())) {
            assertFalse(shouldFetchHomeRecommendations(SourceBean().apply { manualOnly = true }, result))
            assertFalse(shouldFetchHomeRecommendations(SourceBean().apply { configurationCenter = true }, result))
            assertFalse(shouldFetchHomeRecommendations(SourceBean().apply { api = "csp_PanConfig" }, result))
        }
    }
}
