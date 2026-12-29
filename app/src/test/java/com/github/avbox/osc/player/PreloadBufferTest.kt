package com.github.avbox.osc.player

import android.os.Handler
import android.os.Looper
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class PreloadBufferTest {
    private val handler = Handler(Looper.getMainLooper())
    private val main = shadowOf(Looper.getMainLooper())

    @Test fun thinningBufferStopsWorkBeforeRebuffering() {
        var bufferedMs = 9000L
        var stopped = 0
        PreloadCoordinator.watchPreload(handler, active = { true }, canContinue = {
            PreloadCachePolicy.ready(3600000, 3550000, bufferedMs, 1f)
        }, interrupt = { stopped++ })
        main.idleFor(Duration.ofSeconds(1))
        assertEquals(0, stopped)
        bufferedMs = 4500L
        main.idleFor(Duration.ofSeconds(1))
        assertEquals(1, stopped)
        main.idleFor(Duration.ofSeconds(5))
        assertEquals(1, stopped)
    }

    @Test fun completedOrInvalidatedWorkDoesNotInterruptNextEpisode() {
        var checks = 0
        var stopped = 0
        var active = true
        PreloadCoordinator.watchPreload(handler, active = { active }, canContinue = { checks++; true }, interrupt = { stopped++ })
        main.idleFor(Duration.ofSeconds(1))
        active = false
        main.idleFor(Duration.ofSeconds(2))
        active = true
        main.idleFor(Duration.ofSeconds(2))
        assertEquals(1, checks)
        PreloadCoordinator.watchPreload(handler, active = { true }, canContinue = { false }, interrupt = { stopped++ })
        handler.removeCallbacksAndMessages(null)
        main.idleFor(Duration.ofSeconds(2))
        assertEquals(0, stopped)
    }
}
