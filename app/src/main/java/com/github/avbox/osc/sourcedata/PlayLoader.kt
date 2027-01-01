package com.github.avbox.osc.sourcedata

import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import com.github.catvod.crawler.SpiderReaper
import com.github.avbox.osc.api.ApiConfig
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.util.BoundedCall
import com.github.avbox.osc.util.DefaultConfig
import com.github.avbox.osc.util.AppLog
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

// Some PY/JS bridges serialize flags as booleans rather than 0/1.
internal fun normalizeScriptFlags(result: JSONObject): JSONObject {
    for (key in listOf("parse", "jx")) {
        when (result.optString(key, "").trim().lowercase()) {
            "true", "1" -> result.put(key, 1)
            "false", "0" -> result.put(key, 0)
        }
    }
    val raw = result.opt("url") as? String
    if (raw != null) result.put("url", raw.trim())
    return result
}

internal fun normalizePythonPlayback(result: JSONObject, requestId: String): JSONObject {
    if (result.optString("parse", "1") != "0" || result.optString("jx", "0") == "1" ||
        result.optString("playUrl").isNotBlank()
    ) return result
    val url = result.optString("url").trim()
    if (url.startsWith("xchg:") && requestId.substringAfter('$').trim().startsWith("xchg:")) {
        result.put("url", "")
        return result
    }
    if (result.isNull("msg") || result.optString("msg").isBlank()) return result
    if (!result.isNull("error") && result.optString("error").trim() !in listOf("", "0", "false")) return result
    if (!result.isNull("code") && result.optString("code") !in listOf("0", "200")) return result
    val uri = android.net.Uri.parse(url)
    if ((uri.scheme == "http" || uri.scheme == "https") && !uri.host.isNullOrBlank()) {
        result.put("url", url)
        result.remove("msg")
    }
    return result
}

class PlayLoader(
    private val gson: Gson,
    private val extendCache: ConcurrentHashMap<String, String>,
    private val playResult: SourceChannel<JSONObject?>,
    private val preloadResult: SourceChannel<JSONObject?>,
) {
    private var firstPlayback = true
    private val mainHandler = Handler(Looper.getMainLooper())
    private val playRequestSeq = AtomicInteger()
    private val preloadRequestSeq = AtomicInteger()

    private val rootJob = SupervisorJob()
    private val requestScope: CoroutineScope by lazy { CoroutineScope(rootJob + Dispatchers.Main.immediate) }

    @Volatile
    private var playChain = SupervisorJob(rootJob)

    @Volatile
    private var preloadChain = SupervisorJob(rootJob)

    fun getPlay(
        sourceKey: String?, playFlag: String?, progressKey: String?, url: String?, subtitleKey: String?,
        coldStart: Boolean = false, vodId: String? = null, episodeName: String? = null,
    ) {
        val retry = coldStart && firstPlayback && !progressKey.isNullOrBlank()
        firstPlayback = false
        playInternal(playRequestSeq, playResult, playChain, sourceKey, playFlag, progressKey, url, subtitleKey, retry,
            EpisodeSelection.from(vodId, playFlag, episodeName, url))
    }

    fun getPlayForPreload(sourceKey: String?, playFlag: String?, progressKey: String?, url: String?, subtitleKey: String?) {
        playInternal(preloadRequestSeq, preloadResult, preloadChain, sourceKey, playFlag, progressKey, url, subtitleKey)
    }

    private fun playInternal(
        seqHolder: AtomicInteger,
        resultChannel: SourceChannel<JSONObject?>,
        chain: Job,
        sourceKey: String?,
        playFlag: String?,
        progressKey: String?,
        url: String?,
        subtitleKey: String?,
        retryCold: Boolean = false,
        selection: EpisodeSelection? = null,
    ) {
        val requestSeq = seqHolder.incrementAndGet()
        if (Looper.myLooper() === Looper.getMainLooper()) {
            SourceHelper.PREPARE_POOL.execute {
                playPrepared(seqHolder, resultChannel, requestSeq, chain, sourceKey, playFlag, progressKey, url, subtitleKey, retryCold, selection)
            }
            return
        }
        playPrepared(seqHolder, resultChannel, requestSeq, chain, sourceKey, playFlag, progressKey, url, subtitleKey, retryCold, selection)
    }

    private fun playPrepared(
        seqHolder: AtomicInteger,
        resultChannel: SourceChannel<JSONObject?>,
        requestSeq: Int,
        chain: Job,
        sourceKey: String?,
        playFlag: String?,
        progressKey: String?,
        url: String?,
        subtitleKey: String?,
        retryCold: Boolean,
        selection: EpisodeSelection?,
    ) {
        if (!chain.isActive || isStaleResult(requestSeq, seqHolder)) return
        val sourceBean = ApiConfig.get().getSource(sourceKey)
        val pushFallback = PushUrlParser.isPushFallback(sourceKey, sourceBean)
        val pushUrl = if (pushFallback) PushUrlParser.parsePushUrl(url) else PushUrlParser.createPushUrl(url)
        val requestUrl = pushUrl.url
        if (pushFallback) {
            postPlayResult(seqHolder, resultChannel, requestSeq, PushUrlParser.createPushPlayResult(url, pushUrl, progressKey, subtitleKey, playFlag))
            return
        }
        if (sourceBean == null) {
            AppLog.i("echo--getPlay--source-null--$sourceKey")
            postPlayResult(seqHolder, resultChannel, requestSeq, null)
            return
        }
        val type = sourceBean.type
        fun request(out: SourceChannel<JSONObject?>) {
            if (!chain.isActive || isStaleResult(requestSeq, seqHolder)) return
            when (type) {
                3 -> playFromSpider(seqHolder, out, requestSeq, sourceBean, requestUrl, url, progressKey, subtitleKey, playFlag, pushUrl, selection)
                0, 1 -> playFromApi(seqHolder, out, requestSeq, sourceBean, requestUrl, url, progressKey, subtitleKey, playFlag, pushUrl)
                4 -> playFromExtendedApi(seqHolder, out, requestSeq, chain, sourceBean, requestUrl, url, progressKey, subtitleKey, playFlag, pushUrl)
                else -> postPlayResult(seqHolder, out, requestSeq, null)
            }
        }
        if (retryCold && (type == 3 || type == 4) && !sourceBean.isPythonSpider()) {
            val gate = FirstPlayResult(resultChannel, mainHandler)
            gate.arm {
                if (!chain.isActive || isStaleResult(requestSeq, seqHolder)) return@arm
                AppLog.i("echo-getPlay: retry slow first lookup on same line")
                SourceHelper.PREPARE_POOL.execute { request(gate) }
            }
            request(gate)
        } else request(resultChannel)
    }

    private fun playFromSpider(
        seqHolder: AtomicInteger,
        resultChannel: SourceChannel<JSONObject?>,
        requestSeq: Int,
        sourceBean: SourceBean,
        requestUrl: String,
        url: String?,
        progressKey: String?,
        subtitleKey: String?,
        playFlag: String?,
        pushUrl: PushUrlParser.PushUrl,
        selection: EpisodeSelection?,
    ) {
        SourceHelper.SPIDER_POOL.execute {
            if (isStaleResult(requestSeq, seqHolder)) return@execute
            val timeout = if (seqHolder === playRequestSeq) sourceBean.playUrlTimeoutSeconds() else sourceBean.playTimeoutSeconds()
            val json = BoundedCall.call(Callable<String> {
                val sp = ApiConfig.get().getCSP(sourceBean)
                if (TextUtils.isEmpty(requestUrl)) return@Callable ""
                try {
                    AppLog.i("echo--getPlay--request: type=" + sourceBean.type)
                    SpiderReaper.track(sp) {
                        val flags = ApiConfig.get().vipParseFlags
                        val first = sp.playerContent(playFlag, requestUrl, flags)
                        if (selection == null || !sourceBean.isPythonSpider()) first
                        else selection.refreshIfUnresolved(
                            first, requestUrl,
                            current = { !isStaleResult(requestSeq, seqHolder) && !Thread.currentThread().isInterrupted },
                            detail = { sp.detailContent(listOf(it)) },
                            resolve = { sp.playerContent(playFlag, it, flags) },
                        )
                    }
                } catch (e: Exception) {
                    AppLog.i("echo--getPlay--error: " + e.javaClass.simpleName)
                    ""
                }
            }, timeout * 1000L, "echo--getPlay--" + sourceBean.key)
            AppLog.i("echo-player-spider-result: length=" + json?.length)
            if (TextUtils.isEmpty(json)) {
                postPlayResult(seqHolder, resultChannel, requestSeq, null)
                return@execute
            }
            try {
                val response = normalizeScriptFlags(JSONObject(json))
                if (sourceBean.isPythonSpider()) normalizePythonPlayback(response, requestUrl)
                val result = requireNotNull(normalizePlayerResult(response)) { "player result missing" }
                result.put("key", url)
                PushUrlParser.mergePushHeaders(result, pushUrl)
                mergeSiteHeaders(result, sourceBean)
                result.put("proKey", progressKey)
                result.put("subtKey", subtitleKey)
                if (!result.has("flag")) result.put("flag", playFlag)
                val rejected = sourceBean.isPythonSpider() && (result.optString("msg").isNotBlank() ||
                    !result.isNull("error") && result.optString("error").trim() !in listOf("", "0", "false"))
                if (!rejected && TextUtils.isEmpty(result.optString("url", "")) && shouldDirectPlay(sourceBean, requestUrl)) {
                    postPlayResult(seqHolder, resultChannel, requestSeq, createDirectPlayResult(url, pushUrl, progressKey, subtitleKey, playFlag, sourceBean))
                } else {
                    postPlayResult(seqHolder, resultChannel, requestSeq, result)
                }
            } catch (e: Exception) {
                AppLog.i("echo--getPlay--error: " + e.javaClass.simpleName)
                postPlayResult(seqHolder, resultChannel, requestSeq, null)
            }
        }
    }

    private fun playFromApi(
        seqHolder: AtomicInteger,
        resultChannel: SourceChannel<JSONObject?>,
        requestSeq: Int,
        sourceBean: SourceBean,
        requestUrl: String,
        url: String?,
        progressKey: String?,
        subtitleKey: String?,
        playFlag: String?,
        pushUrl: PushUrlParser.PushUrl,
    ) {
        val result = JSONObject()
        try {
            result.put("key", url)
            val playUrl = sourceBean.playerUrl.orEmpty().trim { it <= ' ' }
            if (DefaultConfig.isVideoFormat(requestUrl) && playUrl.isEmpty()) {
                result.put("parse", 0)
                result.put("url", requestUrl)
            } else {
                result.put("parse", 1)
                result.put("url", requestUrl)
            }
            PushUrlParser.mergePushHeaders(result, pushUrl)
            mergeSiteHeaders(result, sourceBean)
            result.put("proKey", progressKey)
            result.put("subtKey", subtitleKey)
            result.put("playUrl", playUrl)
            result.put("flag", playFlag)
            postPlayResult(seqHolder, resultChannel, requestSeq, result)
        } catch (th: Throwable) {
            AppLog.e("SourceViewModel", th)
            postPlayResult(seqHolder, resultChannel, requestSeq, null)
        }
    }

    private fun playFromExtendedApi(
        seqHolder: AtomicInteger,
        resultChannel: SourceChannel<JSONObject?>,
        requestSeq: Int,
        chain: Job,
        sourceBean: SourceBean,
        requestUrl: String,
        url: String?,
        progressKey: String?,
        subtitleKey: String?,
        playFlag: String?,
        pushUrl: PushUrlParser.PushUrl,
    ) {
        val extend = SourceHelper.getFixUrl(extendCache, gson, sourceBean.ext, sourceBean.playTimeoutSeconds().toLong())

        requestScope.launch(chain) {
            val json = try {
                SourceHelper.siteGet(sourceBean) {
                    params("play", requestUrl)
                    params("flag", playFlag)
                    if (extend != null && !extend.isEmpty()) {
                        params("extend", extend)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                postPlayResult(seqHolder, resultChannel, requestSeq, null)
                return@launch
            }
            AppLog.i(json)
            try {
                val result = withContext(Dispatchers.IO) {
                    val parsed = requireNotNull(normalizePlayerResult(normalizeScriptFlags(JSONObject(json)))) { "player result missing" }
                    parsed.put("key", url)
                    PushUrlParser.mergePushHeaders(parsed, pushUrl)
                    mergeSiteHeaders(parsed, sourceBean)
                    parsed.put("proKey", progressKey)
                    parsed.put("subtKey", subtitleKey)
                    if (!parsed.has("flag")) parsed.put("flag", playFlag)
                    parsed
                }
                postPlayResult(seqHolder, resultChannel, requestSeq, result)
            } catch (e: CancellationException) {
                throw e
            } catch (th: Throwable) {
                AppLog.e("SourceViewModel", th)
                postPlayResult(seqHolder, resultChannel, requestSeq, null)
            }
        }
    }

    fun cancelPreload() {
        preloadRequestSeq.incrementAndGet()
        preloadChain.cancel()
        preloadChain = SupervisorJob(rootJob)
    }

    fun cancelPlayRequest() {
        playRequestSeq.incrementAndGet()
        playChain.cancel()
        playChain = SupervisorJob(rootJob)
    }

    private fun shouldDirectPlay(sourceBean: SourceBean?, requestUrl: String?): Boolean {
        if (sourceBean == null || requestUrl.isNullOrEmpty()) return false
        val url = requestUrl
        return url.startsWith("http://") || url.startsWith("https://")
    }

    private fun createDirectPlayResult(
        rawUrl: String?,
        pushUrl: PushUrlParser.PushUrl,
        progressKey: String?,
        subtitleKey: String?,
        playFlag: String?,
        sourceBean: SourceBean?,
    ): JSONObject? {
        try {
            val result = JSONObject()
            result.put("key", rawUrl)
            result.put("proKey", progressKey)
            result.put("subtKey", subtitleKey)
            result.put("flag", playFlag)
            result.put("parse", 0)
            result.put("jx", 0)
            result.put("url", pushUrl.url)
            PushUrlParser.mergePushHeaders(result, pushUrl)
            mergeSiteHeaders(result, sourceBean)
            AppLog.i("echo--getPlay--direct:" + pushUrl.url)
            return result
        } catch (th: Throwable) {
            AppLog.e("SourceViewModel", th)
            return null
        }
    }

    private fun normalizePlayerResult(result: JSONObject?): JSONObject? {
        if (result == null) return null
        try {
            val playUrl = result.optString("playUrl", "")
            var url = result.optString("url", "")
            if (TextUtils.isEmpty(url)) return result
            if (url.startsWith("[") && url.endsWith("]")) {
                val array = JSONArray(url)
                for (i in 0 until array.length()) {
                    val item = array.get(i)
                    if (item is String) {
                        var str = item
                        if (str.startsWith("proxy://")) {
                            str = DefaultConfig.checkReplaceProxy(str)
                            array.put(i, str)
                        } else if (str.startsWith("video://")) {
                            str = str.substring(8)
                            array.put(i, str)
                        }
                    }
                }
                result.put("url", array.toString())
                result.put("parse", 0)
                return result
            }
            if (url.startsWith("video://")) {
                url = url.substring(8)
                result.put("url", url)
                result.put("parse", 1)
            } else if (url.startsWith("proxy://")) {
                url = DefaultConfig.checkReplaceProxy(url)
                result.put("url", url)
                result.put("parse", 0)
            } else if (playUrl.length == 0
                && DefaultConfig.isVideoFormat(url)
                && !result.has("parse")
                && !result.has("jx")
            ) {
                result.put("parse", 0)
            }
        } catch (th: Throwable) {
            AppLog.e("SourceViewModel", th)
        }
        return result
    }

    private fun mergeSiteHeaders(result: JSONObject?, sourceBean: SourceBean?) {
        if (result == null || sourceBean == null) return
        val siteHeader = sourceBean.header ?: return
        if (siteHeader.isEmpty()) return
        try {
            val merged = SourceHelper.resolvePlayHeaders(result, siteHeader)
            val header = JSONObject()
            for ((key, value) in merged) header.put(key, value)
            result.put("header", header)
            result.remove("headers")
        } catch (th: Throwable) {
            AppLog.e("SourceViewModel", "merge site headers failed", th)
        }
    }

    companion object {

        @JvmStatic
        fun isStaleResult(requestSeq: Int, seqHolder: AtomicInteger): Boolean {
            return requestSeq != seqHolder.get()
        }
    }

    private fun postPlayResult(seqHolder: AtomicInteger, resultChannel: SourceChannel<JSONObject?>, requestSeq: Int, result: JSONObject?) {
        mainHandler.post {
            if (isStaleResult(requestSeq, seqHolder)) {
                AppLog.i("echo--getPlay--ignore stale result")
                return@post
            }
            resultChannel.setValue(result)
        }
    }
}
