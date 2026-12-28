package com.github.avbox.osc.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.player.core.PlayState
import com.github.avbox.osc.testing.TestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = TestApplication::class)
class RatingDurationTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()

    @Test fun badgeMirrorsToTheLeftOnlyWhenTheRightCornerIsOccupied() {
        val occupied = mutableStateOf(false)
        compose.setContent {
            PlaybackRatingOverlay(1, PlayState.PLAYING, 1, controls = false,
                permanent = true, avoidRight = occupied.value)
        }
        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        fun bounds() = compose.onNodeWithContentDescription("保護級").fetchSemanticsNode().boundsInRoot
        val right = bounds()
        assertTrue(right.left > screen.center.x && right.top > screen.center.y)
        compose.runOnIdle { occupied.value = true }
        val left = bounds()
        assertTrue(left.right < screen.center.x)
        assertEquals(right.size, left.size)
        assertEquals(right.bottom, left.bottom, 1f)
        assertEquals(screen.right - right.right, left.left - screen.left, 1f)
        compose.runOnIdle { occupied.value = false }
        assertEquals(right, bounds())
    }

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
