package com.github.avbox.osc.bean

import org.junit.Assert.assertEquals
import org.junit.Test

class DanmuEpisodeNumberTest {
    @Test fun logVarFileLabels() {
        fun matches(file:String,label:String) = DanmuEpisodeNumber.acceptsFile("三体",file,"1","三体(2023)",label)
        assertEquals(true,matches("三体.S01E01.2023.1080p.mkv","三体_01"))
        assertEquals(false,matches("三体.S01E01.mkv","三体_10"))
        assertEquals(false,matches("三体.S02E01.mkv","三体_01"))
        assertEquals(false,matches("三体.S01E10.mkv","三体_01"))
    }

    @Test fun separatesSeasonFromEpisode() {
        assertEquals(2, DanmuEpisodeNumber.parse("S01E02 1080P"))
        assertEquals(12, DanmuEpisodeNumber.parse("2x12"))
    }

    @Test fun ignoresQualityAndYearWhenEpisodeIsLabelled() {
        assertEquals(3, DanmuEpisodeNumber.parse("2026 第03集 4K"))
        assertEquals(7, DanmuEpisodeNumber.parse("EP.07 2160P"))
        assertEquals(12, DanmuEpisodeNumber.parse("第十二集"))
        assertEquals(105, DanmuEpisodeNumber.parse("第一百零五话"))
    }

    @Test fun ignoresVideoDimensions() {
        assertEquals(205, DanmuEpisodeNumber.parse("第205集 1920x1080"))
        assertEquals(23, DanmuEpisodeNumber.parse("3840 x 2160 S04E23"))
        assertEquals(-1, DanmuEpisodeNumber.parse("1920x800"))
        assertEquals(-1, DanmuEpisodeNumber.parse("720 x 480"))
        assertEquals(12, DanmuEpisodeNumber.parse("2 x 12"))
    }

    @Test fun seasonBeforeWhitespaceIsNotAnEpisode() {
        assertEquals(23, DanmuEpisodeNumber.parse("第4季 第23集"))
        assertEquals(23, DanmuEpisodeNumber.parse("第 4 季 第23集"))
        assertEquals(-1, DanmuEpisodeNumber.parse("第4季"))
    }

    @Test fun refusesUnlabelledQualityOrMovieYears() {
        assertEquals(-1, DanmuEpisodeNumber.parse("1080P"))
        assertEquals(-1, DanmuEpisodeNumber.parse("2026"))
        assertEquals(-1, DanmuEpisodeNumber.parse("电影 4K"))
        assertEquals(2, DanmuEpisodeNumber.parse("02 - 开始"))
    }
}
