package com.github.avbox.osc.player

import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.data.WatchProgressIndex
import com.github.avbox.osc.sync.RemoteWatch
import org.junit.Assert.*
import org.junit.Test

class RemoteResumeTest {
    private fun item(episode: String = "第2集", position: Long = 12000L) =
        RemoteWatch.Item("My Film", episode, position, 120000L, 5000L, false)

    private fun line(vararg labels: String) = labels.map { VodInfo.VodSeries(it, "play") }.toMutableList()

    private fun info() = VodInfo(
        name = "myfilm", sourceKey = "mobile", id = "A", playFlag = "HD", playIndex = 0,
        seriesMap = linkedMapOf("SD" to line("EP02", "EP01"), "HD" to line("EP01", "EP02")),
    )

    @Test fun matchesByLabelThenChecksActualPlayerKeyAndRuntime() {
        val match = requireNotNull(RemoteResume.find(info(), item(), 0L, ""))
        assertEquals("HD", match.flag)
        assertEquals(1, match.index)
        val playing = info().copy(playFlag = match.flag, playIndex = match.index)
        val key = playing.playerProgressKey(match.flag, match.index, "EP02")
        assertEquals("mobileAHD1EP02", key)
        assertTrue(match.matches(playing, key, 122000L))
        assertFalse(match.matches(playing, key, 130000L))
        assertFalse(match.matches(playing, key, 10000L))
        assertFalse(match.matches(playing, "mobile|A|HD|1|false|EP02", 120000L))
        assertFalse(match.matches(playing.copy(sourceKey = "other"), key, 120000L))
        assertFalse(match.matches(playing.copy(id = "B"), key, 120000L))
        assertFalse(match.matches(playing.copy(playIndex = 0), key, 120000L))
    }

    @Test fun alternateLineAndMovieLabelsMapWithoutIndexGuessing() {
        val alternate = info().apply { seriesMap?.put("HD", line("EP01")) }
        val match = requireNotNull(RemoteResume.find(alternate, item(), 0L, ""))
        assertEquals("SD", match.flag)
        assertEquals(0, match.index)
        val movie = info().copy(seriesMap = linkedMapOf("HD" to line("HD")))
        assertNotNull(RemoteResume.find(movie, item("正片"), 0L, ""))
        val ambiguous = info().copy(seriesMap = linkedMapOf("HD" to line("HD", "正片")))
        assertNull(RemoteResume.find(ambiguous, item("正片"), 0L, ""))
        assertNull(RemoteResume.find(info().copy(name = "Other"), item(), 0L, ""))
        assertNull(RemoteResume.find(info(), item("EP99"), 0L, ""))
        assertNull(RemoteResume.find(info(), item(position = 120000L), 0L, ""))
    }

    @Test fun localChangesIncognitoAndStaleSelectionsPreventHandoff() {
        val selected = item()
        val older = WatchProgressIndex.withEp(null, "mobileAHD1EP02", 4000L)
        val newer = WatchProgressIndex.withEp(older, "mobileAHD1EP02", 6000L)
        assertNull(RemoteResume.find(info(), selected, 5000L, ""))
        assertNull(RemoteResume.find(info(), selected, 0L, newer))
        assertNull(RemoteResume.find(info(), selected, 0L, "invalid"))
        val match = requireNotNull(RemoteResume.find(info(), selected, 4000L, older))
        assertTrue(match.eligible(false, older))
        assertFalse(match.eligible(true, older))
        assertFalse(match.eligible(false, newer))
        val playing = info().copy(playIndex = 1)
        assertEquals(12000L, match.consume(playing, "mobileAHD1EP02", 120000L, false, older))
        assertNull(match.consume(playing, "mobileAHD1EP02", 120000L, false, older))
        assertFalse(match.eligible(false, older))
    }
}
