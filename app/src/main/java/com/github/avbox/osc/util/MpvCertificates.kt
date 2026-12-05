package com.github.avbox.osc.util

import android.content.Context
import java.io.File

object MpvCertificates {
    private val lock = Any()
    fun prepare(context: Context): File = synchronized(lock) {
        val updated = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        val target = File(context.cacheDir, "mpv-ca-$updated.pem")
        if (!target.exists() || target.length() == 0L) {
            val pending = File(context.cacheDir, "mpv-ca-$updated.tmp")
            context.assets.open("mpv/cacert.pem").use { input -> pending.outputStream().use { output -> input.copyTo(output) } }
            check(pending.renameTo(target)) { "MPV certificate cache unavailable" }
        }
        target
    }
}
