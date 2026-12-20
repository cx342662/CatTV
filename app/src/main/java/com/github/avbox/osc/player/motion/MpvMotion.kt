package com.github.avbox.osc.player.motion

import android.content.Context
import com.github.avbox.osc.util.AppLog
import dev.jdtech.mpv.MPVLib
import kotlinx.coroutines.*

/** One opt-in attempt per VOD load. The MPV graph owns its output PTS and audio clock. */
internal class MpvMotion(private val context: Context, private val player: MPVLib) {
    private var attached = false
    private var monitor: Job? = null

    fun start(scope: CoroutineScope) {
        val mode = MotionProbe.selected(context)
        if (mode == 0 || !MotionProbe.eligible(context)) return
        monitor = scope.launch {
            try {
                // Give the demuxer and video output a chance to publish the decoded format.
                delay(750)
                if (MotionProbe.limited(context) || player.getPropertyDouble("speed") != 1.0 ||
                    (player.getPropertyDouble("duration") ?: 0.0) <= 0.0 ||
                    player.getPropertyBoolean("seekable") != true) return@launch
                val w = player.getPropertyInt("video-params/w") ?: return@launch
                val h = player.getPropertyInt("video-params/h") ?: return@launch
                val input = player.getPropertyDouble("container-fps") ?: return@launch
                if (!compatible() || player.getPropertyString("hwdec-current") == "mediacodec") return@launch
                val plan = MotionPlan.choose(MotionProbe.levels(context), mode, input, w, h,
                    MotionProbe.refresh(context)) ?: return@launch
                attached = true
                player.command(arrayOf("vf", "add", plan.filter()))
                AppLog.i("MPV MCI requested $input -> " + plan.fps + " at " + plan.width + "x" + plan.height)
                val guard = MotionGuard()
                var unconfirmed = 0
                while (isActive) {
                    delay(1000)
                    if (MotionProbe.limited(context) || MotionProbe.refresh(context) + .5f < plan.fps ||
                        player.getPropertyDouble("speed") != 1.0) break
                    if (player.getPropertyBoolean("pause") == true ||
                        player.getPropertyBoolean("paused-for-cache") == true ||
                        player.getPropertyBoolean("seeking") == true) {
                        guard.reset()
                        continue
                    }
                    if (!compatible() || player.getPropertyInt("video-params/w") != w ||
                        player.getPropertyInt("video-params/h") != h) break
                    val fps = player.getPropertyDouble("estimated-vf-fps")
                    val time = player.getPropertyDouble("time-pos")
                    if (fps == null || !fps.isFinite() || fps <= 0 || time == null) {
                        if (++unconfirmed >= 5) break
                    } else unconfirmed = 0
                    if (time != null && guard.stop(time,player.getPropertyInt("frame-drop-count"),
                            player.getPropertyDouble("avsync"), fps, plan.fps)) break
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: RuntimeException) {
                AppLog.i("MPV MCI unavailable " + e.javaClass.simpleName)
            } finally {
                remove()
            }
        }
    }

    private fun compatible(): Boolean {
        val pixel = player.getPropertyString("video-params/pixelformat")
        val gamma = player.getPropertyString("video-params/gamma")
        val primaries = player.getPropertyString("video-params/primaries")
        return (pixel == "yuv420p" || pixel == "nv12") &&
            gamma in setOf("bt.1886","bt.709","srgb","gamma2.2","gamma2.4") &&
            primaries in setOf("bt.709","bt.601-525","bt.601-625")
    }

    private fun remove() {
        if (!attached) return
        attached = false
        try {
            player.command(arrayOf("vf","remove","@catmotion"))
            AppLog.i("MPV MCI reverted to original cadence")
        } catch (_: RuntimeException) {
            AppLog.i("MPV MCI graph already closed")
        }
    }

    fun close() {
        monitor?.cancel()
        monitor = null
        remove()
    }
}
