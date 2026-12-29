package com.github.avbox.osc.ui

import android.os.Looper
import com.github.avbox.osc.player.PlaybackLyrics
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.music.LyricLine
import com.github.avbox.osc.ui.music.LyricTrack
import com.github.avbox.osc.ui.music.MusicLyricFiles
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestApplication::class)
@LooperMode(LooperMode.Mode.PAUSED)
class MusicLyricsIntegrationTest {
    @get:Rule val folder = TemporaryFolder()
    private val track = LyricTrack("station", "id", "line", "song")

    private fun awaitLyrics(ready: () -> Boolean) {
        repeat(300) {
            shadowOf(Looper.getMainLooper()).idle()
            if (ready()) return
            Thread.sleep(10)
        }
        fail("Timed out waiting for lyrics")
    }

    @Test fun localOverrideTakesPriorityAndRemovingRestoresInlineStationLyrics() {
        val files = MusicLyricFiles(folder.newFolder())
        val vm = MusicPlayerViewModel()
        val response = JSONObject().put("lrc", JSONObject().put("lyric", "[00:04.500]站点"))
        val source = requireNotNull(PlaybackLyrics.from(response))
        vm.syncLyrics(files, track, source)
        awaitLyrics { !vm.ui.lyricLoading }
        assertEquals(listOf(LyricLine(4500L, "站点")), vm.ui.lyrics)
        var complete = false
        vm.updateLocalLyrics(files, track, { files.save(track, "[00:05]本机".byteInputStream()) }) { complete = it }
        awaitLyrics { complete && !vm.ui.lyricLoading }
        assertTrue(vm.ui.localLyrics)
        assertEquals(listOf(LyricLine(5000L, "本机")), vm.ui.lyrics)
        complete = false
        vm.updateLocalLyrics(files, track, { files.remove(track) }) { complete = it }
        awaitLyrics { complete && !vm.ui.lyricLoading }
        assertFalse(vm.ui.localLyrics)
        assertEquals(listOf(LyricLine(4500L, "站点")), vm.ui.lyrics)
    }

    @Test fun lateAudioCuesReplaceStationLyricsButNeverLeakToAnotherTrack() {
        val files = MusicLyricFiles(folder.newFolder())
        val vm = MusicPlayerViewModel()
        val station = "[00:04]站点"
        vm.syncLyrics(files, track, station)
        awaitLyrics { !vm.ui.lyricLoading }
        assertEquals(listOf(LyricLine(4000L, "站点")), vm.ui.lyrics)
        vm.syncLyrics(files, track, station, embedded = "[00:01]内嵌")
        awaitLyrics { !vm.ui.lyricLoading }
        assertEquals(listOf(LyricLine(1000L, "内嵌")), vm.ui.lyrics)
        assertFalse(vm.ui.localLyrics)
        vm.syncLyrics(files, track.copy(song = "next"), station, embedded = "无时间轴")
        awaitLyrics { !vm.ui.lyricLoading }
        assertEquals(listOf(LyricLine(4000L, "站点")), vm.ui.lyrics)
    }

    @Test fun localTextMasksLateAudioCuesUntilRemoved() {
        val files = MusicLyricFiles(folder.newFolder())
        val vm = MusicPlayerViewModel()
        val station = "[00:04]站点"
        assertTrue(files.saveText(track, "手动输入"))
        vm.syncLyrics(files, track, station)
        awaitLyrics { !vm.ui.lyricLoading }
        vm.syncLyrics(files, track, station, embedded = "[00:08]音频")
        vm.syncLyrics(files, track, station)
        assertTrue(vm.ui.localLyrics)
        assertEquals(listOf(LyricLine(-1L, "手动输入")), vm.ui.lyrics)
        var removed = false
        vm.updateLocalLyrics(files, track, { files.remove(track) }) { removed = it }
        awaitLyrics { removed && !vm.ui.lyricLoading }
        assertFalse(vm.ui.localLyrics)
        assertEquals(listOf(LyricLine(8000L, "音频")), vm.ui.lyrics)
    }

    @Test fun changingTrackWhilePickerIsOpenDoesNotAttachLyricsToTheWrongTrack() {
        val files = MusicLyricFiles(folder.newFolder())
        val vm = MusicPlayerViewModel()
        vm.syncLyrics(files, track, null)
        vm.startLyricPicker()
        vm.syncLyrics(files, track.copy(song = "next"), null)
        val picked = requireNotNull(vm.finishLyricPicker())
        assertEquals(track, picked)
        var complete = false
        vm.updateLocalLyrics(files, picked, { files.save(picked, "[00:03]本机".byteInputStream()) }) { complete = it }
        awaitLyrics { complete && !vm.ui.lyricLoading }
        assertTrue(vm.ui.lyrics.isEmpty())
        assertNull(vm.finishLyricPicker())
        vm.syncLyrics(files, track, null)
        awaitLyrics { !vm.ui.lyricLoading }
        assertEquals(listOf(LyricLine(3000L, "本机")), vm.ui.lyrics)
    }
}
