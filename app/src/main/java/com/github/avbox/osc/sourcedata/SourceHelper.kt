package com.github.avbox.osc.sourcedata

import android.text.TextUtils

import com.github.catvod.net.OkHttp
import com.github.avbox.osc.api.ApiConfig
import com.github.avbox.osc.bean.AbsXml
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.io.FileUtils
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.HeaderGuard
import com.github.avbox.osc.util.MD5
import com.github.avbox.osc.util.RegexUtils
import com.github.avbox.osc.util.net.Http
import com.github.avbox.osc.util.net.HttpRequest
import com.google.gson.Gson
import com.google.gson.JsonParser
import org.json.JSONObject

import java.util.ArrayList
import java.util.HashMap
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

object SourceHelper {

    @JvmField
    val SPIDER_POOL: ExecutorService = Executors.newFixedThreadPool(3)

    @JvmField
    val PREPARE_POOL: ExecutorService = Executors.newFixedThreadPool(3)

    suspend fun siteGet(sourceBean: SourceBean, init: HttpRequest.() -> Unit = {}): String {
        return Http.get(requireNotNull(sourceBean.api) { "source api missing" }) {
            for ((key, value) in sourceBean.header.orEmpty()) {
                headers(key, value)
            }
            init()
        }
    }

    @JvmStatic
    fun isDoubanSource(sourceBean: SourceBean?): Boolean {
        if (sourceBean == null) return false
        return containsDouban(sourceBean.key) ||
            containsDouban(sourceBean.name) ||
            containsDouban(sourceBean.api) ||
            containsDouban(sourceBean.ext)
    }

    private fun containsDouban(value: String?): Boolean {
        if (value.isNullOrEmpty()) return false
        val lower = value.lowercase(Locale.getDefault())
        return lower.contains("douban") || value.contains("豆瓣")
    }

    @JvmStatic
    fun isHomeSource(sourceKey: String?): Boolean {
        return !TextUtils.isEmpty(sourceKey) && sourceKey == ApiConfig.get().homeSourceBean().key
    }

    @JvmStatic
    fun absXml(data: AbsXml, sourceKey: String?) {
        absXml(data, sourceKey, "")
    }

    @JvmStatic
    fun absXml(data: AbsXml, sourceKey: String?, searchToken: String?) {
        data.sourceKey = sourceKey
        data.searchToken = searchToken
        val videoList = data.movie?.videoList
        if (videoList != null) {
            for (video in videoList) {
                val infoList = video.urlBean?.infoList
                if (infoList != null) {
                    for (urlInfo in infoList) {
                        val urls = urlInfo.urls ?: continue
                        val str: Array<String> = if (urls.contains("#")) RegexUtils.getPattern("#").split(urls) else arrayOf(urls)
                        val infoBeanList = ArrayList<Movie.Video.UrlBean.UrlInfo.InfoBean>()
                        for (s in str) {
                            val ss = s.split(Regex("\\$"), 2)
                            if (ss.isNotEmpty()) {
                                if (ss.size >= 2) {
                                    infoBeanList.add(Movie.Video.UrlBean.UrlInfo.InfoBean(ss[0], ss[1]))
                                } else {
                                    infoBeanList.add(Movie.Video.UrlBean.UrlInfo.InfoBean((infoBeanList.size + 1).toString(), ss[0]))
                                }
                            }
                        }
                        urlInfo.beanList = infoBeanList
                    }
                }
                video.sourceKey = sourceKey
            }
        }
    }

    @JvmStatic
    fun getFixUrl(extendCache: ConcurrentHashMap<String, String>, gson: Gson, extend: String?, timeoutSeconds: Long): String? {
        if (extend.isNullOrEmpty()) return ""
        val url = extend
        if (!url.startsWith("http")) return url
        val key = requireNotNull(MD5.string2MD5(url)) { "md5 of extend url failed" }
        if (extendCache.containsKey(key)) {
            AppLog.i("echo-getFixUrl Cache")
            return extendCache[key]
        }
        val future: Future<String> = SPIDER_POOL.submit(Callable<String> {
            var result: String? = url
            if (url.startsWith("http://127.0.0.1")) {
                var path = url.replace(Regex("^http.+/file/"), FileUtils.rootPath() + "/")
                path = path.replace(Regex("localhost/"), "/")
                result = FileUtils.readFileToString(path, "UTF-8")
                val raw = requireNotNull(result) { "extend content read failed" }
                result = tryMinifyJson(gson, raw)
                extendCache.putIfAbsent(key, result)
            } else if (url.startsWith("http")) {
                result = OkHttp.string(url, null)
                if (!result.isNullOrEmpty()) {
                    result = tryMinifyJson(gson, result)
                    if (result.length > 2500) result = url
                    extendCache.putIfAbsent(key, result)
                }
            }
            result
        })

        try {
            return future.get(timeoutSeconds, TimeUnit.SECONDS)
        } catch (te: TimeoutException) {
            AppLog.e("SourceViewModel", te)
            future.cancel(true)
            return extend
        } catch (e: Exception) {
            AppLog.e("SourceViewModel", e)
            return extend
        }
    }

    @JvmStatic
    fun fixUrlDirect(extendCache: ConcurrentHashMap<String, String>, gson: Gson, extend: String?): String? {
        if (extend.isNullOrEmpty()) return ""
        val url = extend
        if (!url.startsWith("http")) return url
        val key = requireNotNull(MD5.string2MD5(url)) { "md5 of extend url failed" }
        if (extendCache.containsKey(key)) {
            return extendCache[key]
        }
        var result: String? = url
        try {
            if (url.startsWith("http://127.0.0.1")) {
                var path = url.replace(Regex("^http.+/file/"), FileUtils.rootPath() + "/")
                path = path.replace(Regex("localhost/"), "/")
                result = FileUtils.readFileToString(path, "UTF-8")
                val raw = requireNotNull(result) { "extend content read failed" }
                result = tryMinifyJson(gson, raw)
                extendCache.putIfAbsent(key, result)
            } else {
                result = OkHttp.string(url, null)
                if (!result.isNullOrEmpty()) {
                    val raw = requireNotNull(result) { "extend content read failed" }
                    result = tryMinifyJson(gson, raw)
                    if (result.length > 2500) result = url
                    extendCache.putIfAbsent(key, result)
                }
            }
        } catch (th: Throwable) {
            AppLog.e("SourceViewModel", th)
            return extend
        }
        return result
    }

    @JvmStatic
    fun extractPlayHeaders(playResult: JSONObject?): HashMap<String, String>? {
        if (playResult == null) return null
        return resolvePlayHeaders(playResult, emptyMap()).takeIf { it.isNotEmpty() }
    }

    // HTTP names are case insensitive. Explicit media headers take precedence over the
    // response's shorthand fields and the site's defaults, including when restoring a preload.
    internal fun resolvePlayHeaders(playResult: JSONObject, defaults: Map<String, String>): HashMap<String, String> {
        val headers = HashMap<String, String>()
        defaults.forEach { (key, value) -> putPlayHeader(headers, key, value) }
        for (key in playResult.keys()) {
            val name = standardPlayHeader(key) ?: continue
            val value = playResult.opt(key) as? String ?: continue
            putPlayHeader(headers, name, value)
        }
        appendJsonHeaders(headers, playResult.opt("header"))
        appendJsonHeaders(headers, playResult.opt("headers"))
        return headers
    }

    private fun standardPlayHeader(key: String): String? = when (key.lowercase(Locale.ROOT)) {
        "user-agent", "useragent", "ua" -> "User-Agent"
        "referer", "referrer" -> "Referer"
        "origin" -> "Origin"
        "cookie" -> "Cookie"
        else -> null
    }

    private fun putPlayHeader(headers: HashMap<String, String>, key: String, value: String) {
        val name = standardPlayHeader(key.trim()) ?: key.trim()
        val text = value.trim()
        if (text.isEmpty() || ':' in name || !HeaderGuard.isSendable(name, text)) return
        headers.keys.firstOrNull { it.equals(name, ignoreCase = true) }?.let { headers.remove(it) }
        headers[name] = text
    }

    @JvmStatic
    fun appendJsonHeaders(headers: HashMap<String, String>?, rawHeaders: Any?) {
        if (headers == null || rawHeaders == null || rawHeaders === JSONObject.NULL) return
        val pairs = when {
            rawHeaders is org.json.JSONArray -> rawHeaders
            rawHeaders is String && rawHeaders.trimStart().startsWith("[") ->
                runCatching { org.json.JSONArray(rawHeaders) }.getOrNull()
            else -> null
        }
        if (pairs != null) {
            for (i in 0 until minOf(64, pairs.length())) {
                val pair = pairs.optJSONArray(i) ?: continue
                if (pair.length() != 2) continue
                putPlayHeader(headers, pair.opt(0) as? String ?: continue, pair.opt(1) as? String ?: continue)
            }
            return
        }
        val json = when (rawHeaders) {
            is JSONObject -> rawHeaders
            is String -> runCatching { JSONObject(rawHeaders.trim()) }.getOrNull() ?: return
            else -> return
        }
        for (key in json.keys()) {
            if (!json.isNull(key)) putPlayHeader(headers, key, json.optString(key, ""))
        }
    }

    private fun tryMinifyJson(gson: Gson, raw: String): String {
        var text = raw
        try {
            text = text.trim { it <= ' ' }
            val jsonElement = JsonParser.parseString(text)
            return gson.toJson(jsonElement)
        } catch (e: Exception) {
            return text
        }
    }
}
