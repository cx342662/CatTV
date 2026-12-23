package com.github.avbox.osc.ui.page

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.util.AtomicFile
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Path.Companion.toOkioPath
import java.io.File
import java.net.URL
import java.util.concurrent.TimeUnit

internal object IconFeed {
    const val PAGE = 48
    const val DAY = 86400000L
    private const val ID = 740236
    private const val ADDRESS = "https://cx342662.github.io/tubiao/icons.json"
    private val lock = Mutex()
    private val client by lazy { OkHttpClient.Builder().callTimeout(45, TimeUnit.SECONDS).build() }
    private var catalog: List<LibraryIcon>? = null
    private val imageClient by lazy {
        OkHttpClient.Builder().dispatcher(okhttp3.Dispatcher().apply { maxRequestsPerHost = 10 })
            .connectTimeout(5, TimeUnit.SECONDS).callTimeout(18, TimeUnit.SECONDS).build()
    }
    private var loader: ImageLoader? = null

    @Synchronized
    fun images(context: Context): ImageLoader = loader ?: ImageLoader.Builder(context.applicationContext)
        .diskCache {
            DiskCache.Builder().directory(File(context.cacheDir, "library-images").toOkioPath())
                .maxSizeBytes(100L * 1024 * 1024).build()
        }.components {
            add(com.github.avbox.osc.util.CoilBridge.okhttpFetcher { imageClient })
            if (Build.VERSION.SDK_INT >= 28) add(AnimatedImageDecoder.Factory()) else add(GifDecoder.Factory())
        }.build().also { loader = it }

    suspend fun imageCacheBytes(context: Context): Long = withContext(Dispatchers.IO) {
        images(context).diskCache?.size ?: 0L
    }

    suspend fun clearImageCache(context: Context) = withContext(Dispatchers.IO) {
        // Only this loader owns library-images. Keep the feed, selections and imported files.
        val icons = images(context)
        icons.memoryCache?.clear()
        icons.diskCache?.clear()
        Unit
    }

    fun schedule(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        if (scheduler.getPendingJob(ID) == null) {
            scheduler.schedule(JobInfo.Builder(ID, ComponentName(context, IconSyncJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
                .setPeriodic(DAY + 15 * 60000L, 15 * 60000L).build())
        }
    }

    fun due(last: Long, now: Long) = last <= 0 || now < last || now - last >= DAY

    private fun file(context: Context) = AtomicFile(File(context.filesDir, "icon-feed.json"))
    private fun decode(bytes: ByteArray) = SubscriptionIcons.parse(bytes.decodeToString(), URL(ADDRESS))
        .also { require(it.isNotEmpty()) }

    suspend fun cached(context: Context) = withContext(Dispatchers.IO) {
        lock.withLock {
            catalog ?: runCatching { decode(file(context).readFully()).also { catalog = it } }.getOrDefault(emptyList())
        }
    }

    suspend fun refresh(context: Context, hasCache: Boolean): List<LibraryIcon>? = withContext(Dispatchers.IO) {
        lock.withLock {
            val prefs = context.getSharedPreferences("icon-feed", Context.MODE_PRIVATE)
            val cache = file(context)
            val existing = hasCache && cache.baseFile.exists()
            if (existing && !due(prefs.getLong("checked", 0), System.currentTimeMillis())) return@withLock null
            val request = Request.Builder().url(ADDRESS)
            if (existing) prefs.getString("etag", null)?.let { request.header("If-None-Match", it) }
            client.newCall(request.build()).execute().use { response ->
                val editor = prefs.edit()
                val result = if (existing && response.code == 304) null else {
                    check(response.code == 200)
                    val limit = 4194304L
                    val bytes = response.peekBody(limit + 1).bytes()
                    require(bytes.size <= limit)
                    val parsed = decode(bytes)
                    val out = cache.startWrite()
                    try {
                        out.write(bytes)
                        cache.finishWrite(out)
                    } catch (e: Exception) {
                        cache.failWrite(out)
                        throw e
                    }
                    catalog = parsed
                    editor.putString("etag", response.header("ETag"))
                    parsed
                }
                editor.putLong("checked", System.currentTimeMillis()).apply()
                result
            }
        }
    }
}

class IconSyncJob : JobService() {
    private var task: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        task = CoroutineScope(Dispatchers.Main).launch {
            try {
                IconFeed.refresh(applicationContext, true)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep the last valid catalog. Opening the picker can retry.
            }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        task?.cancel()
        return true
    }
}
