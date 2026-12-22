package com.github.avbox.osc.ui.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.R
import com.github.avbox.osc.player.SkipLookup
import com.github.avbox.osc.player.SkipPlan
import com.github.avbox.osc.player.SkipSegment
import com.github.avbox.osc.player.SkipSegmentKind
import com.github.avbox.osc.player.core.PlayState
import com.github.avbox.osc.player.state.PlayerUiState
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.ComposeTestActivity
import com.github.avbox.osc.util.SmartSkipSettings
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = TestApplication::class)
class PlayerSkipOverlayTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()
    private val state = PlayerUiState().apply {
        updateDuration(100_000)
        updatePosition(5000)
        updatePlayState(PlayState.PLAYING)
    }
    private val data = SkipLookup.Found(listOf(
        SkipSegment(SkipSegmentKind.INTRO, 0, 10_000),
        SkipSegment(SkipSegmentKind.OUTRO, 90_000, 100_000),
    ))
    private val inline = mutableStateOf(true)
    private val visible = mutableStateOf(true)
    private val episode = mutableStateOf(1)
    private val config = mutableStateOf(SmartSkipSettings.Config())
    private val seeks = mutableListOf<Long>()
    private var undo: ((Long) -> Boolean)? = null
    private var requests = 0
    private var preparations = 0

    private fun display(load: suspend (Int) -> SkipLookup = { data }) {
        compose.setContent {
            val ep = episode.value
            MaterialTheme {
                Box(Modifier.size(320.dp, if (inline.value) 180.dp else 340.dp)) {
                    key(ep) {
                        PlayerSkipOverlay(
                            state, config.value, inline.value, visible.value, ep,
                            prepare = {
                                preparations++
                                SkipPlan { _, _ -> requests++; load(ep) }
                            },
                            seek = { seeks.add(it.endMs) },
                            undo = undo,
                            modifier = Modifier.align(Alignment.BottomEnd),
                        )
                    }
                }
            }
        }
    }

    private fun text(id: Int) = compose.onNodeWithText(compose.activity.getString(id))

    @Test fun matchingCanStartBeforeDurationWithoutSeekingOrRefetchingOnRotation() {
        state.updateDuration(0)
        display()
        compose.runOnIdle {
            assertEquals(1, preparations)
            assertEquals(0, requests)
            assertTrue(seeks.isEmpty())
            inline.value = false
            state.updateDuration(100_000)
        }
        text(R.string.player_skip_intro).assertIsDisplayed()
        assertEquals(1, preparations)
        assertEquals(1, requests)
    }

    @Test fun playerOffersToReenableDisabledTitleLookupWhenEpisodeMetadataIsMissing() {
        config.value = config.value.copy(tvmaze = false)
        val lookup = mutableStateOf<SkipLookup?>(null)
        compose.setContent {
            MaterialTheme {
                androidx.compose.foundation.layout.Column {
                    SkipMatchStatus(lookup.value, config.value) {
                        config.value = config.value.copy(tvmaze = true)
                        lookup.value = SkipLookup.Loading
                    }
                }
            }
        }
        text(R.string.skip_waiting).assertIsDisplayed()
        compose.runOnIdle { lookup.value = SkipLookup.TitleSearchAvailable }
        text(R.string.skip_metadata_help).assertIsDisplayed()
        text(R.string.skip_maze_enable).assertIsDisplayed().performClick()
        text(R.string.skip_query_loading).assertIsDisplayed()
        text(R.string.skip_maze_enable).assertDoesNotExist()
        compose.runOnIdle { lookup.value = SkipLookup.NoData }
        text(R.string.skip_query_empty).assertIsDisplayed()
        compose.runOnIdle { lookup.value = SkipLookup.Failed }
        text(R.string.skip_query_failed).assertIsDisplayed()
    }

    @Test fun inlineToFullscreenKeepsQueryAndBothPrompts() {
        display()
        text(R.string.player_skip_intro).assertIsDisplayed()
        compose.runOnIdle { visible.value = false }
        text(R.string.player_skip_intro).assertDoesNotExist()
        compose.runOnIdle { inline.value = false; visible.value = true }
        text(R.string.player_skip_intro).assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(1, requests)
            assertEquals(listOf(10_000L), seeks)
            assertEquals(listOf(0f to .1f, .9f to 1f), state.skipMarkers)
            state.updatePosition(90_000)
        }
        text(R.string.player_skip_outro).assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(listOf(10_000L, 100_000L), seeks) }
    }

    @Test fun autoSkipShowsFeedbackOnceAndDoesNotRepeatOnWindowChange() {
        config.value = config.value.copy(autoIntro = true, autoOutro = true)
        display()
        text(R.string.skip_auto_intro_done).assertIsDisplayed()
        compose.runOnIdle { inline.value = false }
        compose.mainClock.advanceTimeBy(2000)
        text(R.string.skip_auto_intro_done).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(listOf(10_000L), seeks)
            config.value = config.value.copy(prompts = false)
            state.updatePosition(95_000)
        }
        text(R.string.skip_auto_outro_done).assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf(10_000L, 100_000L), seeks) }
    }

    @Test fun lateResponseUsesTheCurrentWindowAndPlaybackPosition() {
        val result = CompletableDeferred<SkipLookup>()
        display { result.await() }
        compose.runOnIdle {
            assertEquals(SkipLookup.Loading, state.skipLookup)
            inline.value = false
            state.updatePosition(94_000)
        }
        compose.runOnIdle { result.complete(data) }
        text(R.string.player_skip_intro).assertDoesNotExist()
        text(R.string.player_skip_outro).assertIsDisplayed()
        assertEquals(1, requests)
    }

    @Test fun undoReturnsToPreviousPositionOnceWithoutSkippingAgain() {
        undo = { pos -> state.updatePosition(pos.toInt()); seeks.add(pos) }
        config.value = config.value.copy(autoIntro = true, prompts = true)
        display()
        compose.runOnIdle {
            assertEquals(listOf(10_000L), seeks)
            state.updatePosition(11_000)
            inline.value = false
        }
        text(R.string.skip_undo).assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(listOf(10_000L, 5000L), seeks) }
        text(R.string.skip_undo).assertDoesNotExist()
        compose.runOnIdle { episode.value = 2 }
        text(R.string.skip_undo).assertIsDisplayed()
        compose.mainClock.advanceTimeBy(5100)
        text(R.string.skip_undo).assertDoesNotExist()
    }

    @Test fun staleResponseCannotSkipAnotherEpisode() {
        val old = CompletableDeferred<SkipLookup>()
        config.value = config.value.copy(autoIntro = true)
        display { if (it == 1) old.await() else SkipLookup.NoData }
        compose.runOnIdle { episode.value = 2 }
        compose.runOnIdle { old.complete(data) }
        compose.runOnIdle {
            assertEquals(2, requests)
            assertEquals(SkipLookup.NoData, state.skipLookup)
            assertTrue(state.skipMarkers.isEmpty())
            assertTrue(seeks.isEmpty())
        }
    }

    @Test fun promptRespectsLockDismissalAndDisabledSegments() {
        display()
        compose.runOnIdle { state.updateLocked(true) }
        text(R.string.player_skip_intro).assertDoesNotExist()
        compose.runOnIdle { state.updateLocked(false) }
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.player_skip_dismiss)).performClick()
        compose.runOnIdle { inline.value = false }
        text(R.string.player_skip_intro).assertDoesNotExist()
        compose.runOnIdle { config.value = config.value.copy(outro = false); state.updatePosition(92_000) }
        text(R.string.player_skip_outro).assertDoesNotExist()
        compose.runOnIdle { episode.value = 2; state.updatePosition(5000) }
        text(R.string.player_skip_intro).assertIsDisplayed()
        assertTrue(seeks.isEmpty())
    }
}
