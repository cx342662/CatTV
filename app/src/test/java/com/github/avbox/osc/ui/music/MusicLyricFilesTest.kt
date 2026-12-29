package com.github.avbox.osc.ui.music

import java.io.ByteArrayInputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MusicLyricFilesTest {
    @get:Rule val folder = TemporaryFolder()
    private val track = LyricTrack("../station", "group", "line", "entry")
    private val sample = "[00:12.50]第一行\n[00:20.3]第二行"

    @Test fun localFilesSurviveReopenAndStayInTheirOwnTrack() {
        val dir = folder.newFolder()
        assertTrue(MusicLyricFiles(dir).save(track, sample.byteInputStream()))
        val store = MusicLyricFiles(dir)
        assertEquals(12500L, store.read(track).first().timeMs)
        assertTrue(store.read(track.copy(site = "other")).isEmpty())
        assertTrue(store.read(track.copy(song = "other")).isEmpty())
        assertTrue(store.read(track.copy(occurrence = 1)).isEmpty())
        assertTrue(store.remove(track))
        assertTrue(store.read(track).isEmpty())
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test fun invalidOrOversizedImportsNeverReplaceThePreviousFile() {
        val store = MusicLyricFiles(folder.newFolder())
        assertTrue(store.save(track, sample.byteInputStream()))
        assertFalse(store.save(track, "no times".byteInputStream()))
        val bytes = sample.toByteArray().copyOf(MusicLrc.MAX_BYTES + 1)
        assertFalse(store.save(track, ByteArrayInputStream(bytes)))
        assertEquals(2, store.read(track).size)
        assertTrue(store.save(track, "[00:01]替换".byteInputStream()))
        assertEquals(listOf(LyricLine(1000L, "替换")), store.read(track))
    }

    @Test fun typedTextSurvivesReopenWithOrWithoutTimestamps() {
        val dir = folder.newFolder()
        val store = MusicLyricFiles(dir)
        assertTrue(store.saveText(track, "\uFEFF 第一行\r\n\r\n第二行\n第一行  "))
        assertEquals(listOf("第一行", "第二行", "第一行").map { LyricLine(-1L, it) }, MusicLyricFiles(dir).read(track))
        assertTrue(store.saveText(track, sample))
        assertEquals(MusicLrc.parse(sample), MusicLyricFiles(dir).read(track))
        assertEquals(1, dir.listFiles().orEmpty().size)
    }

    @Test fun invalidTextAndUntimedFileImportsDoNotReplaceManualText() {
        val store = MusicLyricFiles(folder.newFolder())
        assertTrue(store.saveText(track, "保留这一行"))
        assertFalse(store.saveText(track, "\uFEFF\r\n  "))
        assertFalse(store.saveText(track, "invalid\u0000data"))
        assertFalse(store.saveText(track, "字".repeat(MusicLrc.MAX_BYTES / 3 + 1)))
        assertFalse(store.save(track, "无时间轴".byteInputStream()))
        assertEquals(listOf(LyricLine(-1L, "保留这一行")), store.read(track))
        assertTrue(store.remove(track))
        assertTrue(store.read(track).isEmpty())
    }

    @Test fun switchWhileLoadingDoesNotAllowLateResultsToOverwriteTheNextTrack() {
        val state = MusicPlayerState()
        state.applyMeta("A", "one", "site", "", listOf("one", "two"), 0, "set#0")
        state.beginLyric("one")
        assertTrue(state.lyricLoading)
        state.applyLyric("one", MusicLrc.parse(sample), local = true)
        assertTrue(state.localLyrics)
        state.applyMeta("A", "two", "site", "", listOf("one", "two"), 1, "set#1")
        state.beginLyric("two")
        state.applyLyric("one", MusicLrc.parse(sample), local = true)
        assertFalse(state.localLyrics)
        assertTrue(state.lyrics.isEmpty())
        assertTrue(state.lyricLoading)
        state.applyLyric("two", emptyList())
        assertFalse(state.lyricLoading)
    }
}
