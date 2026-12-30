package com.github.avbox.osc.player

import android.annotation.TargetApi
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.text.TextUtils
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.github.catvod.crawler.SpiderReaper
import com.github.avbox.osc.R
import com.github.avbox.osc.api.ApiConfig
import com.github.avbox.osc.base.App
import com.github.avbox.osc.bean.ParseBean
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.util.AdBlocker
import com.github.avbox.osc.util.DefaultConfig
import com.github.avbox.osc.util.HeaderGuard
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.LanguageManager
import com.github.avbox.osc.util.VideoParseRuler
import com.github.avbox.osc.util.net.Http
import com.github.avbox.osc.net.SuperParse
import com.github.avbox.osc.sourcedata.SourceHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import com.github.avbox.osc.util.parser.JsonParallel
import com.github.avbox.osc.util.parser.MediaCandidate
import com.github.avbox.osc.util.parser.ParserHealth
import com.github.avbox.osc.util.parser.WebParserRace
import com.github.avbox.osc.util.parser.WebViewJs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.util.HashMap
import java.util.LinkedHashMap
import java.util.Queue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.runInterruptible
import java.util.concurrent.atomic.AtomicInteger

class PlayUrlResolver(private val host: Host) {

    interface Host {

        fun view(): PlaybackViewBridge?

        fun sourceBean(): SourceBean?

        fun webHeaderMap(): HashMap<String, String>?

        fun setWebHeaderMap(headers: HashMap<String, String>?)

        fun webUserAgent(): String?

        fun setWebUserAgent(userAgent: String?)

        fun playUrl(url: String, headers: HashMap<String, String>?)

        fun playUrl(gen: Int, url: String, headers: HashMap<String, String>?)

        fun cancelPlayRequest()

        fun cancelM3u8Purify()
    }

    private val parseHandler: Handler = Handler(
        Looper.getMainLooper(),
        Handler.Callback { msg: Message ->
            if (msg.what == MSG_PARSE_TIMEOUT) {
                stopParse()
                host.view()?.showErrorWithRetry(str(R.string.player_error_sniff), false)
                return@Callback true
            }
            false
        }
    )

    fun nextGen(): Int = parseGeneration.incrementAndGet()

    private var winningParser: String? = null
    private var rejectedParser: String? = null

    internal fun beginRequest(retryForbidden: Boolean) {
        rejectedParser = if (retryForbidden) winningParser else null
        winningParser = null
        nextGen()
    }

    fun resetGen() {
        beginRequest(false)
    }

    fun currentGen(): Int = parseGeneration.get()

    fun cancelParseTimeout() {
        parseHandler.removeMessages(MSG_PARSE_TIMEOUT)
    }

    fun hasFoundUrls(): Boolean = !loadFoundVideoUrls.isEmpty()

    fun consumeFoundUrl() {
        autoRetryFromLoadFoundVideoUrls()
    }

    @Volatile private var webUrl: String? = null
    private var parseFlag: String? = null

    private val parseGeneration = AtomicInteger(0)

    private val requestScope: CoroutineScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }

    @Volatile
    private var jsonJob: Job? = null

    @Volatile private var activeRound: JsonParallel.Round? = null
    private var webJob: Job? = null
    private var webOwner: String? = null
    private var webCookies: CookieManager? = null

    private fun sourceIdentity(): String {
        val source = host.sourceBean()
        val identity = listOf(source?.key, source?.api, source?.jar, source?.ext).joinToString("\u0000")
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(identity.toByteArray())
        return "sniff-" + android.util.Base64.encodeToString(digest,
            android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING or android.util.Base64.URL_SAFE)
    }
    @Volatile private var sysWebView: WebView? = null

    @Volatile
    private var webSniffGeneration: Int = -1

    private val loadedUrls: MutableMap<String, Boolean> = ConcurrentHashMap()

    @Volatile
    private var loadFoundVideoUrls: Queue<String> = ConcurrentLinkedQueue()

    @Volatile
    private var loadFoundVideoUrlsHeader: MutableMap<String, HashMap<String, String>> = ConcurrentHashMap()
    private val loadFoundCount = AtomicInteger(0)

    fun initParse(flag: String?, useParse: Boolean, playUrl: String, url: String) {
        parseFlag = flag
        webUrl = url
        var parseBean: ParseBean? = null
        host.view()?.showParse(useParse)
        if (useParse) {
            parseBean = ApiConfig.get().defaultParseBean
        } else {
            if (playUrl.startsWith("json:")) {
                val bean = ParseBean()
                bean.type = 1
                bean.url = playUrl.substring(5)
                parseBean = bean
            } else if (playUrl.startsWith("parse:")) {
                val parseRedirect = playUrl.substring(6)
                for (pb in ApiConfig.get().parseBeanList) {
                    if (pb.name == parseRedirect) {
                        parseBean = pb
                        break
                    }
                }
            }
            if (parseBean == null) {
                val bean = ParseBean()
                bean.type = 0
                bean.url = playUrl
                parseBean = bean
            }
        }
        doParse(requireNotNull(parseBean) { "parse bean not resolved" })
    }

    @Throws(JSONException::class)
    fun jsonParse(input: String?, json: String): JSONObject? {
        val jsonPlayData = JSONObject(json)
        val playData = jsonPlayData.optJSONObject("data") ?: jsonPlayData
        var url = playData.optString("url", jsonPlayData.optString("url", ""))
        if (url.startsWith("//")) {
            url = "http:$url"
        }
        var parse = false
        if (url.startsWith("video://")) {
            url = url.substring(8)
            parse = true
        }
        url = DefaultConfig.checkReplaceProxy(url)
        if (!url.startsWith("http") && !url.startsWith("data:application")) {
            return null
        }
        parse = parse || playData.optInt("parse", jsonPlayData.optInt("parse", 0)) == 1
        val outer = PlaybackController.extractHeaders(jsonPlayData)
        val merged = if (playData === jsonPlayData) outer else SourceHelper.resolvePlayHeaders(playData, outer.orEmpty())
        val headers = JSONObject()
        PlaybackController.putHeaders(headers, merged)
        val taskResult = JSONObject()
        taskResult.put("header", headers)
        taskResult.put("url", url)
        taskResult.put("parse", if (parse) 1 else 0)
        return taskResult
    }

    fun stopParse() {
        finishRound()
        stopLoadWebView(false)
        host.cancelPlayRequest()
        jsonJob?.cancel()
        jsonJob = null
        host.cancelM3u8Purify()
    }

    fun initParseLoadFound() {
        loadedUrls.clear()
        loadFoundCount.set(0)
        loadFoundVideoUrls = ConcurrentLinkedQueue()
        loadFoundVideoUrlsHeader = ConcurrentHashMap()
    }

    fun autoRetryFromLoadFoundVideoUrls() {
        val videoUrl = loadFoundVideoUrls.poll() ?: return
        val header = loadFoundVideoUrlsHeader[videoUrl]
        if (host.view() != null) host.playUrl(videoUrl, header)
    }

    fun isParseResultCurrent(gen: Int): Boolean = gen == parseGeneration.get()

    fun doParse(pb: ParseBean) {
        val gen = parseGeneration.incrementAndGet()
        winningParser = null
        stopParse()
        initParseLoadFound()
        if (pb.type == 4) {
            parseMix(pb, true, gen)
        } else if (pb.type == 0) {
            host.view()?.showTip(str(R.string.player_sniffing_url), true, false)
            parseHandler.removeMessages(MSG_PARSE_TIMEOUT)
            parseHandler.sendEmptyMessageDelayed(MSG_PARSE_TIMEOUT, PARSE_TIMEOUT_MS)
            if (pb.ext != null) {
                try {
                    val reqHeaders = HashMap<String, String>()
                    val jsonObject = JSONObject(pb.ext)
                    val headerMap = PlaybackController.extractHeaders(jsonObject)
                    if (headerMap != null) {
                        for (key in headerMap.keys) {
                            val value = headerMap[key] ?: continue
                            if (!HeaderGuard.isSendable(key, value)) {
                                AppLog.i("echo-ext-header-skip:$key")
                                continue
                            }
                            if (key.equals("user-agent", ignoreCase = true)) {
                                host.setWebUserAgent(value.trim { it <= ' ' })
                            } else {
                                reqHeaders[key] = value
                            }
                        }
                        if (reqHeaders.isNotEmpty()) host.setWebHeaderMap(reqHeaders)
                    }
                } catch (e: Throwable) {
                    AppLog.e("PlayUrlResolver", e)
                }
            }
            loadWebView(pb.url + webUrl)
        } else if (pb.type == 1) {
            host.view()?.showTip(str(R.string.player_resolving_url), true, false)
            val reqHeaders = LinkedHashMap<String, String>()
            try {
                val jsonObject = JSONObject(pb.ext)
                val headerMap = PlaybackController.extractHeaders(jsonObject)
                if (headerMap != null) {
                    for (key in headerMap.keys) {
                        val value = headerMap[key] ?: continue
                        if (!HeaderGuard.isSendable(key, value)) {
                            AppLog.i("echo-ext-header-skip:$key")
                            continue
                        }
                        reqHeaders[key] = value
                    }
                }
            } catch (e: Throwable) {
                AppLog.e("PlayUrlResolver", e)
            }
            val view = host.view()
            val web = webUrl
            val requestUrl = pb.url + (if (view == null) web else view.encodeUrl(requireNotNull(web)))
            jsonJob = requestScope.launch {
                val json = try {
                    Http.get(requestUrl) {
                        for ((key, value) in reqHeaders) headers(key, value)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    errorWithRetry(str(R.string.player_parse_error), false)
                    return@launch
                }
                if (!isParseResultCurrent(gen)) return@launch
                try {
                    val rs = requireNotNull(withContext(Dispatchers.IO) { jsonParse(web, json) })
                    if (!isParseResultCurrent(gen)) return@launch
                    val headers = PlaybackController.extractHeaders(rs)
                    if (rs.optInt("parse", 0) == 1) {
                        host.setWebHeaderMap(headers)
                        if (headers != null) {
                            host.setWebUserAgent(PlaybackController.headerValue(headers, "user-agent"))
                            host.webUserAgent()?.let { host.setWebUserAgent(it.trim { it <= ' ' }) }
                        }
                        loadWebView(DefaultConfig.checkReplaceProxy(rs.getString("url")))
                    } else {
                        if (host.view() != null) host.playUrl(gen, rs.getString("url"), headers)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    AppLog.e("PlayUrlResolver", e)
                    errorWithRetry(str(R.string.player_parse_error), false)
                }
            }
        } else if (pb.type == 2) {
            host.view()?.showTip(str(R.string.player_resolving_url), true, false)
            val jxs = LinkedHashMap<String, String>()
            for (p in ApiConfig.get().parseBeanList) {
                if (p.type == 1) {
                    val name = p.name
                    val mixUrl = p.mixUrl()
                    if (name != null && mixUrl != null) jxs[name] = mixUrl
                }
            }
            val input = webUrl ?: return
            resolveExtension(gen) { ApiConfig.get().jsonExt(requireNotNull(pb.url), jxs, input) }
        } else if (pb.type == 3) {
            parseMix(pb, false, gen)
        }
    }

    private fun errorWithRetry(err: String, finish: Boolean) {
        host.view()?.showErrorWithRetry(err, finish)
    }

    private fun parseMix(pb: ParseBean, isSuper: Boolean, gen: Int) {
        host.view()?.showTip(str(R.string.player_resolving_url), true, false)
        val jxs = LinkedHashMap<String, HashMap<String, String>>()
        var extendName = ""
        for (p in ApiConfig.get().parseBeanList) {
            val data = HashMap<String, String>()
            p.url?.let { data["url"] = it }
            if (p.url == pb.url) {
                extendName = p.name ?: ""
            }
            data["type"] = p.type.toString()
            p.ext?.let { data["ext"] = it }
            val name = p.name
            if (name != null) {
                jxs[name] = data
            }
        }
        val input = webUrl ?: return
        val flag = parseFlag.orEmpty()
        if (isSuper) {
            startRace(gen, flag, input, jxs)
            return
        }
        resolveExtension(gen) {
            ApiConfig.get().jsonExtMix(flag + "111", requireNotNull(pb.url), extendName, jxs, input)
        }
    }

    private fun resolveExtension(gen: Int, resolve: () -> JSONObject?) {
        parseHandler.sendEmptyMessageDelayed(MSG_PARSE_TIMEOUT, PARSE_TIMEOUT_MS)
        jsonJob = requestScope.launch {
            val result = try {
                runInterruptible(extensionWorkers) { resolve() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                AppLog.d("PlayUrlResolver", "extension error: ${e.javaClass.simpleName}")
                null
            }
            if (!isParseResultCurrent(gen)) return@launch
            val bridge = host.view()?.takeIf { it.isPageAlive() } ?: return@launch
            cancelParseTimeout()
            if (result == null || result.optString("url").isBlank()) {
                errorWithRetry(str(R.string.player_parse_error), false)
            } else if (result.optInt("parse", 0) == 1) {
                val headers = PlaybackController.extractHeaders(result)
                if (headers != null) host.setWebHeaderMap(headers)
                val ua = result.optString("ua").ifBlank { PlaybackController.headerValue(headers, "user-agent").orEmpty() }
                if (ua.isNotBlank()) host.setWebUserAgent(ua.trim())
                bridge.showTip(str(R.string.player_sniffing_url), true, false)
                loadWebView(DefaultConfig.checkReplaceProxy(result.getString("url")))
            } else {
                rsJsonJX(gen, result, false)
            }
        }
    }

    private fun startRace(gen: Int, flag: String, input: String, jxs: LinkedHashMap<String, HashMap<String, String>>) {
        val owner = sourceIdentity()
        val rejected = rejectedParser
        rejectedParser = null
        val scope = 31 * (owner to flag).hashCode() + jxs.hashCode()
        val connected = {
            val network = App.getInstance()?.getSystemService(android.net.ConnectivityManager::class.java)
            network == null || runCatching { network.activeNetwork != null }.getOrDefault(true)
        }
        val round = JsonParallel.Round(scope, connected)
        activeRound = round
        val start = android.os.SystemClock.elapsedRealtime()
        jsonJob = requestScope.launch {
            val targets = withContext(Dispatchers.Default) { SuperParse.buildTargets(jxs, flag, rejected) }
            if (activeRound !== round || !isParseResultCurrent(gen)) return@launch
            val hasWeb = targets.webJx.isNotEmpty()
            var webDone = !hasWeb
            var jsonDone = false
            fun failIfDone() {
                if (jsonDone && webDone && activeRound === round && isParseResultCurrent(gen)) {
                    finishRound()
                    errorWithRetry(str(R.string.player_parse_error), false)
                }
            }
            var opened = false
            fun openWeb() {
                if (opened || !hasWeb || activeRound !== round || !isParseResultCurrent(gen)) return
                opened = true
                host.view()?.showTip(str(R.string.player_super_parsing), true, false)
                if (sysWebView != null) stopLoadWebView(true)
                webSniffGeneration = gen
                val lowMemory = App.getInstance()?.getSystemService(android.app.ActivityManager::class.java)?.isLowRamDevice == true
                webJob = requestScope.launch web@{
                    val race = WebParserRace(scope, webHealth, connected)
                    val match = race.first(targets.webJx, lowMemory) { endpoint ->
                        val name = targets.webNames.getValue(endpoint)
                        name to sniffEndpoint(gen, owner, endpoint + input, jxs[name]?.get("ext"))
                    }
                    if (activeRound !== round || !isParseResultCurrent(gen)) return@web
                    webJob = null
                    webSniffGeneration = -1
                    webDone = true
                    if (match == null) {
                        failIfDone()
                    } else if (loadFoundCount.compareAndSet(0, 1)) {
                        AppLog.i("parse winner=web elapsedMs=${android.os.SystemClock.elapsedRealtime() - start}")
                        finishRound()
                        jsonJob?.cancel()
                        winningParser = match.first
                        host.playUrl(gen, match.second.url, match.second.headers)
                    }
                }
            }
            parseHandler.sendEmptyMessageDelayed(MSG_PARSE_TIMEOUT, PARSE_TIMEOUT_MS)
            val delayed = if (hasWeb) launch {
                delay(round.webDelay(targets.jsonJx))
                openWeb()
            } else null
            val result = withContext(Dispatchers.IO) { round.parse(targets.jsonJx, input) }
            delayed?.cancel()
            if (activeRound !== round || !isParseResultCurrent(gen)) return@launch
            jsonDone = true
            if (result == null) {
                openWeb()
                failIfDone()
                return@launch
            }
            if (loadFoundCount.compareAndSet(0, 1)) {
                AppLog.i("parse winner=json elapsedMs=${android.os.SystemClock.elapsedRealtime() - start}")
                finishRound()
                winningParser = result.optString("jxFrom").takeIf { it in targets.jsonJx }
                rsJsonJX(gen, result, true)
            }
        }
    }

    private fun finishRound() {
        parseHandler.removeMessages(MSG_PARSE_TIMEOUT)
        activeRound?.cancel()
        activeRound = null
        webJob?.cancel()
        webJob = null
    }

    private class SniffResult(val url: String, val headers: HashMap<String, String>)

    private suspend fun sniffEndpoint(gen: Int, owner: String, target: String, ext: String?): SniffResult {
        val bridge = host.view()?.takeIf { it.isPageAlive() } ?: throw CancellationException()
        val result = CompletableDeferred<SniffResult>()
        val web = bridge.newSniffWebView() ?: throw CancellationException()
        try {
            val cookies = profileCookies(web, owner)
            configWebViewSys(web)
            web.webViewClient = SysWebClient(gen, result, cookies)
            val headers = HashMap(ext?.takeIf { it.isNotBlank() }?.let {
                runCatching { PlaybackController.extractHeaders(JSONObject(it)) }.getOrNull()
            }.orEmpty().filter { (k, v) -> HeaderGuard.isSendable(k, v) })
            web.settings.userAgentString = PlaybackController.headerValue(headers, "user-agent") ?: WebViewJs.UaWinChrome
            web.loadUrl(target, headers)
            return result.await()
        } finally {
            result.cancel()
            web.stopLoading()
            destroyWebView(web)
        }
    }

    private fun destroyWebView(web: WebView) {
        (web.parent as? android.view.ViewGroup)?.removeView(web)
        web.clearHistory()
        web.removeAllViews()
        web.destroy()
    }

    private fun rsJsonJX(gen: Int, rs: JSONObject?, isSuper: Boolean) {
        if (!isParseResultCurrent(gen)) return
        val result = rs ?: return
        if (isSuper) {
            if (!result.has("url")) return
            stopLoadWebView(false)
        }
        val headers = PlaybackController.extractHeaders(result)
        val bridge = host.view()
        if (result.has("jxFrom") && bridge != null) {
            val jxFrom = result.optString("jxFrom")
            bridge.runOnUi { if (isParseResultCurrent(gen)) bridge.toast(str(R.string.player_parse_from, jxFrom)) }
        }
        if (bridge != null) host.playUrl(gen, result.optString("url", ""), headers)
    }

    fun loadWebView(url: String?) {
        val owner = sourceIdentity()
        if (sysWebView != null && webOwner != owner) stopLoadWebView(true)
        webOwner = owner
        if (sysWebView == null) {
            initWebView()
        }
        loadUrl(url)
    }

    fun initWebView() {
        val bridge = host.view() ?: return
        sysWebView = bridge.newSniffWebView()
        val web = sysWebView ?: return
        webCookies = profileCookies(web, webOwner ?: sourceIdentity())
        configWebViewSys(web)
    }

    private fun profileCookies(web: WebView, owner: String): CookieManager? {
        return try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                WebViewCompat.setProfile(web, owner)
                WebViewCompat.getProfile(web).cookieManager
            } else CookieManager.getInstance()
        } catch (error: RuntimeException) {
            AppLog.d("PlayUrlResolver", "WebView profile unavailable: ${error.javaClass.simpleName}")
            null
        }
    }

    fun loadUrl(url: String?) {
        val bridge = host.view()
        if (bridge == null || !bridge.isPageAlive()) return
        val gen = parseGeneration.get()
        bridge.runOnUi {
            if (!isParseResultCurrent(gen)) return@runOnUi
            webSniffGeneration = gen
            if (!parseHandler.hasMessages(MSG_PARSE_TIMEOUT)) {
                parseHandler.sendEmptyMessageDelayed(MSG_PARSE_TIMEOUT, PARSE_TIMEOUT_MS)
            }
            sysWebView?.let { web ->
                val target = url ?: return@let
                web.stopLoading()
                web.settings.allowFileAccess = target.startsWith("file://")
                web.settings.allowContentAccess = target.startsWith("content://")
                web.webViewClient = SysWebClient(gen)
                web.settings.userAgentString = host.webUserAgent() ?: WebSettings.getDefaultUserAgent(web.context)
                val headerMap = host.webHeaderMap()
                if (headerMap != null) {
                    web.loadUrl(target, headerMap)
                } else {
                    web.loadUrl(target)
                }
            }
        }
    }

    private fun isSniffRequestOfCurrentRound(): Boolean {
        return webSniffGeneration >= 0 && webSniffGeneration == parseGeneration.get()
    }

    fun stopLoadWebView(destroy: Boolean) {
        webSniffGeneration = -1
        webJob?.cancel()
        webJob = null
        val current = sysWebView ?: return
        val release = Runnable {
            if (current !== sysWebView || webSniffGeneration >= 0) return@Runnable
            sysWebView?.let { web ->
                web.stopLoading()
                web.loadUrl("about:blank")
                if (destroy) {
                    destroyWebView(web)
                    webCookies = null
                    sysWebView = null
                    webSniffGeneration = -1
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) release.run() else parseHandler.post(release)
    }

    fun checkVideoFormat(url: String): Boolean = checkVideoFormat(url, false)

    private fun checkVideoFormat(url: String, mediaRequest: Boolean): Boolean {
        return try {
            if (url.contains("url=http") || url.contains(".html")) {
                return false
            }
            val source = host.sourceBean()
            if (source != null && source.type == 3) {
                val sp = ApiConfig.get().getCSP(source)
                if (sp != null && SpiderReaper.track(sp) { sp.manualVideoCheck() }) {
                    return SpiderReaper.track(sp) { sp.isVideoFormat(url) }
                }
            }
            VideoParseRuler.checkIsVideoForParse(requireNotNull(webUrl), url, mediaRequest)
        } catch (e: Exception) {
            false
        }
    }

    private fun configWebViewSys(webView: WebView?) {
        if (webView == null) {
            return
        }
        webView.isFocusable = false
        webView.isFocusableInTouchMode = false
        webView.clearFocus()
        webView.overScrollMode = View.OVER_SCROLL_ALWAYS
        val bridge = host.view()
        if (bridge == null || !bridge.isPageAlive()) return
        bridge.attachSniffWebView(webView)
        val settings = webView.settings
        settings.setNeedInitialFocus(false)
        settings.allowContentAccess = false
        settings.allowFileAccess = false
        settings.databaseEnabled = true
        settings.domStorageEnabled = true
        settings.javaScriptEnabled = true

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
            settings.mediaPlaybackRequiresUserGesture = false
        }
        settings.blockNetworkImage = true
        settings.useWideViewPort = true
        settings.domStorageEnabled = true
        settings.javaScriptCanOpenWindowsAutomatically = true
        settings.setSupportMultipleWindows(false)
        settings.loadWithOverviewMode = true
        settings.builtInZoomControls = true
        settings.setSupportZoom(false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        }
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.defaultTextEncodingName = "utf-8"
        settings.userAgentString = webView.settings.userAgentString

        webView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean = false

            override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult): Boolean {
                result.confirm()
                return true
            }

            override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult): Boolean {
                result.cancel()
                return true
            }

            override fun onJsPrompt(
                view: WebView,
                url: String,
                message: String,
                defaultValue: String,
                result: JsPromptResult,
            ): Boolean {
                result.cancel()
                return true
            }
        }
        webView.webViewClient = SysWebClient(parseGeneration.get())
        webView.setBackgroundColor(Color.BLACK)
    }

    private inner class SysWebClient(
        private val gen: Int,
        private val pending: CompletableDeferred<SniffResult>? = null,
        private val cookies: CookieManager? = webCookies,
    ) : WebViewClient() {

        @Volatile private var navigation: SniffResult? = null

        private fun current(view: WebView): Boolean =
            gen == webSniffGeneration && isParseResultCurrent(gen) &&
                (pending?.isActive ?: (view === sysWebView))

        private fun reject(view: WebView, reason: ParserHealth.Failure) {
            val result = pending ?: return
            parseHandler.post { if (current(view)) result.completeExceptionally(WebParserRace.EndpointFailure(reason)) }
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (request.isForMainFrame) reject(view, ParserHealth.Failure.HTTP)
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
            if (request.isForMainFrame) {
                reject(view, if (error.errorCode == ERROR_TIMEOUT) ParserHealth.Failure.TIMEOUT else ParserHealth.Failure.IO)
            }
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = false

        override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean = false

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            super.onPageStarted(view, url, favicon)
        }

        override fun onPageFinished(view: WebView, url: String) {
            super.onPageFinished(view, url)
            if (!current(view)) return
            val request = navigation
            if (request != null && request.url == url && view.url == url && !MediaCandidate.known(url) &&
                MediaCandidate.acceptable(url)
            ) {
                view.evaluateJavascript("document.contentType") { value ->
                    if (current(view) && navigation === request && view.url == url &&
                        MediaCandidate.isPlaylistType(value?.trim('"'))
                    ) {
                        requestScope.launch(Dispatchers.IO) {
                            if (navigation === request && current(view)) checkIsVideo(view, url, request.headers, true)
                        }
                    }
                }
            }
            val bridge = host.view()
            if (url != "about:blank" && bridge != null) {
                bridge.evaluateScript(url, view)
            }
        }

        private fun checkIsVideo(view: WebView, url: String, headers: HashMap<String, String>, mediaRequest: Boolean): WebResourceResponse? {
            if (url.endsWith("/favicon.ico")) {
                if (url.startsWith("http://127.0.0.1")) {
                    return WebResourceResponse("image/x-icon", "UTF-8", null)
                }
                return null
            }

            if (gen != webSniffGeneration || !isSniffRequestOfCurrentRound()) {
                return null
            }
            val isFilter = VideoParseRuler.isFilter(requireNotNull(webUrl), url)
            if (isFilter) {
                return null
            }

            val ad: Boolean
            if (!loadedUrls.containsKey(url)) {
                ad = AdBlocker.isAd(url)
                loadedUrls[url] = ad
            } else {
                ad = loadedUrls[url] == true
            }

            if (!ad) {
                if (MediaCandidate.acceptable(url) && checkVideoFormat(url, mediaRequest)) {
                    val bridge = host.view() ?: return null
                    bridge.runOnUi {
                        if (!current(view) || !bridge.isPageAlive()) return@runOnUi
                        val cookie = cookies?.getCookie(url)
                        if (!cookie.isNullOrEmpty() && HeaderGuard.isSendable("Cookie", cookie)) headers["Cookie"] = cookie
                        if (pending != null) {
                            pending.complete(SniffResult(url, headers))
                            return@runOnUi
                        }
                        if (!loadFoundCount.compareAndSet(0, 1)) {
                            if (loadFoundVideoUrls.size < 8 && loadFoundVideoUrlsHeader.putIfAbsent(url, headers) == null)
                                loadFoundVideoUrls.add(url)
                            return@runOnUi
                        }
                        finishRound()
                        jsonJob?.cancel()
                        stopLoadWebView(false)
                        host.playUrl(gen, url, headers)
                    }
                    return AdBlocker.createEmptyResource()
                }
            }

            return if (ad || loadFoundCount.get() > 0) AdBlocker.createEmptyResource() else null
        }

        override fun shouldInterceptRequest(view: WebView, url: String): WebResourceResponse? = null

        @TargetApi(Build.VERSION_CODES.LOLLIPOP)
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = request.url.toString()
            if (!current(view) || request.method != "GET") return null
            if (pending != null && request.isForMainFrame) return null
            val webHeaders = HashMap<String, String>()
            val hds = request.requestHeaders
            if (hds != null && hds.keys.size > 0) {
                for (k in hds.keys) {
                    val value = hds[k] ?: continue
                    val name = k.lowercase()
                    if (name !in excludedHeaders && !name.startsWith("if-") && HeaderGuard.isSendable(k, value)) {
                        webHeaders[k] = value
                    }
                }
            }
            if (request.isForMainFrame) navigation = SniffResult(url, HashMap(webHeaders))
            return checkIsVideo(view, url, webHeaders, !request.isForMainFrame && MediaCandidate.indicatesMedia(webHeaders))
        }
    }

    companion object {
        private val excludedHeaders = setOf("host", "connection", "content-length", "accept-encoding", "transfer-encoding",
            "proxy-authorization", "cookie", "upgrade", "te", "trailer", "range")
        private val extensionWorkers = Dispatchers.IO.limitedParallelism(3)
        private val webHealth = ParserHealth()
        private const val MSG_PARSE_TIMEOUT = 100
        private const val PARSE_TIMEOUT_MS = 20 * 1000L

        @JvmStatic
        private fun str(resId: Int, vararg args: Any?): String {
            val app = App.getInstance() ?: return ""
            return LanguageManager.localized(app).getString(resId, *args)
        }
    }
}
