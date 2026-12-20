package com.github.avbox.osc.player.motion

import android.app.ActivityManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.PowerManager
import android.view.Display
import androidx.annotation.Keep
import com.github.avbox.osc.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@Keep
internal object MotionProbe {
    private external fun measure(width: Int, height: Int, target: Int): Int
    private val lock = Mutex()
    fun eligible(context: Context): Boolean {
        if (!BuildConfig.MOTION_EXPERIMENT || Build.VERSION.SDK_INT < 29 ||
            !android.os.Process.is64Bit() || Runtime.getRuntime().availableProcessors() < 4) return false
        val memory = context.getSystemService(ActivityManager::class.java) ?: return false
        return !memory.isLowRamDevice && memory.memoryClass >= 192
    }

    fun refresh(context: Context) = context.getSystemService(DisplayManager::class.java)
        ?.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate ?: 0f

    fun limited(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 29) return true
        val power = context.getSystemService(PowerManager::class.java) ?: return true
        return power.isPowerSaveMode || power.currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE
    }

    private fun prefs(context: Context) = context.getSharedPreferences("motion_test", Context.MODE_PRIVATE)
    private val revision get() = "mci1-" + BuildConfig.VERSION_CODE + "-" + Build.FINGERPRINT

    fun levels(context: Context): MotionLevels {
        val prefs = prefs(context)
        if (prefs.getString("tested", null) != revision) return MotionLevels(0,0)
        val hz = refresh(context)
        return MotionLevels(if (hz >= 47.5f) prefs.getInt("48", 0) else 0,
            if (hz >= 59.5f) prefs.getInt("60", 0) else 0)
    }

    fun selected(context: Context) = prefs(context).getInt("mode", 0)
    fun select(context: Context, value: Int) {
        prefs(context).edit().putInt("mode",value).apply()
    }

    suspend fun test(context: Context): MotionLevels = withContext(Dispatchers.Default) {
        lock.withLock {
            prefs(context).edit().clear().apply()
            if (!eligible(context) || limited(context)) return@withLock MotionLevels(0, 0)
            val hz = refresh(context)
            try {
                System.loadLibrary("cattv_motion")
                suspend fun qualify(fps: Int): Int {
                    if (hz + .5f < fps) return 0
                    var result = 0
                    for (h in listOf(360, 540)) {
                        currentCoroutineContext().ensureActive()
                        if (limited(context)) return 0
                        if (!MotionLevels.qualified(measure(h * 16 / 9, h, fps))) break
                        result = h
                    }
                    return result
                }
                val a = qualify(48)
                val b = qualify(60)
                currentCoroutineContext().ensureActive()
                if (limited(context)) return@withLock MotionLevels(0, 0)
                prefs(context).edit().putInt("48",a).putInt("60",b).putString("tested",revision).apply()
                levels(context)
            } catch (_: LinkageError) {
                MotionLevels(0,0)
            }
        }
    }
}
