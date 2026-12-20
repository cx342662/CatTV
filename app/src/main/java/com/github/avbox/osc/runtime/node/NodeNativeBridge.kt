package com.github.avbox.osc.runtime.node

import android.content.Context
import com.github.avbox.osc.BuildConfig
import java.io.RandomAccessFile
import java.nio.channels.FileLock

internal object NodeNativeBridge {
    private var usage: RandomAccessFile? = null
    private var lease: FileLock? = null

    @Synchronized
    fun load(context: Context) {
        check(android.os.Process.is64Bit() && "arm64-v8a" in android.os.Build.SUPPORTED_64_BIT_ABIS) {
            "此运行组件仅适用于 ARM64 进程"
        }
        if (lease?.isValid == true) return
        if (BuildConfig.BUNDLED_NODE) {
            System.loadLibrary("node")
            System.loadLibrary("cattv_node")
        } else {
            val lock = NodePackage.lock(context)
            try {
                val held = lock.channel.lock(0L, Long.MAX_VALUE, true)
                val library = NodePackage.checked(context)
                System.loadLibrary("c++_shared")
                System.load(library.absolutePath)
                System.loadLibrary("cattv_node")
                usage = lock
                lease = held
            } catch (failure: Throwable) {
                // A failed digest check or native link must not block repair/uninstall.
                lock.close()
                throw failure
            }
        }
    }

    @JvmStatic
    external fun start(arguments: Array<String>, directory: String): Int
}
