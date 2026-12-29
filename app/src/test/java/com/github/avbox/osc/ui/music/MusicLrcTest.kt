package com.github.avbox.osc.ui.music

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicLrcTest {
    @Test fun wordTimingSurvivesOffsetsSpacesRepeatedLinesAndTranslation() {
        val source = "[offset:200]\n[00:02][00:10]  <00:02.1>一<00:02.50>二<00:03>三<00:04>   \n[00:02]ABC"
        val lines = MusicLrc.parse(source)
        assertEquals("一二三\nABC", lines[0].text)
        assertEquals(0, lines[0].sungEnd(1800))
        assertEquals(1, lines[0].sungEnd(1900))
        assertEquals(2, lines[0].sungEnd(2300))
        assertEquals(3, lines[0].sungEnd(2800))
        assertEquals(0, lines[1].sungEnd(9800))
        assertEquals(2, lines[1].sungEnd(10300))
        assertEquals(3, lines[1].sungEnd(11000))
    }

    @Test fun outOfOrderTagsFallBackToWholeLines() {
        val line = MusicLrc.parse("[00:01]<00:03>A<00:02>B").single()
        assertEquals(LyricLine(1000, "AB"), line)
        assertEquals(2, line.sungEnd(1000))
    }


    @Test
    fun loadAcceptsInlineTimestampsAndEscapedLineEndings() = runBlocking {
        val source = "\uFEFF[ti:测试]\\r\\n[00:02]乙\\n[00:01.234]<00:01.234>甲"
        assertEquals(listOf(LyricLine(1234L, "甲"), LyricLine(2000L, "乙")), MusicLrc.load(source))
        assertEquals(listOf(LyricLine(500L, "编号")), MusicLrc.load("[00:00.50]编号"))
    }

    @Test
    fun offsetAppliesToEveryTimestampAndClampsAtZero() {
        val lines = MusicLrc.parse("[00:00.1][00:01.25]甲\n[Offset: +250]")
        assertEquals(listOf(LyricLine(0, "甲"), LyricLine(1000, "甲")), lines)
        assertEquals(listOf(LyricLine(1450, "乙")), MusicLrc.parse("[offset:-450]\n[00:01]乙"))
    }

    @Test
    fun simultaneousTranslationsAreMergedOnceInSourceOrder() {
        val source = "[00:03][00:01]编号一\n[00:01.0]Label 1\n[00:01.000]编号一\n[00:03.00]Label 3"
        assertEquals(
            listOf(LyricLine(1000, "编号一\nLabel 1"), LyricLine(3000, "编号一\nLabel 3")),
            MusicLrc.parse(source),
        )
    }

    @Test
    fun localFilesDecodeUnicodeAndShortGbkText() {
        val raw = "[00:01.5]测试"
        val expected = listOf(LyricLine(1500L, "测试"))
        for (charset in listOf(Charsets.UTF_8, Charsets.UTF_16LE, Charsets.UTF_16BE)) {
            assertEquals(charset.name(), expected, MusicLrc.parseBytes(raw.toByteArray(charset)))
            assertEquals(charset.name(), expected, MusicLrc.parseBytes(("\uFEFF" + raw).toByteArray(charset)))
        }
        assertEquals(expected, MusicLrc.parseBytes(raw.toByteArray(charset("GBK"))))
    }

    @Test
    fun invalidAndOversizedInputReturnsNoCues() {
        assertTrue(MusicLrc.parseBytes(byteArrayOf()).isEmpty())
        assertTrue(MusicLrc.parseBytes(byteArrayOf(0xff.toByte(), 0xfe.toByte(), 0x00)).isEmpty())
        assertTrue(MusicLrc.parseBytes("[00:01]\u0000binary".toByteArray()).isEmpty())
        assertTrue(MusicLrc.parseBytes(("[00:01]" + "x".repeat(MusicLrc.MAX_BYTES)).toByteArray()).isEmpty())
        assertTrue(MusicLrc.parse("[00:73]无效\n[00:01]  ").isEmpty())
        assertTrue(MusicLrc.parse("Dialogue: 0,0:00:NaN,0:00:10,Default,,0,0,0,,测试").isEmpty())
    }

    @Test
    fun subtitleSourcesKeepTheirLineBreaks() = runBlocking {
        val ass = "\uFEFFDialogue: 0,0:00:02.50,0:00:10,Default,,0,0,0,,甲\\n乙"
        assertEquals(listOf(LyricLine(2500, "甲\n乙")), MusicLrc.load(ass))
        val srt = "1\\n00:00:01,500 --> 00:00:03,000\\n甲\\n乙"
        assertEquals(listOf(LyricLine(1500, "甲\n乙")), MusicLrc.load(srt))
    }

    @Test
    fun parseLrcWithMultipleTimestamps() {
        val lines = MusicLrc.parse("[ti:标题]\n[00:12.34]第一句\n[00:15.00][01:20.00]第二句")
        assertEquals(3, lines.size)
        assertEquals(12340L, lines[0].timeMs)
        assertEquals("第一句", lines[0].text)
        assertEquals(15000L, lines[1].timeMs)
        assertEquals("第二句", lines[1].text)
        assertEquals(80000L, lines[2].timeMs)
    }

    @Test
    fun parseLrcKeepsShortFraction() {
        val lines = MusicLrc.parse("[00:01.5]半秒\n[01:02:100]冒号毫秒")
        assertEquals(1500L, lines[0].timeMs)
        assertEquals(62100L, lines[1].timeMs)
    }

    @Test
    fun parseSrtStripsBraceAndBreakTags() {
        val lines = MusicLrc.parse("1\n00:00:01,000 --> 00:00:03,000\n{\\an8}你好<br />世界\n")
        assertEquals(1, lines.size)
        assertEquals(1000L, lines[0].timeMs)
        assertEquals("你好\n世界", lines[0].text)
    }

    @Test
    fun parseWithoutTimestampReturnsEmpty() {
        assertEquals(0, MusicLrc.parse("没有时间戳的普通文本").size)
    }

    @Test
    fun parseLrcWithDialogueWordIsNotMistakenForAss() {
        val lines = MusicLrc.parse("[00:12.34]Dialogue: 一句歌词\n[00:15.00]第二句")
        assertEquals(2, lines.size)
        assertEquals("Dialogue: 一句歌词", lines[0].text)
        assertEquals(15000L, lines[1].timeMs)
    }

    @Test
    fun parseAssDialogueWithOverrideAndBreakTags() {
        val ass = """
            [Script Info]
            ScriptType: v4.00+
            PlayResX: 1280
            PlayResY: 720

            [V4+ Styles]
            Format: Name, Fontname, Fontsize
            Style: Default,Arial,20

            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:12.34,0:00:15.00,Default,,0,0,0,,第一句
            Dialogue: 0,0:00:15.00,0:00:18.00,Default,,0,0,0,,{\k50}第二句\N副歌,带逗号
        """.trimIndent()
        val lines = MusicLrc.parse(ass)
        assertEquals(2, lines.size)
        assertEquals(12340L, lines[0].timeMs)
        assertEquals("第一句", lines[0].text)
        assertEquals(15000L, lines[1].timeMs)
        assertEquals("第二句\n副歌,带逗号", lines[1].text)
    }
}
