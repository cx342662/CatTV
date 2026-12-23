package com.github.avbox.osc.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.player.core.PlayState
import com.github.avbox.osc.player.state.OpeningStyle
import com.github.avbox.osc.player.state.PlayerUiState
import com.github.avbox.osc.testing.TestApplication
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h640dp-xhdpi", application = TestApplication::class)
class OpeningInterruptionTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()
    private val request = mutableIntStateOf(1)
    private val visible = mutableStateOf(true)
    private val player = PlayerUiState()

    private fun install() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Box(Modifier.fillMaxSize()) {
                FilmEntrance(remember { DetailEntryPreview(null) }, request.intValue, player,
                    visible = visible.value, settled = true, title = "Episode " + request.intValue,
                    picture = "", style = OpeningStyle.Cat.id)
            }
        }
        advance()
    }

    private fun advance(ms: Long = 80) {
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    private fun play(state: PlayState) {
        compose.runOnIdle { player.updatePlayState(state) }
        advance()
    }

    @Test fun timeoutCannotPutCoverBackOverPlayingVideo() {
        install()
        play(PlayState.PREPARING)
        compose.onNodeWithText("Episode 1").assertIsDisplayed()
        advance(9200)
        compose.onNodeWithText("Episode 1").assertDoesNotExist()
        play(PlayState.PLAYING)
        compose.onNodeWithText("Episode 1").assertDoesNotExist()
    }

    @Test fun failureAfterPreparationMustNotMaskAnAutomaticRecovery() {
        install()
        play(PlayState.PREPARING)
        play(PlayState.ERROR)
        compose.onNodeWithText("Episode 1").assertDoesNotExist()
        play(PlayState.PLAYING)
        compose.onNodeWithText("Episode 1").assertDoesNotExist()
    }

    @Test fun openingInterruptedByPauseDoesNotCoverResume() {
        install()
        play(PlayState.PLAYING)
        compose.onNodeWithText("Episode 1").assertIsDisplayed()
        play(PlayState.PAUSED)
        compose.onNodeWithText("Episode 1").assertDoesNotExist()
        play(PlayState.PLAYING)
        compose.onNodeWithText("Episode 1").assertDoesNotExist()
    }

    @Test fun switchingToPictureInPictureDuringRevealDiscardsRemainingAnimation() {
        install()
        play(PlayState.BUFFERED)
        compose.runOnIdle { visible.value = false }
        advance()
        compose.onNodeWithText("Episode 1").assertDoesNotExist()
        compose.runOnIdle { visible.value = true }
        advance()
        compose.onNodeWithText("Episode 1").assertDoesNotExist()
    }

    @Test fun quickSwitchToNewRequestWhilePreviousIsPausedStillRevealsNewEpisode() {
        install()
        play(PlayState.PLAYING)
        play(PlayState.PAUSED)
        compose.runOnIdle { request.intValue++ }
        advance()
        play(PlayState.PREPARING)
        compose.onNodeWithText("Episode 1").assertDoesNotExist()
        compose.onNodeWithText("Episode 2").assertIsDisplayed()
        play(PlayState.PLAYING)
        advance(980)
        compose.onNodeWithText("Episode 2").assertDoesNotExist()
    }
}
