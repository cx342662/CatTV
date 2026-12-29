package com.github.avbox.osc.player

import android.util.Base64
import com.github.avbox.osc.testing.TestApplication
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestApplication::class)
class PlaybackLyricsTest {
    private val timed = "[00:01.50]第一句\n[00:03.00]第二句"
    private val remote = "https://example.test/song.lrc?key=test#lyrics.lrc"

    private fun assertInline(info: JSONObject, expected: String, extension: String = "lrc") {
        val source = requireNotNull(PlaybackLyrics.from(info))
        assertTrue(source.startsWith("data:text/plain;base64,"))
        assertTrue(source.endsWith("#lyrics.$extension"))
        val payload = source.substringAfter(',').substringBefore('#')
        assertEquals(expected, Base64.decode(payload, Base64.DEFAULT).decodeToString())
    }

    @Test fun acceptsTimedTextAndSuppliedLinksWithoutFetchingThem() {
        for (key in listOf("lyric", "lyrics", "lrc", "lyricUrl", "lrcUrl", "lyricsUrl", "lrc_url", "lyric_url")) {
            assertInline(JSONObject().put(key, timed), timed)
            assertEquals(remote, PlaybackLyrics.from(JSONObject().put(key, remote)))
        }
        val data = "data:text/plain,%5B00%3A00%5Dsample#sample.lrc"
        assertEquals(data, PlaybackLyrics.from(JSONObject().put("lyric", data)))
    }

    @Test fun picksFirstUsableTrackAndDoesNotEraseFallback() {
        val options = JSONArray().put(JSONObject.NULL).put("").put(JSONObject().put("wrong", "field"))
        val info = JSONObject().put("lyrics", options).put("lyric", remote)
        assertEquals(remote, PlaybackLyrics.from(info))
        options.put(JSONObject().put("data", JSONObject().put("lrc", JSONObject().put("lyric", timed))))
        assertInline(info, timed)
        options.put("https://example.test/alternate.lrc")
        assertInline(info, timed)
    }

    @Test fun handlesTimedRowsWithoutGuessingUnlabelledNumericUnits() {
        val lines = JSONArray(listOf("[ti:标题]", "") + timed.lines())
        assertInline(JSONObject().put("lyrics", lines), timed)
        val rows = JSONArray()
            .put(JSONObject().put("time", "00:01.50").put("text", "第一句"))
            .put(JSONObject().put("timeMs", 3000).put("lyric", "第二句"))
        assertInline(JSONObject().put("lrc", rows), "[00:01.50]第一句\n[00:03.000]第二句")
        val ambiguous = JSONObject().put("time", 302).put("text", "text")
        assertNull(PlaybackLyrics.from(JSONObject().put("lrc", JSONArray().put(ambiguous))))
    }

    @Test fun usesEmbeddedDataForLocalProxyAndKeepsSuppliedRemoteUrlOtherwise() {
        val entry = JSONObject().put("url", "http://127.0.0.1:8080/line").put("data", timed)
        val info = JSONObject().put("lyrics", JSONArray().put(entry))
        assertInline(info, timed)
        entry.put("url", remote)
        assertEquals(remote, PlaybackLyrics.from(info))
    }

    @Test fun ordinaryVideoSubtitlesStaySeparate() {
        val normal = JSONObject().put("name", "中文").put("format", "text/x-ssa").put("url", "https://example.test/movie.ass")
        val subs = JSONArray().put(normal)
        val info = JSONObject().put("subs", subs)
        assertFalse(PlaybackLyrics.isLyricSubtitle(normal))
        assertNull(PlaybackLyrics.from(info))
        val song = JSONObject().put("format", "text/lrc").put("data", timed)
        subs.put(song)
        assertTrue(PlaybackLyrics.isLyricSubtitle(song))
        assertInline(info, timed)
        assertTrue(PlaybackLyrics.isLyricSubtitle(JSONObject().put("url", remote)))
        assertTrue(PlaybackLyrics.isLyricSubtitle(JSONObject().put("name", "歌詞")))
        assertEquals(remote, PlaybackLyrics.from(info.put("lyric", remote)))
    }

    @Test fun preservesSubtitleFormatForTheVideoPlayer() {
        val srt = "1\n00:00:01,000 --> 00:00:02,000\n字幕"
        val ass = "[Events]\nDialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,字幕"
        for ((extension, text) in mapOf("srt" to srt, "ass" to ass)) {
            val entry = JSONObject().put("name", "Lyrics").put("data", text)
            assertInline(JSONObject().put("subs", JSONArray().put(entry)), text, extension)
        }
    }

    @Test fun ignoresLocalPathsUnrelatedMediaAndMalformedFields() {
        val info = JSONObject().put("url", remote).put("data", timed).put("subt", remote)
        for (value in listOf("file:///sdcard/test.lrc", "content://app/test", "/sdcard/test.lrc", "../file", "https://", "data:,", "无时间轴", 0, JSONObject.NULL)) {
            assertNull(PlaybackLyrics.from(info.put("lrc", value)))
            assertNull(PlaybackLyrics.from(info.put("lrc", JSONObject().put("url", value))))
        }
    }
}
