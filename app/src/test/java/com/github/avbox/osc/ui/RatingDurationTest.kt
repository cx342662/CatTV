package com.github.avbox.osc.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.player.core.PlayState
import com.github.avbox.osc.testing.TestApplication
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = TestApplication::class)
class RatingDurationTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()
    @Test fun fadeAndKeep() {
        val controls = mutableStateOf(false)
        val episode = mutableStateOf(1)
        val always = mutableStateOf(false)
        val state = mutableStateOf(PlayState.PREPARING)
        compose.setContent { PlaybackRatingOverlay(episode.value,state.value,1,controls.value,always.value) }
        fun badge() = compose.onNodeWithContentDescription("保護級")
        badge().assertDoesNotExist()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { state.value = PlayState.PLAYING; androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeBy(9800)
        badge().assertExists()
        compose.mainClock.advanceTimeBy(1000)
        badge().assertDoesNotExist()
        compose.runOnIdle { episode.value = 2; androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeBy(100)
        badge().assertExists()
        compose.runOnIdle { always.value = true; androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeBy(12000)
        badge().assertExists()
        val before = badge().fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { controls.value = true; androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeBy(100)
        badge().assertDoesNotExist()
        compose.runOnIdle { controls.value = false; androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeBy(100)
        check(badge().fetchSemanticsNode().boundsInRoot == before)

    }
}
