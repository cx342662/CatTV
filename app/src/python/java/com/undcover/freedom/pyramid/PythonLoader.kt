package com.undcover.freedom.pyramid

import android.app.Application
import android.content.Context

import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import com.github.catvod.Proxy
import com.github.catvod.crawler.Spider
import com.github.catvod.crawler.SpiderNull
import com.github.catvod.crawler.SpiderReaper
import com.github.catvod.net.OkHttp
import com.github.avbox.osc.BuildConfig
import com.github.avbox.osc.net.HttpClients
import com.github.avbox.osc.util.AppLog

import org.json.JSONException
import org.json.JSONObject

import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

class PythonLoader {
    private val spiders = ConcurrentHashMap<String, Spider>()
    private val registryLock = Any()
    // The Python module registry is shared. Keep initialization serial even after a timeout.
    private val initializer = ThreadPoolExecutor(
        0, 1, 30, TimeUnit.SECONDS, ArrayBlockingQueue(8),
        java.util.concurrent.ThreadFactory { task -> Thread(task, "python-spider-init") },
    )

    @Volatile
    private var generation: Long = 0

    fun invalidate() {
        val stale = synchronized(registryLock) {
            generation++
            val previous = ArrayList(spiders.values)
            spiders.clear()
            siteMap.clear()
            previous
        }
        for (spider in stale) {
            SpiderReaper.retire(spider)
        }
    }

    @JvmField
    var pyInstance: Python? = null

    @JvmField
    var pyApp: PyObject? = null

    @JvmField
    var androidPlatform: Python.Platform? = null

    private var app: Application? = null
    private val siteMap = ConcurrentHashMap<String, JSONObject>()

    fun clear() = invalidate()

    private fun setSdk(context: Context) {
        val logLevel = if (BuildConfig.DEBUG) PyLog.LEVEL_V else PyLog.LEVEL_RELEASE
        val logFilter = if (BuildConfig.DEBUG) PyLog.FILTER_NW or PyLog.FILTER_LC else 0
        PyLog.getInstance().setLogLevel(logLevel).setFilter(logFilter)
        PyLog.TagConstant.TAG_APP = "PythonLoader"

        PyToast.init(context)
    }

    fun setConfig(config: String) {
        try {
            siteMap.clear()
            val configJo = JSONObject(config)
            val siteList = configJo.getJSONArray("sites")
            for (i in 0 until siteList.length()) {
                val jo = siteList.getJSONObject(i)
                val key = jo.optString("api")
                siteMap[key] = jo
            }
        } catch (e: JSONException) {
            AppLog.e("PythonLoader", e)
        }
    }

    @Synchronized
    fun setApplication(app: Application): PythonLoader {
        this.app = app
        setSdk(app)
        if (pyInstance == null) {
            try {
                if (!Python.isStarted()) {
                    val platform = AndroidPlatform(app)
                    androidPlatform = platform
                    Python.start(platform)
                }
                val py = Python.getInstance()
                pyApp = py.getModule("app")
                pyInstance = py
            } catch (th: Throwable) {
                throw RuntimeException(th)
            }
        }
        val pyCache = File(app.cacheDir, "py")
        if (!pyCache.exists()) pyCache.mkdirs()
        setPluginConfig(pyCache.absolutePath)
        return this
    }

    private var cache = ""

    fun setPluginConfig(config: String?): PythonLoader {
        cache = if (config == null || config.isEmpty()) {
            ""
        } else if (config.endsWith(File.separator)) {
            config
        } else {
            config + File.separator
        }
        return this
    }

    fun getCachePath(): String {
        return cache
    }

    fun getUrlByApi(api: String): String {
        var key = ""
        var url = ""
        siteMap[api]?.let { jo ->
            key = jo.optString("key")
            url = jo.optString("ext")
        }
        if (!key.isEmpty() && !url.isEmpty()) {
            return if (spiders.containsKey(key)) {
                ""
            } else {
                url
            }
        }
        return ""
    }

    fun getSpider(key: String, url: String?): Spider {
        return getSpider(key, url, "")
    }

    fun getSpider(key: String, url: String?, ext: String?): Spider {
        if (app == null) throw Exception("set application first")
        spiders[key]?.let { return it }
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return SpiderNull()
        val startGeneration = generation
        val abandoned = java.util.concurrent.atomic.AtomicBoolean()
        val future = try {
            initializer.submit<Spider> {
                if (generation != startGeneration) return@submit SpiderNull()
                spiders[key]?.let { return@submit it }
                val spider = PythonSpider(key, cache)
                var cached = false
                try {
                    spider.init(app, url, ext)
                    synchronized(registryLock) {
                        if (abandoned.get() || generation != startGeneration || !spider.isLoadSuccess()) {
                            SpiderNull()
                        } else {
                            spiders[key] = spider
                            cached = true
                            spider
                        }
                    }
                } finally {
                    if (!cached) spider.destroy()
                }
            }
        } catch (_: RejectedExecutionException) {
            AppLog.e("Python spider initialization queue full")
            return SpiderNull()
        }
        return try {
            future.get(30, TimeUnit.SECONDS)
        } catch (e: TimeoutException) {
            abandoned.set(true)
            future.cancel(true)
            AppLog.e("Python spider initialization timed out")
            SpiderNull()
        } catch (e: ExecutionException) {
            AppLog.e("Python spider initialization failed: " + e.cause?.javaClass?.simpleName)
            SpiderNull()
        } catch (e: InterruptedException) {
            abandoned.set(true)
            future.cancel(true)
            Thread.currentThread().interrupt()
            SpiderNull()
        }
    }

    fun localProxyUrl(): String {
        return Proxy.getUrl(true)
    }

    fun str2map(header: String?): Map<String, String> {
        val map = HashMap<String, String>()
        if (header == null || header.isEmpty())
            return map
        try {
            val jo = JSONObject(header)
            val it = jo.keys()
            while (it.hasNext()) {
                val key = it.next()
                val value = jo.optString(key)
                map[key] = value
            }
        } catch (e: JSONException) {
            AppLog.e("PythonLoader", e)
        }
        return map
    }

    fun getFileStream(url: String, param: String, header: String): InputStream? {
        val streamCallback = this.streamCallback
        if (streamCallback != null) {
            return streamCallback.get(url, str2map(param), str2map(header))
        } else {
            try {
                val client = HttpClients.defaultClient ?: OkHttp.client()
                val response = client.newCall(getRequest(url, str2map(param), str2map(header))).execute()
                val body = response.body
                if (body != null) return body.byteStream()
                response.close()
                return ByteArrayInputStream(ByteArray(0))
            } catch (e: Exception) {
                return ByteArrayInputStream(ByteArray(0))
            }
        }
    }

    fun getFileString(url: String, header: String): String {
        val stringCallback = this.stringCallback
        return if (stringCallback != null) {
            stringCallback.get(url, str2map(header))
        } else {
            OkHttp.string(url, str2map(header))
        }
    }

    private fun getRequest(url: String, paramsMap: Map<String, String>?, headerMap: Map<String, String>?): Request {
        var httpUrl = url.toHttpUrlOrNull()
        if (httpUrl != null && paramsMap != null && !paramsMap.isEmpty()) {
            val builder = httpUrl.newBuilder()
            for ((key, value) in paramsMap) {
                builder.addQueryParameter(key, value)
            }
            httpUrl = builder.build()
        }
        val builder = Request.Builder()
        if (httpUrl != null) {
            builder.url(httpUrl)
        } else {
            builder.url(url.toHttpUrl())
        }
        if (headerMap != null) {
            for ((key, value) in headerMap) {
                builder.addHeader(key, value)
            }
        }
        return builder.build()
    }

    private var streamCallback: FileStreamCallback? = null
    private var stringCallback: FileStringCallback? = null

    fun setFileStreamCallback(callback: FileStreamCallback?): PythonLoader {
        streamCallback = callback
        return this
    }

    fun setFileStringCallback(callback: FileStringCallback?): PythonLoader {
        stringCallback = callback
        return this
    }

    interface FileStreamCallback {
        fun get(url: String, paramsMap: Map<String, String>?, headerMap: Map<String, String>?): InputStream?
    }

    interface FileStringCallback {
        fun get(url: String, headerMap: Map<String, String>?): String
    }

    companion object {
        @Volatile
        private var sInstance: PythonLoader? = null

        @JvmStatic
        fun getInstance(): PythonLoader {
            if (sInstance == null) {
                synchronized(PyToast::class.java) {
                    if (sInstance == null) {
                        sInstance = PythonLoader()
                    }
                }
            }
            return requireNotNull(sInstance)
        }
    }
}
