package com.github.avbox.osc.util

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.github.avbox.osc.BuildConfig
import com.github.avbox.osc.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

internal class UpdateChecks(context: Context) {
    companion object {
        const val OPEN = "com.github.avbox.osc.action.OPEN_UPDATE"
        private const val ID = 740242
        private const val DAY = 86400000L
        private const val CHANNEL = "app_updates"
        private val lock = Mutex()
    }

    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("mobile_updates", Context.MODE_PRIVATE)
    private val notices get() = app.getSystemService(NotificationManager::class.java)
    val automatic get() = prefs.getBoolean("auto", false)
    val preview get() = prefs.getBoolean("preview", app.packageName == CatTvUpdater.TEST_PACKAGE)
    private val feed get() = "${app.packageName}/${BuildConfig.VERSION_CODE}/$preview"

    fun needsChangelog() = prefs.getInt("changelog_seen", -1) != BuildConfig.VERSION_CODE

    fun markChangelogSeen() {
        prefs.edit().putInt("changelog_seen", BuildConfig.VERSION_CODE).apply()
    }

    fun pendingOffer() = if (automatic) cached()?.takeUnless {
        prefs.getString("last_prompt", null) == it.assetUrl
    } else null

    fun markOffered(info: CatTvUpdater.UpdateInfo) {
        prefs.edit().putString("last_prompt", info.assetUrl).apply()
    }

    fun setChannel(includePreview: Boolean) {
        if (preview == includePreview) return
        if (UpdateDownloadService.state.value?.running == false) UpdateDownloadService.cancel(app)
        prefs.edit().putBoolean("preview", includePreview)
            .remove("last_success").remove("available").remove("last_feed").apply()
        notices.cancel(ID)
    }

    fun setAutomatic(enabled: Boolean): Boolean {
        prefs.edit().putBoolean("auto", enabled).apply()
        if (!enabled) notices.cancel(ID)
        if (schedule()) return true
        prefs.edit().putBoolean("auto", false).apply()
        return false
    }

    fun schedule(): Boolean = runCatching {
        val scheduler = app.getSystemService(JobScheduler::class.java)
        if (!automatic) {
            scheduler.cancel(ID)
            true
        } else scheduler.getPendingJob(ID) != null ||
            scheduler.schedule(JobInfo.Builder(ID, ComponentName(app, UpdateCheckJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true).setPeriodic(DAY).build()) == JobScheduler.RESULT_SUCCESS
    }.getOrDefault(false)

    fun due(now: Long = System.currentTimeMillis()): Boolean =
        automatic && (prefs.getString("last_feed", null) != feed ||
            now - prefs.getLong("last_success", 0) !in 0L until DAY)

    // Only display a cached offer for this installed build and the currently selected channel.
    fun cached(): CatTvUpdater.UpdateInfo? {
        if (prefs.getString("last_feed", null) != feed) return null
        val text = prefs.getString("available", null) ?: return null
        return runCatching {
            val obj = JSONObject(text)
            CatTvUpdater.UpdateInfo(obj.getString("version"), obj.getString("url"),
                obj.getString("hash"), obj.getLong("size"), obj.getString("notes"),
                obj.getBoolean("preview"), obj.optInt("code").takeIf { it > 0 })
                .also { CatTvUpdater.lines(it) }
        }.getOrNull()
    }

    suspend fun check(onlyIfDue: Boolean = false,
                      fetch: suspend (Boolean) -> CatTvUpdater.UpdateInfo? = { CatTvUpdater.checkForUpdate(app, it) }
    ): CatTvUpdater.UpdateInfo? = lock.withLock {
        if (onlyIfDue && !due()) return null
        val key = feed
        val info = fetch(preview)
        currentCoroutineContext().ensureActive()
        if (key != feed || onlyIfDue && !automatic) return null
        val offer = info?.let {
            JSONObject().put("version", it.versionName).put("url", it.assetUrl)
                .put("hash", it.expectedSha256).put("size", it.assetSize)
                .put("notes", it.releaseNotes.take(16000)).put("preview", it.preview)
                .put("code", it.buildNumber).toString()
        }
        prefs.edit().putLong("last_success", System.currentTimeMillis()).putString("last_feed", key)
            .putString("available", offer).apply()
        notices.cancel(ID)
        info
    }

    fun notifyAvailable(info: CatTvUpdater.UpdateInfo) {
        if (!automatic || UpdateDownloadService.state.value?.info?.assetUrl == info.assetUrl) return
        val intent = app.packageManager.getLaunchIntentForPackage(app.packageName) ?: return
        intent.action = OPEN
        intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val show = PendingIntent.getActivity(app, ID, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if (Build.VERSION.SDK_INT >= 26) notices.createNotificationChannel(
            NotificationChannel(CHANNEL, app.getString(R.string.settings_update), NotificationManager.IMPORTANCE_LOW))
        notices.notify(ID, NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_settings_update).setContentTitle(app.getString(R.string.upd_found))
            .setContentText("CatTV · " + info.versionName).setContentIntent(show).setAutoCancel(true).build())
    }
}

class UpdateCheckJob : JobService() {
    private var task: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val checks = UpdateChecks(this)
        if (!checks.due()) return false
        task = CoroutineScope(Dispatchers.Main).launch {
            try {
                checks.check(onlyIfDue = true)?.let(checks::notifyAvailable)
                jobFinished(params, false)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                jobFinished(params, checks.automatic)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        task?.cancel()
        return UpdateChecks(this).automatic
    }
}
