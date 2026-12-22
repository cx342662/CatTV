package com.github.avbox.osc.net

import com.github.avbox.osc.bean.Movie
import org.junit.Assert.assertEquals

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchSettingsTest {
    @Test fun broadSearchKeepsAllAndRanksNormalizedMatchesBeforeSequels() {
        val titles = listOf("庆余年2", "庆余年【全46集】", "庆余年", "庆余年外传")
        val raw = titles.map { title -> Movie.Video().apply { name = title } }
        val exact = SearchSettings.matches(raw, "庆余年", true)
        val broad = SearchSettings.matches(raw, "庆余年", false)
        assertEquals(listOf("庆余年", "庆余年【全46集】"), exact.map { it.name })
        assertEquals(listOf("庆余年", "庆余年【全46集】", "庆余年2", "庆余年外传"), broad.map { it.name })
        assertEquals(titles, raw.map { it.name })
    }

    @Test
    fun exactMatch_ignoresBracketNotes() {
        assertTrue(SearchSettings.isExactMatch("庆余年(2019)", "庆余年"))
        assertTrue(SearchSettings.isExactMatch("庆余年【全46集】", "庆余年"))
        assertTrue(SearchSettings.isExactMatch("庆余年 [1080P]", "庆余年"))
        assertTrue(SearchSettings.isExactMatch("庆余年（第一季）", "庆余年"))
    }

    @Test
    fun exactMatch_ignoresSpacePunctuationAndCase() {
        assertTrue(SearchSettings.isExactMatch(" 庆 余年 ", "庆余年"))
        assertTrue(SearchSettings.isExactMatch("Stranger-Things", "stranger things"))
    }

    @Test
    fun exactMatch_distinguishesTitleBody() {
        assertFalse(SearchSettings.isExactMatch("庆余年 第二季", "庆余年"))
        assertFalse(SearchSettings.isExactMatch("庆余年2", "庆余年"))
        assertFalse(SearchSettings.isExactMatch("庆余年之少年纵横", "庆余年"))
    }

    @Test
    fun exactMatch_emptyAndNullAreSafe() {
        assertFalse(SearchSettings.isExactMatch(null, "庆余年"))
        assertFalse(SearchSettings.isExactMatch("庆余年", null))
        assertFalse(SearchSettings.isExactMatch("", ""))
    }
}
