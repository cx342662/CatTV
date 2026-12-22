package com.github.avbox.osc.player

import android.os.Looper
import com.github.avbox.osc.player.engine.PlayerEngine
import com.github.avbox.osc.player.state.PlayerUiState
import com.github.avbox.osc.testing.TestApplication
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestApplication::class)
class PlaybackSpeedTest {
    private fun config(rate: Double) = JSONObject().put("sp", rate)

    @Test fun engineReportsTheMedia3RateAfterItChangesIndependently() {
        val engine = PlayerEngine(RuntimeEnvironment.getApplication())
        try {
            val exo = requireNotNull(engine.player)
            engine.setSpeed(1.25f)
            assertEquals(1.25f, exo.playbackParameters.speed, 0f)
            exo.setPlaybackSpeed(1f)
            assertEquals(1f, engine.speed, 0f)
        } finally {
            engine.release()
        }
    }

    @Test fun newControllerAndSlowSourceRestoreTheSavedRateEvenAfterTheOldDeadline() {
        val cfg = JSONObject(config(1.75).toString())
        val ui = PlayerUiState()
        PlaybackSpeed.sync(cfg, ui, null)
        assertEquals(1.75f, ui.playbackSpeed, 0f)
        val player = ExoPlayer(RuntimeEnvironment.getApplication())
        player.stateMachine.onPrepareRequested()
        PlaybackSpeed.start(cfg, player)
        assertEquals(1.75f, player.speed, 0f)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(12))
        player.setSpeed(1f)
        player.stateMachine.onPrepared()
        PlaybackSpeed.sync(cfg, ui, player)
        assertEquals(1.75f, player.speed, 0f)
        assertEquals(player.speed, ui.playbackSpeed, 0f)
        assertEquals("1.75x", PlaybackSpeed.labels[PlaybackSpeed.choices.indexOf(ui.playbackSpeed)])
    }

    @Test fun selectionDuringLoadingAndReattachmentApplyTheLatestRate() {
        val player = ExoPlayer(RuntimeEnvironment.getApplication())
        val ui = PlayerUiState()
        player.stateMachine.onPrepareRequested()
        PlaybackSpeed.start(config(2.0), player)
        val changed = config(1.25)
        PlaybackSpeed.sync(changed, ui, player)
        assertEquals(1.25f, ui.playbackSpeed, 0f)
        player.stateMachine.onRenderingStart()
        PlaybackSpeed.sync(changed, ui, player)
        assertEquals(1.25f, player.speed, 0f)
        val next = PlayerUiState()
        PlaybackSpeed.sync(changed, next, player)
        assertEquals(player.speed, next.playbackSpeed, 0f)
        PlaybackSpeed.sync(JSONObject(), next, player)
        assertEquals(1f, player.speed, 0f)
        assertEquals(1f, next.playbackSpeed, 0f)
    }

    @Test fun resumingFromBufferingDoesNotCancelOrPersistTemporaryBoost() {
        val player = ExoPlayer(RuntimeEnvironment.getApplication())
        val ui = PlayerUiState()
        val cfg = config(1.5)
        player.stateMachine.onRenderingStart()
        PlaybackSpeed.sync(cfg, ui, player)
        ui.updateSpeedBoostVisible(true)
        player.setSpeed(3f)
        player.stateMachine.onBufferingStart()
        player.stateMachine.onBufferingEnd(true)
        PlaybackSpeed.sync(cfg, ui, player)
        assertEquals(3f, player.speed, 0f)
        assertEquals(1.5f, ui.playbackSpeed, 0f)
        assertEquals(1.5, cfg.getDouble("sp"), 0.0)
        ui.updateSpeedBoostVisible(false)
        PlaybackSpeed.sync(cfg, ui, player)
        assertEquals(1.5f, player.speed, 0f)
    }

    @Test fun bothKernelsAcceptEveryMenuRateAndClearItForAnotherTitle() {
        val context = RuntimeEnvironment.getApplication()
        for (player in listOf(ExoPlayer(context), MpvPlayer(context))) {
            for (rate in PlaybackSpeed.choices) {
                PlaybackSpeed.start(config(rate.toDouble()), player)
                assertEquals(rate, player.speed, 0f)
            }
            PlaybackSpeed.start(null, player)
            assertEquals(1f, player.speed, 0f)
        }
    }

    @Test fun invalidOldRatesFallBackToTheNormalMenuEntry() {
        val ui = PlayerUiState()
        val player = ExoPlayer(RuntimeEnvironment.getApplication())
        player.stateMachine.onRenderingStart()
        for (value in listOf(0, -2, 99, "invalid", "NaN", "Infinity")) {
            player.setSpeed(1.5f)
            PlaybackSpeed.sync(JSONObject().put("sp", value), ui, player)
            assertEquals(1f, player.speed, 0f)
            assertEquals("1.0x", PlaybackSpeed.labels[PlaybackSpeed.choices.indexOf(ui.playbackSpeed)])
        }
    }
}
