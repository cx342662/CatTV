package com.github.avbox.osc.base

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.StrictMode
import android.os.SystemClock

import com.github.catvod.crawler.JsLoader
import com.github.avbox.osc.BuildConfig
import com.github.avbox.osc.boot.BootGuard
import com.github.avbox.osc.data.AppDataManager
import com.github.avbox.osc.io.FileUtils
import com.github.avbox.osc.net.HttpClients
import com.github.avbox.osc.server.ControlManager
import com.github.avbox.osc.util.AppContextHolder
import com.github.avbox.osc.util.ActivityStack
import com.github.avbox.osc.util.EpgUtil
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.LanguageManager
import com.github.avbox.osc.util.Probe
import com.github.avbox.osc.util.VodImages
import com.whl.quickjs.android.QuickJSLoader

import me.jessyan.autosize.AutoSizeConfig
import me.jessyan.autosize.unit.Subunits

class App : Application() {

    override fun registerActivityLifecycleCallbacks(callback: Application.ActivityLifecycleCallbacks) {
        val type = callback.javaClass
        if (isInjectedSearchMonitor(type.name, type.classLoader)) return
        super.registerActivityLifecycleCallbacks(callback)
    }

    override fun attachBaseContext(base: Context) {
        if (com.github.avbox.osc.util.RuntimeProcess.isNode()) {
            super.attachBaseContext(base)
            return
        }
        Probe.step("kvInit") { KV.init(base) }
        super.attachBaseContext(LanguageManager.wrap(base))
    }

    private var bootLastMs = 0L

    private fun bootMark(step: String) {
        if (!BuildConfig.DEBUG) return
        val now = SystemClock.elapsedRealtime()
        AppLog.i("echo-boot $step dt=" + (now - bootLastMs) + "ms")
        bootLastMs = now
    }

    override fun onCreate() {
        super.onCreate()
        if (com.github.avbox.osc.util.RuntimeProcess.isNode()) return
        bootLastMs = SystemClock.elapsedRealtime()
        installStrictMode()
        bootMark("installStrictMode")
        instance = this
        AppContextHolder.install(this)
        if (!com.github.avbox.osc.BuildConfig.BUNDLED_NODE) registerActivityLifecycleCallbacks(com.github.avbox.osc.runtime.node.NodePrompt)
        BootGuard.install()
        bootMark("bootGuard")
        initParams()
        bootMark("initParams")
        Probe.trace("boot:httpClients") { HttpClients.init() }
        bootMark("httpClients")
        Probe.trace("boot:epgUtil") { EpgUtil.init() }
        bootMark("epgUtil")
        Probe.trace("boot:controlManager") { ControlManager.init(this) }
        bootMark("controlManager")
        Probe.trace("boot:appDataManager") { AppDataManager.init() }
        if (com.github.avbox.osc.data.MobileBackup.pending()) {
            runCatching {
                kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
                    com.github.avbox.osc.data.MobileBackup.recover()
                }
            }.onFailure { android.util.Log.e("CatTV", "Pending backup recovery failed") }
        }
        bootMark("appDataManager")
        Probe.trace("boot:autoSize") {
            AutoSizeConfig.getInstance().setCustomFragment(true).unitsManager
                .setSupportDP(false)
                .setSupportSP(false)
                .setSupportSubunits(Subunits.MM)
        }
        bootMark("autoSize")
        Probe.trace("boot:quickJSLoader") { loadQuickJs() }
        bootMark("quickJSLoader")
        Probe.trace("boot:vodImages") { VodImages.init() }
        bootMark("vodImages")
        Thread({
            if (android.os.Build.VERSION.SDK_INT >= 30) runCatching {
                val manager = getSystemService(android.app.ActivityManager::class.java)
                manager.getHistoricalProcessExitReasons(packageName, 0, 5).forEach {
                    AppLog.i("echo-process-exit process=${it.processName} reason=${it.reason} status=${it.status} pssKb=${it.pss} time=${it.timestamp}")
                }
            }
            // Remove only the old in-app copy. Never open the original document.
            runCatching { noBackupFilesDir.resolve("lx-music.json").delete() }
            KV.migrateRatingKey()
            FileUtils.ensureNoMediaMarker()
            Probe.trace("boot:cleanPlayerCache") { FileUtils.cleanPlayerCache() }
        }, "exo-cache-boot").start()
        bootMark("onCreateDone")
    }

    private fun loadQuickJs() {
        val previous = StrictMode.allowThreadDiskReads()
        try {
            QuickJSLoader.init()
        } finally {
            StrictMode.setThreadPolicy(previous)
        }
    }

    private fun initParams() {
        KV.put(KVKeys.PLAYER_IS_LIVE, false)
        if (!KV.contains(KVKeys.PLAY_TYPE)) {
            KV.put(KVKeys.PLAY_TYPE, 2)
        } else {
            val playType = KV.get(KVKeys.PLAY_TYPE, 2)
            if (playType == 0 || playType == 1 || (playType > 2 && playType != 3 && playType != 4 && playType != 13)) {
                KV.put(KVKeys.PLAY_TYPE, 2)
            }
        }
    }

    private fun installStrictMode() {
        if (!BuildConfig.DEBUG) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        StrictMode.setThreadPolicy(
            StrictMode.ThreadPolicy.Builder()
                .detectDiskReads()
                .detectDiskWrites()
                .detectNetwork()
                .penaltyLog()
                .build()
        )
        StrictMode.setVmPolicy(
            StrictMode.VmPolicy.Builder()
                .detectLeakedSqlLiteObjects()
                .detectLeakedClosableObjects()
                .detectActivityLeaks()
                .detectFileUriExposure()
                .penaltyLog()
                .build()
        )
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            com.github.avbox.osc.util.PlaybackPressure.trim()
        }
    }

    override fun onTerminate() {
        super.onTerminate()
        JsLoader.destroy()
    }

    fun getCurrentActivity(): Activity {
        return ActivityStack.getInstance().currentActivity()
    }


    companion object {
        private var instance: App? = null

        var dashData: String? = null

        @JvmStatic
        fun getInstance(): App? {
            return instance
        }
    }
}

// This extension adds its own clickable view to the video surface on every resume.
// Keep the explicit Danmaku.onClick action available through the player menu.
internal fun isInjectedSearchMonitor(name: String, loader: ClassLoader?): Boolean {
    if (name != "com.github.catvod.spider.Init\$1" || loader == null) return false
    return runCatching {
        val button = Class.forName("com.github.catvod.spider.DanmakuSearchButton", false, loader)
        button.classLoader === loader && button.getDeclaredMethod("startMonitoring").returnType == Void.TYPE
    }.getOrDefault(false)
}
