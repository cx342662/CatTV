package com.github.avbox.osc.player

import com.github.avbox.osc.player.core.KernelPlayer
import com.github.avbox.osc.player.state.PlayerUiState
import org.json.JSONObject

/** Only explicit per-title choices are persisted. A gesture boost belongs to the current playback. */
internal object PlaybackSpeed {
    val choices = listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 3f)
    val labels = choices.map { "${it}x" }

    private fun saved(cfg: JSONObject?): Float {
        val rate = cfg?.optDouble("sp", 1.0)?.toFloat()
        return rate?.takeIf { it in choices } ?: 1f
    }

    // Both built-in kernels accept a pending rate before their first frame, including headless starts.
    fun start(cfg: JSONObject?, kernel: KernelPlayer?) {
        val rate = saved(cfg)
        if (kernel != null && kernel.speed != rate) kernel.setSpeed(rate)
    }

    fun sync(cfg: JSONObject, ui: PlayerUiState, kernel: KernelPlayer?) {
        val rate = saved(cfg)
        ui.updatePlaybackSpeed(rate)
        if (kernel != null && kernel.playState.isInPlaybackState && !ui.speedBoostVisible && kernel.speed != rate) {
            kernel.setSpeed(rate)
        }
    }
}
