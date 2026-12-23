package com.github.avbox.osc.util

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.github.avbox.osc.R
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

internal data class UpdateTransfer(
    val info: CatTvUpdater.UpdateInfo,
    val line: Int,
    val route: String,
    val progress: Int = 0,
    val ready: File? = null,
    val failed: Boolean = false,
) {
    val running get() = ready == null && !failed
}

internal class UpdateDownloadService : Service() {
    companion object {
        private const val CHANNEL = "app_updates"
        private const val ACTIVE = 7302
        private const val DONE = 7303
        private val current = MutableStateFlow<UpdateTransfer?>(null)
        val state = current.asStateFlow()

        fun begin(context: Context, info: CatTvUpdater.UpdateInfo, line: Int) {
            if (current.value?.running == true) return
            val route = CatTvUpdater.downloadUrls(info.assetUrl, line != 0, line == 2).first()
            val next = UpdateTransfer(info, line, route)
            current.value = next
            try {
                ContextCompat.startForegroundService(context, Intent(context, UpdateDownloadService::class.java))
            } catch (_: RuntimeException) {
                current.value = next.copy(failed = true)
            }
        }

        fun cancel(context: Context) {
            current.value = null
            context.stopService(Intent(context, UpdateDownloadService::class.java))
        }
    }

    private var task: Job? = null
    private val manager by lazy { getSystemService(NotificationManager::class.java) }

    private fun notice(text: String) = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_settings_update)
        .setContentTitle("CatTV · " + getString(R.string.settings_update))
        .setContentText(text).setOnlyAlertOnce(true)

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val request = current.value
        if (request == null || !request.running) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.settings_update), NotificationManager.IMPORTANCE_LOW))
        manager.cancel(DONE)
        startForeground(ACTIVE, notice(request.info.versionName).setOngoing(true).build())
        task?.cancel()
        task = CoroutineScope(Dispatchers.Main.immediate).launch {
            try {
                val apk = CatTvUpdater.download(applicationContext, request.info, request.line,
                    onRoute = { current.value = request.copy(route = it) }) { percent ->
                    current.value = current.value?.copy(progress = percent)
                    if (percent % 5 == 0) {
                        val text = getString(R.string.settings_update_download_progress, percent)
                        manager.notify(ACTIVE, notice(text).setProgress(100, percent, false).setOngoing(true).build())
                    }
                }
                ensureActive()
                current.value = current.value?.copy(ready = apk)
                val install = PendingIntent.getActivity(this@UpdateDownloadService, DONE,
                    CatTvUpdater.installIntent(applicationContext, apk),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                manager.notify(DONE, notice(getString(R.string.update_ready)).setContentIntent(install)
                    .setAutoCancel(true).build())
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                AppLog.e("UpdateDownload", error)
                current.value = current.value?.copy(failed = true)
                manager.notify(DONE, notice(getString(R.string.update_failed)).build())
            } finally {
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        current.value = current.value?.copy(failed = true)
        stopSelf()
    }

    override fun onDestroy() {
        task?.cancel()
        super.onDestroy()
    }
}
