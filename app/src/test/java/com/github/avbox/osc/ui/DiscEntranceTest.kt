package com.github.avbox.osc.ui

import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.player.core.PlayState
import com.github.avbox.osc.player.state.PlayerUiState
import com.github.avbox.osc.testing.TestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = TestApplication::class)
class DiscEntranceTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()
    private var visible by mutableStateOf(true)
    private var landscape by mutableStateOf(false)
    private var settled by mutableStateOf(false)
    private var ready by mutableStateOf(false)
    private val plays = mutableListOf<Int>()
    private val finishes = mutableListOf<Int>()
    private var renderedOrientation = Configuration.ORIENTATION_UNDEFINED
    private var progress: () -> Float = { Float.NaN }

    private fun install(accepted: Boolean = true) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            if (visible) {
                val config = Configuration(LocalConfiguration.current).apply {
                    orientation = if (landscape) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
                    screenWidthDp = if (landscape) 800 else 360
                    screenHeightDp = if (landscape) 360 else 800
                }
                CompositionLocalProvider(LocalConfiguration provides config) {
                    val orientation = LocalConfiguration.current.orientation
                    DiscEntrance(
                        durationMs = 1000,
                        settled = settled,
                        ready = ready,
                        onPlay = {
                            plays.add(orientation)
                            accepted
                        },
                        onFinished = { finishes.add(orientation) },
                    ) { current, _ ->
                        SideEffect {
                            progress = current
                            renderedOrientation = orientation
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun advance(ms: Long, update: (() -> Unit)? = null) {
        if (update != null) compose.runOnIdle { Snapshot.withMutableSnapshot { update() } }
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    private fun assertCalls(starts: Int, ends: Int) {
        compose.runOnIdle {
            assertEquals(starts, plays.size)
            assertEquals(ends, finishes.size)
        }
    }

    @Test fun contractsBeforePlayAndWaitsForBothSignalsAcrossRotation() {
        install()
        assertCalls(0, 0)
        advance(256)
        assertCalls(0, 0)
        compose.runOnIdle { assertTrue(progress() > 0f && progress() < 0.3f) }
        advance(144)
        assertCalls(1, 0)
        compose.runOnIdle { assertEquals(0.3f, progress(), 0.001f) }
        advance(400) {
            landscape = true
            ready = true
        }
        assertCalls(1, 0)
        compose.runOnIdle {
            assertEquals(Configuration.ORIENTATION_LANDSCAPE, renderedOrientation)
            assertEquals(0.3f, progress(), 0.001f)
        }
        advance(400) {
            landscape = false
            ready = false
            settled = true
        }
        assertCalls(1, 0)
        compose.runOnIdle {
            assertEquals(Configuration.ORIENTATION_PORTRAIT, renderedOrientation)
            assertEquals(0.3f, progress(), 0.001f)
        }
        advance(320) { ready = true }
        assertCalls(1, 0)
        compose.runOnIdle { assertTrue(progress() > 0.3f && progress() < 1f) }
        advance(560) { landscape = true }
        assertCalls(1, 1)
        advance(2000) { landscape = false }
        assertCalls(1, 1)
    }

    @Test fun previousPauseCannotCancelReplayButAnotherPauseCan() {
        val player = PlayerUiState().apply { updatePlayState(PlayState.PAUSED) }
        var interrupted = true
        compose.setContent {
            val blocked = discInterrupted(player)
            SideEffect { interrupted = blocked }
        }
        compose.runOnIdle {
            assertEquals(false, interrupted)
            player.updatePlayState(PlayState.PREPARING)
        }
        compose.runOnIdle {
            assertEquals(false, interrupted)
            player.updatePlayState(PlayState.PAUSED)
        }
        compose.runOnIdle { assertEquals(true, interrupted) }
    }

    @Test fun alreadyReadyStillWaitsForContractionAndRunsTheReveal() {
        ready = true
        settled = true
        install()
        advance(256)
        assertCalls(0, 0)
        advance(624)
        assertCalls(1, 0)
        advance(320)
        assertCalls(1, 1)
    }

    @Test fun timeoutRevealsOnceAndLateReadinessCannotReplay() {
        install()
        advance(1600)
        assertCalls(1, 0)
        compose.runOnIdle { assertEquals(0.3f, progress(), 0.001f) }
        advance(560)
        assertCalls(1, 0)
        compose.runOnIdle { assertTrue(progress() > 0.3f && progress() < 1f) }
        advance(640)
        assertCalls(1, 1)
        advance(2000) {
            ready = true
            settled = true
        }
        assertCalls(1, 1)
    }

    @Test fun rejectedPlayEndsWithoutWaitingOrRetrying() {
        install(accepted = false)
        advance(400)
        assertCalls(1, 1)
        advance(3000) { landscape = true }
        assertCalls(1, 1)
    }

    @Test fun dismissalBeforeContractionCannotStartPlayback() {
        install()
        advance(144)
        advance(3000) { visible = false }
        assertCalls(0, 0)
    }

    @Test fun dismissalWhileWaitingCancelsTimeoutAndFinish() {
        install()
        advance(400)
        assertCalls(1, 0)
        advance(3000) { visible = false }
        assertCalls(1, 0)
    }
}
