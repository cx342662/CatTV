package com.github.avbox.osc.data

import com.github.avbox.osc.bean.VodInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class EpisodeMatcherTest {
    @Test fun lineScoreNeverRevivesATriedLineOrChangesAnEpisode() {
        val item = vod(listOf("a","b","c"),"a","b","c").copy(playFlag="a",playIndex=0)
        val current = series("第1集")
        val ranking = mapOf("c" to 100,"a" to 500)
        assertEquals("c" to 0, EpisodeMatcher.nextRetryLine(item,current,emptySet(),ranking))
        assertEquals("b" to 0, EpisodeMatcher.nextRetryLine(item,current,setOf("c"),ranking))
        assertEquals(null, EpisodeMatcher.nextRetryLine(item,current,setOf("b","c"),ranking))
    }


    private fun series(name: String): VodInfo.VodSeries = VodInfo.VodSeries(name, "http://example/$name")

    private fun seriesList(vararg names: String): List<VodInfo.VodSeries> =
        names.map { series(it) }

    private fun vod(flagNames: List<String>, vararg mapFlags: String): VodInfo = VodInfo(
        seriesFlags = ArrayList(flagNames.map { VodInfo.VodSeriesFlag(it) }),
        seriesMap = LinkedHashMap<String?, MutableList<VodInfo.VodSeries>>().apply {
            for (flag in mapFlags) put(flag, seriesList("第1集").toMutableList())
        },
    )

    @Test
    fun episodeNumber_fromCommonNameForms() {
        assertEquals(12, EpisodeMatcher.extractEpisodeNumber("第12集"))
        assertEquals(12, EpisodeMatcher.extractEpisodeNumber("第 12 集"))
        assertEquals(12, EpisodeMatcher.extractEpisodeNumber("EP12"))
        assertEquals(12, EpisodeMatcher.extractEpisodeNumber("E12"))
        assertEquals(12, EpisodeMatcher.extractEpisodeNumber("12"))
    }

    @Test
    fun episodeNumber_ignoresYearBracketsAndQuality() {
        assertEquals(5, EpisodeMatcher.extractEpisodeNumber("[1080P] 第5集"))
        assertEquals(8, EpisodeMatcher.extractEpisodeNumber("影片名 (2024) 第08集"))
        assertEquals(1000, EpisodeMatcher.extractEpisodeNumber("名侦探柯南 2024 第1000集"))
        assertEquals(2, EpisodeMatcher.extractEpisodeNumber("S01E02"))
        assertEquals(90, EpisodeMatcher.extractEpisodeNumber("[DZAUU]90_4K.mp4[677.96MB]"))
        assertEquals(93, EpisodeMatcher.extractEpisodeNumber("[DZAUU]93_4K.mkv"))
    }

    @Test
    fun episodeNumber_withoutNumber_isMinusOne() {
        assertEquals(-1, EpisodeMatcher.extractEpisodeNumber(null))
        assertEquals(-1, EpisodeMatcher.extractEpisodeNumber(""))
        assertEquals(-1, EpisodeMatcher.extractEpisodeNumber("抢先版"))
        assertEquals(-1, EpisodeMatcher.extractEpisodeNumber("【测试】1080P"))
    }

    @Test
    fun matchScore_exactNameWins() {
        assertEquals(100, EpisodeMatcher.episodeMatchScore("第3集", 3, "第3集"))
        assertEquals(100, EpisodeMatcher.episodeMatchScore("Final", -1, "final"))
    }

    @Test
    fun matchScore_sameEpisodeNumber() {
        assertEquals(80, EpisodeMatcher.episodeMatchScore("第3集", 3, "第3话"))
        assertEquals(0, EpisodeMatcher.episodeMatchScore("第3集", 3, "第5集"))
    }

    @Test
    fun matchScore_containsNameOnlyWhenNoEpisodeNumber() {
        assertEquals(70, EpisodeMatcher.episodeMatchScore("正片", -1, "正片 上"))
        assertEquals(60, EpisodeMatcher.episodeMatchScore("正片 上", -1, "正片"))
        assertEquals(0, EpisodeMatcher.episodeMatchScore("正", -1, "正片"))
        assertEquals(0, EpisodeMatcher.episodeMatchScore("正片", -1, "正"))
    }

    @Test
    fun matchScore_emptyInputs() {
        assertEquals(0, EpisodeMatcher.episodeMatchScore(null, -1, "x"))
        assertEquals(0, EpisodeMatcher.episodeMatchScore("x", -1, null))
        assertEquals(0, EpisodeMatcher.episodeMatchScore("", 3, ""))
    }

    @Test
    fun sameEpisodeIndex_matchesByEpisodeNumber() {
        val targets = seriesList("第1集", "第3集", "第5集")
        assertEquals(1, EpisodeMatcher.sameEpisodeIndex(series("第3集"), targets, 0))
    }

    @Test
    fun sameEpisodeIndex_tieKeepsFirstCandidate() {
        val targets = seriesList("第3话", "EP3")
        assertEquals(0, EpisodeMatcher.sameEpisodeIndex(series("第3集"), targets, 0))
    }

    @Test
    fun sameEpisodeIndex_exactNameBeatsEarlierEpisodeNumber() {
        assertEquals(1, EpisodeMatcher.sameEpisodeIndex(series("第3集"), seriesList("EP3", "第3集"), 0))
    }

    @Test
    fun sameEpisodeIndex_containsMatchWhenNoEpisodeNumber() {
        assertEquals(0, EpisodeMatcher.sameEpisodeIndex(series("正片"), seriesList("正片 上", "其他"), 1))
    }

    @Test
    fun sameEpisodeIndex_noMatch_fallsBackAndClamps() {
        val targets = seriesList("第1集", "第2集")
        assertEquals(1, EpisodeMatcher.sameEpisodeIndex(series("第99集"), targets, 5))
        assertEquals(0, EpisodeMatcher.sameEpisodeIndex(series("第99集"), targets, -3))
    }

    @Test
    fun sameEpisodeIndex_degenerateInputs() {
        val targets = seriesList("第1集", "第2集", "第3集")
        assertEquals(0, EpisodeMatcher.sameEpisodeIndex(series("第3集"), null, 0))
        assertEquals(0, EpisodeMatcher.sameEpisodeIndex(series("第3集"), seriesList(), 0))
        assertEquals(0, EpisodeMatcher.sameEpisodeIndex(series("第3集"), seriesList("第9集"), 0))
        assertEquals(1, EpisodeMatcher.sameEpisodeIndex(null, targets, 1))
        assertEquals(2, EpisodeMatcher.sameEpisodeIndex(VodInfo.VodSeries(), targets, 9))
    }

    @Test
    fun lineFlags_seriesFlagsFirstThenRemainingMapKeys() {
        val info = vod(
            listOf("线路A", "", "线路B", "线路A"),
            "线路B", "线路A", "线路C", "",
        )
        assertEquals(listOf("线路A", "线路B", "线路C"), EpisodeMatcher.lineFlagsInDisplayOrder(info))
    }

    @Test
    fun lineFlags_nullVodOrMap_isEmpty() {
        assertEquals(0, EpisodeMatcher.lineFlagsInDisplayOrder(null).size)
        assertEquals(0, EpisodeMatcher.lineFlagsInDisplayOrder(VodInfo()).size)
    }

    @Test
    fun lineFlagIndex_foundAndMissing() {
        val flags = listOf("线路A", "线路B")
        assertEquals(1, EpisodeMatcher.lineFlagIndex(flags, "线路B"))
        assertEquals(-1, EpisodeMatcher.lineFlagIndex(flags, "线路C"))
        assertEquals(-1, EpisodeMatcher.lineFlagIndex(null, "线路A"))
        assertEquals(-1, EpisodeMatcher.lineFlagIndex(flags, null))
        assertEquals(-1, EpisodeMatcher.lineFlagIndex(flags, ""))
    }

    @Test fun seasonAndReleaseTagsDoNotOverrideEpisode() {
        assertEquals(23, EpisodeMatcher.extractEpisodeNumber("第4季第23集"))
        assertEquals(205, EpisodeMatcher.extractEpisodeNumber("凡人修仙传 [205] 2160p.mkv"))
        assertEquals(172, EpisodeMatcher.extractEpisodeNumber("仙逆 第一百七十二集"))
        assertEquals(2, EpisodeMatcher.extractEpisodeNumber("剧名.2026.S04E02.1080p.x265.mkv"))
    }

    @Test fun switchingLinesPrefersMatchingSeasonOverSameNumberOrUnmarkedFile() {
        val targets = seriesList("Show.S01E05.mkv", "第5集", "Show.S04E05.mkv")
        assertEquals(2, EpisodeMatcher.sameEpisodeIndex(series("S04E05"), targets, 0))
        assertEquals(2, EpisodeMatcher.sameEpisodeIndex(series("第4季第5集"), targets, 0))
    }

    @Test fun switchingLinesRetainsAbsoluteNumbersInBracketsInsteadOfPosition() {
        val partial = seriesList("仙逆 [172].mkv", "仙逆 [171].mkv", "仙逆 [170].mkv")
        assertEquals(1, EpisodeMatcher.sameEpisodeIndex(series("第171集"), partial, 0))
    }

    @Test fun automaticRetryDoesNotClampLaterEpisodesToAnUnnumberedClip() {
        val clips = seriesList("正片")
        assertEquals(-1, EpisodeMatcher.retryEpisodeIndex(series("第2集"), clips, 1))
        assertEquals(-1, EpisodeMatcher.retryEpisodeIndex(null, clips, 1))
        assertEquals(0, EpisodeMatcher.sameEpisodeIndex(series("第2集"), clips, 1))
    }

    @Test fun automaticRetryRequiresEpisodeEvidenceWhenOnlyOneItemRemains() {
        assertEquals(-1, EpisodeMatcher.retryEpisodeIndex(series("第1集"), seriesList("花絮"), 0, true))
        assertEquals(-1, EpisodeMatcher.retryEpisodeIndex(series("上"), seriesList("上"), 0, true))
        assertEquals(0, EpisodeMatcher.retryEpisodeIndex(series("第2集"), seriesList("EP02"), 1, true))
        assertEquals(0, EpisodeMatcher.retryEpisodeIndex(series("正片"), seriesList("高清"), 0))
    }

    @Test fun automaticRetryFindsTheSameEpisodeOnAnEarlierUntriedLine() {
        val current = series("第2集")
        val info = VodInfo(
            playFlag = "蓝光1", playIndex = 1,
            seriesMap = linkedMapOf(
                "蓝光2" to seriesList("EP03", "EP01", "EP02").toMutableList(),
                "蓝光1" to mutableListOf(series("第1集"), current),
                "单条" to mutableListOf(series("正片")),
            ),
        )
        assertEquals("蓝光2" to 2, EpisodeMatcher.nextRetryLine(info, current, emptySet()))
        assertEquals(null, EpisodeMatcher.nextRetryLine(info, current, setOf("蓝光2")))
    }

    @Test fun automaticRetryPreservesDisplayOrderAndStopsAfterAllMatchesFail() {
        val info = vod(listOf("C", "B", "A"), "A", "B", "C").copy(playFlag = "B")
        assertEquals("A" to 0, EpisodeMatcher.nextRetryLine(info, series("第1集"), emptySet()))
        assertEquals("C" to 0, EpisodeMatcher.nextRetryLine(info, series("第1集"), setOf("A")))
        assertEquals(null, EpisodeMatcher.nextRetryLine(info, series("第1集"), setOf("A", "C")))
        assertEquals(null, EpisodeMatcher.nextRetryLine(VodInfo(), null, emptySet()))
    }

    @Test fun automaticRetrySkipsKnownMismatchesButAllowsUnnumberedLines() {
        val current = series("S04E23")
        assertEquals(-1, EpisodeMatcher.retryEpisodeIndex(current, seriesList("S03E23", "S04E24"), 0))
        assertEquals(-1, EpisodeMatcher.retryEpisodeIndex(current, seriesList("第24集"), 0))
        assertEquals(0, EpisodeMatcher.retryEpisodeIndex(current, seriesList("正片"), 0))
        assertEquals(0, EpisodeMatcher.retryEpisodeIndex(current, seriesList("第23集"), 0))
        assertEquals(-1, EpisodeMatcher.matchingEpisodeIndex(current, seriesList("第1集")))
    }

    @Test fun matchesChineseSeasonAndEpisodeLabels() {
        val targets = seriesList("第一季第五集", "第四季第五集")
        assertEquals(1, EpisodeMatcher.sameEpisodeIndex(series("S04E05"), targets, 0))
        assertEquals(205, EpisodeMatcher.extractEpisodeNumber("第二〇五集"))
    }

    @Test fun resumeMovesWithNewFilesAndReversedLines() {
        val history = VodInfo(playNote = "第171集", playIndex = 5)
        val current = (168..173).map { series("仙逆 [$it].mkv") }
        assertEquals(3, EpisodeMatcher.restoredIndex(history, current))
        assertEquals(2, EpisodeMatcher.restoredIndex(history.copy(reverseSort = true), current.reversed()))
        assertEquals(3, EpisodeMatcher.restoredIndex(history.copy(playNote = "", playIndex = 3), current))
        assertEquals(0, EpisodeMatcher.restoredIndex(history, emptyList()))
    }

    @Test fun refreshingTheActiveEpisodePrefersCurrentSelectionOverEarlierRecord() {
        val names = seriesList("EP01", "EP02", "EP03")
        val selected = VodInfo(playFlag = "A", playIndex = 1, playNote = "EP01",
            seriesMap = linkedMapOf("A" to names.toMutableList()))
        assertEquals(2, EpisodeMatcher.restoredIndex(selected, listOf(series("EP00")) + names))
    }
}
