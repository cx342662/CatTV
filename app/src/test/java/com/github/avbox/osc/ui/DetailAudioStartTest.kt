package com.github.avbox.osc.ui

import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.player.core.PlayState
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.settings.UiSettingsState
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(AndroidJUnit4::class)
@Config(
    sdk = [35], application = TestApplication::class,
    shadows = [DetailDefaults::class], instrumentedPackages = ["com.github.avbox.osc.util"],
)
class DetailAudioStartTest {
    private val vm = DetailViewModel()
    private val autoOpen = UiSettingsState.musicAutoOpenPage

    private fun load(site: String, playIndex: Int = 1) {
        val info = VodInfo(
            sourceName = site, playFlag = "default", playIndex = playIndex,
            seriesMap = linkedMapOf("default" to mutableListOf(
                VodInfo.VodSeries("01", "first"), VodInfo.VodSeries("02", "second"),
            )),
        )
        ReflectionHelpers.setField(vm, "vodInfo", info)
    }

    @After fun cleanup() {
        UiSettingsState.musicAutoOpenPage = autoOpen
        vm.viewModelScope.cancel()
    }

    @Test fun playbackClickTimeBelongsOnlyToTheLatestExplicitSelection() {
        load("movie")
        vm.onPlayRequested(DetailPlaybackEntry.PlayCapsule, clickedAtMs = 110L)
        vm.onPlayRequested(DetailPlaybackEntry.Episode, clickedAtMs = 220L)
        val selected = requireNotNull(vm.preparePlaySession())
        assertEquals(220L, selected.takePlayClickMs())
        assertEquals(-1L, selected.takePlayClickMs())
        assertEquals(-1L, requireNotNull(vm.preparePlaySession()).takePlayClickMs())
    }

    @Test fun resumeMusicKeepsPosterAndSelectedTrackUntilHandoff() {
        load("小猫 | 音乐")
        vm.onPlayRequested(DetailPlaybackEntry.PlayCapsule)
        val check = requireNotNull(vm.audioCheck.value)
        assertFalse(vm.inlinePlayback.value)
        assertFalse(vm.fullScreen.value)
        assertFalse(vm.enteringFullscreen.value)
        assertEquals(1, vm.preparePlaySession()?.vod()?.playIndex)
        vm.finishAudioCheck(check, showVideo = false)
        assertNull(vm.audioCheck.value)
        assertFalse(vm.inlinePlayback.value)
        assertFalse(vm.fullScreen.value)
        assertEquals(1, vm.playSignal.value)
    }

    @Test fun artistPageSecondTrackKeepsArtistVisibleForOpaqueSourceAndUrl() {
        load("小酷", playIndex = 0)
        vm.onEpisodeClick(1, fromMusicPage = true)
        val check = requireNotNull(vm.audioCheck.value)
        assertEquals(1, vm.preparePlaySession()?.vod()?.playIndex)
        assertFalse(vm.inlinePlayback.value)
        assertFalse(vm.fullScreen.value)
        vm.finishAudioCheck(check, showVideo = false)
        assertFalse(vm.inlinePlayback.value)
        assertEquals(1, vm.playSignal.value)
    }

    @Test fun artistPageDoesNotOverrideDisabledAutoOpen() {
        load("小酷")
        UiSettingsState.musicAutoOpenPage = false
        vm.onPlayRequested(DetailPlaybackEntry.Episode, fromMusicPage = true)
        assertNull(vm.audioCheck.value)
        assertTrue(vm.inlinePlayback.value)
    }

    @Test fun resolvingTrackDoesNotExposePreviousPlaybackState() {
        for (state in listOf(PlayState.PLAYING, PlayState.PAUSED, PlayState.COMPLETED)) {
            assertFalse(DetailPlaybackPolicy.revealPlayer(state, failed = false, autoOpen = true, resolving = true))
            assertTrue(DetailPlaybackPolicy.revealPlayer(state, failed = false, autoOpen = true, resolving = false))
        }
        assertTrue(DetailPlaybackPolicy.revealPlayer(PlayState.IDLE, failed = true, autoOpen = true, resolving = true))
        assertTrue(DetailPlaybackPolicy.revealPlayer(PlayState.ERROR, failed = false, autoOpen = true, resolving = true))
        assertTrue(DetailPlaybackPolicy.revealPlayer(PlayState.IDLE, failed = false, autoOpen = false, resolving = true))
    }

    @Test fun tabletBookDoesNotRotateAndCancelledResultCannotOpenVideo() {
        load("听书")
        vm.onPlayRequested(DetailPlaybackEntry.Episode, tablet = true)
        val check = requireNotNull(vm.audioCheck.value)
        assertFalse(vm.fullScreen.value)
        assertFalse(vm.inlinePlayback.value)
        vm.finishAudioCheck(check, showVideo = false)
        vm.finishAudioCheck(check, showVideo = true)
        assertFalse(vm.fullScreen.value)
        assertFalse(vm.inlinePlayback.value)
    }

    @Test fun videoOnMusicSiteUsesOriginalModeWithoutStartingTwice() {
        load("音乐")
        vm.onPlayRequested(DetailPlaybackEntry.Episode)
        vm.finishAudioCheck(requireNotNull(vm.audioCheck.value), showVideo = true)
        assertTrue(vm.inlinePlayback.value)
        assertFalse(vm.fullScreen.value)
        assertEquals(1, vm.playSignal.value)
    }

    @Test fun manualPlayerPreferenceSkipsAutomaticHandoff() {
        load("听书")
        UiSettingsState.musicAutoOpenPage = false
        vm.onPlayRequested(DetailPlaybackEntry.Episode)
        assertNull(vm.audioCheck.value)
        assertTrue(vm.inlinePlayback.value)
    }

    @Test fun lateVideoResultDoesNotInterruptNewerBookRequest() {
        load("听书")
        vm.onPlayRequested(DetailPlaybackEntry.PlayCapsule)
        val first = requireNotNull(vm.audioCheck.value)
        vm.onPlayRequested(DetailPlaybackEntry.Episode)
        val second = requireNotNull(vm.audioCheck.value)
        vm.finishAudioCheck(first, showVideo = true)
        assertSame(second, vm.audioCheck.value)
        assertFalse(vm.inlinePlayback.value)
        assertFalse(vm.fullScreen.value)
        assertEquals(2, vm.playSignal.value)
    }

    @Test fun standardTabletVideoStillStartsInFullscreen() {
        load("电影")
        vm.onPlayRequested(DetailPlaybackEntry.PlayCapsule, tablet = true)
        assertNull(vm.audioCheck.value)
        assertTrue(vm.fullScreen.value)
        assertFalse(vm.inlinePlayback.value)
    }

    @Test fun preparingDoesNotShowVideoButErrorsDo() {
        for (state in listOf(PlayState.IDLE, PlayState.PREPARING, PlayState.BUFFERING, PlayState.PREPARED)) {
            assertFalse(DetailPlaybackPolicy.revealPlayer(state, failed = false, autoOpen = true))
        }
        assertTrue(DetailPlaybackPolicy.revealPlayer(PlayState.ERROR, failed = false, autoOpen = true))
        assertTrue(DetailPlaybackPolicy.revealPlayer(PlayState.IDLE, failed = true, autoOpen = true))
    }
}
