package com.github.avbox.osc.runtime.node

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.Binder
import android.os.Process
import android.util.Log
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

class NodeService : Service() {
    internal companion object {
        const val HOST_COMMENTS = "host_comments"

        fun arguments(bootstrap: File, script: File, port: Int, hostComments: Boolean): Array<String> =
            arrayOf("node", bootstrap.absolutePath, script.absolutePath, port.toString()).let {
                if (hostComments) it + "--host-comments" else it
            }
    }

    private val started = AtomicBoolean()

    override fun onBind(intent: Intent?): IBinder {
        onStartCommand(intent, 0, 0)
        return Binder()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val directory = File(filesDir, "catnode")
        val script = intent?.getStringExtra("script")?.let { File(it) }
        val port = intent?.getIntExtra("port", 0) ?: 0
        val hostComments = intent?.getBooleanExtra(HOST_COMMENTS, false) == true
        val local = script != null && NodeScriptStore.isLocalEntry(directory, script)
        if (script == null || (!local && script.parentFile?.canonicalFile != directory.canonicalFile) ||
            !script.isFile || port !in 1024..65535
        ) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (started.compareAndSet(false, true)) {
            Thread({
                try {
                    NodeNativeBridge.load(this@NodeService)
                    val bootstrap = File(directory, "bootstrap.cjs")
                    assets.open("node/bootstrap.cjs").use { input -> bootstrap.outputStream().use { input.copyTo(it) } }
                    val workingDir = if (local) requireNotNull(script.parentFile) else directory
                    val exit = NodeNativeBridge.start(arguments(bootstrap, script, port, hostComments), workingDir.absolutePath)
                    Log.e("CatNode", "Runtime exited: $exit")
                } catch (error: Throwable) {
                    Log.e("CatNode", "Runtime failed", error)
                } finally {
                    stopSelf()
                }
            }, "catnode-runtime").start()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        Process.killProcess(Process.myPid())
    }
}
