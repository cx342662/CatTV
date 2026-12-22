package com.github.avbox.osc.api

import android.text.TextUtils

import androidx.collection.ArrayMap

import com.github.catvod.crawler.js.Trans
import com.github.catvod.net.OkHttp
import com.github.avbox.osc.R
import com.github.avbox.osc.base.App
import com.github.avbox.osc.bean.DanmuSearchResult
import com.github.avbox.osc.util.DanmuSettingsState
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.LanguageManager
import com.github.avbox.osc.util.RegexUtils

import org.json.JSONArray
import org.json.JSONObject

import java.io.IOException
import java.net.URLEncoder
import java.util.ArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response

class DanmakuApi {

    class DanmakuException(message: String) : Exception(message)

    private class EpisodeList(@JvmField val episodes: JSONArray?, @JvmField val isMovie: Boolean)

    private class EpisodeMatch(@JvmField val id: String, @JvmField val title: String, @JvmField val number: Int)

    companion object {

        private fun str(resId: Int, vararg args: Any?): String {
            val app = App.getInstance()
            return if (app == null) "" else LanguageManager.localized(app).getString(resId, *args)
        }

        private val TAG = DanmakuApi::class.java.simpleName
        private const val BUILTIN_API = "https://logvardanmu.konfan.cn/87654321"
        private val BUILTIN_TIMEOUT = TimeUnit.SECONDS.toMillis(20)
        private const val BUILTIN_MAX_RETRY = 1
        private const val EPISODE_QUERY_NUMBER = 0
        private const val EPISODE_QUERY_EMPTY = 1
        private val searchSeq = AtomicInteger()

        @JvmStatic
        fun canSearch(): Boolean = DanmuSettingsState.config.open

        @JvmStatic
        fun isUseDefault(): Boolean {
            return KV.get(KVKeys.DANMU_API_USE_DEFAULT, false)
        }

        @JvmStatic
        suspend fun search(name: String?, episode: String?, pageUrl: String? = null, allowRemote: Boolean = true): String? =
            nextComments(name, episode, pageUrl, allowRemote, emptySet())?.content

        internal suspend fun nextComments(
            name: String?, episode: String?, pageUrl: String?, allowRemote: Boolean, tried: Set<CommentRoute>,
        ): AutoComments? {
            val seq = searchSeq.get()
            return withContext(Dispatchers.IO) {
                val title = name.orEmpty().trim()
                val page = PlatformPage.parse(pageUrl)
                val configured = getApiUrl()
                if (title.isBlank() && page == null) return@withContext null
                val localEndpoint = CommentEndpoint { com.github.avbox.osc.runtime.node.LogVar.endpoint() }
                val order = commentRoutes(DanmuSettingsState.config.autoOrder, true, allowRemote,
                    normalizeBaseUrl(configured) != normalizeBaseUrl(BUILTIN_API), tried)
                val attempted = tried.toMutableSet()
                for (route in order) {
                    ensureCurrent(seq)
                    attempted += route
                    val local = localEndpoint.forRoute(route, page != null, title.isNotEmpty())
                    ensureCurrent(seq)
                    val result = when (route) {
                        CommentRoute.LOCAL_PAGE -> if (local != null && page != null) localPageComments(local, page, seq) else null
                        CommentRoute.DIRECT -> if (page != null && page.video.isNotEmpty()) {
                            attempt(seq, 6500L) { platformComments(page, configured, seq, directOnly = true) }
                        } else null
                        CommentRoute.LOCAL_NAME -> if (local != null && title.isNotEmpty()) attempt(seq, 11500L) {
                            val file = android.net.Uri.parse(pageUrl.orEmpty()).lastPathSegment.orEmpty()
                            attempt(seq, 3500L) { matchFile(local, file, title, episode.orEmpty(), seq) }
                                ?: searchLocal(local, title, episode.orEmpty(), seq)
                        } else null
                        CommentRoute.PLATFORM -> attempt(seq, 11000L) {
                            val found = page ?: attempt(seq, 5500L) {
                                VarietyDanmu.lookup(title, episode.orEmpty()) { request ->
                                    awaitResponse(refClient.newCall(request), seq).use { response ->
                                        if (!response.isSuccessful) throw IOException("MediaRef HTTP " + response.code)
                                        val bytes = response.peekBody(2097153L).bytes()
                                        require(bytes.size <= 2097152)
                                        bytes.decodeToString()
                                    }
                                }
                            }
                            if (found == null) null else platformComments(found, configured, seq, remoteOnly = page != null)
                        }
                        CommentRoute.CUSTOM, CommentRoute.BUILTIN -> if (title.isBlank()) null else attempt(seq, 9500L) {
                            val endpoint = if (route == CommentRoute.CUSTOM) configured else BUILTIN_API
                            if (!hasPlaceholder(endpoint) && !isDanmakuSearchApi(endpoint)) {
                                searchBuiltin(endpoint, title, episode, seq)
                            } else searchRemote(endpoint, title, episode, seq)
                        }
                    }
                    if (!result.isNullOrBlank()) return@withContext AutoComments(result, attempted.toSet())
                }
                null
            }
        }

        private suspend fun <T> attempt(seq: Int, ms: Long, block: suspend () -> T?): T? {
            ensureCurrent(seq)
            return try {
                kotlinx.coroutines.withTimeoutOrNull(ms) { block() }.also { ensureCurrent(seq) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureCurrent(seq)
                AppLog.d("DanmakuApi", "danmu source unavailable: " + e.javaClass.simpleName)
                null
            }
        }

        private suspend fun localPageComments(base: String, page: PlatformPage, seq: Int): String? =
            attempt(seq, 6000L) {
                val url = "$base/api/v2/comment?url=" + encode(page.url) + "&format=json"
                commentJsonToXml(requestText(commentCall(url), seq, true)).ifBlank { null }
            }

        internal suspend fun searchLocal(base: String, title: String, episode: String, seq: Int = searchSeq.get()): String? {
            val query = Trans.t2s(title) ?: title
            val label = Trans.t2s(episode) ?: episode
            val body = requestText(commentCall("$base/api/v2/search/episodes?anime=" + encode(query)), seq, true)
            for (match in DanmuMatches.select(body, query, label).take(3)) {
                val xml = attempt(seq, 8500L) {
                    loadBuiltinComment(base, query, label, EpisodeMatch(match.id, match.label, match.number), seq)
                }
                if (!xml.isNullOrBlank()) return xml
            }
            return null
        }

        private val localClient by lazy {
            okhttp3.OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY)
                .followRedirects(false).followSslRedirects(false)
                .connectTimeout(2, TimeUnit.SECONDS).readTimeout(14, TimeUnit.SECONDS).build()
        }

        private fun commentCall(url: String): Call {
            val client = if (url.startsWith("http://127.0.0.1:")) localClient else OkHttp.client(BUILTIN_TIMEOUT)
            return OkHttp.newCall(client, url, TAG)
        }

        private val refClient by lazy { okhttp3.OkHttpClient.Builder().followRedirects(false)
            .callTimeout(5,java.util.concurrent.TimeUnit.SECONDS).build() }

        private suspend fun matchFile(base:String,file:String,name:String,episode:String,seq:Int):String? {
            val title=name.trim()
            if(title.length<2 || !file.startsWith(title,true) || file.length>200 ||
                !Regex("""[\p{L}\p{N} ._()【】·-]+\.(mkv|mp4|avi|mov)""",RegexOption.IGNORE_CASE).matches(file)) return null
            val body=requestText(commentCall("$base/api/v2/match?fileName=" + encode(file)), seq, true)
            val json=JSONObject(body)
            if(!json.optBoolean("isMatched")) return null
            val row=json.optJSONArray("matches")?.optJSONObject(0) ?: return null
            if(!row.optString("animeTitle").substringBefore("(").substringBefore("【").trim().equals(title,true)) return null
            val id=row.optString("episodeId")
            val label=row.optString("episodeTitle")
            val number=extractNumber(episode)
            if(!id.matches(Regex("[0-9]+")) || !com.github.avbox.osc.bean.DanmuEpisodeNumber.acceptsFile(title,file,episode,row.optString("animeTitle"),label)) return null
            return loadBuiltinComment(base,title,episode,EpisodeMatch(id,label,number),seq)
        }

        private suspend fun platformComments(page: PlatformPage, endpoint: String, seq: Int,
                                             directOnly: Boolean = false, remoteOnly: Boolean = false): String? {
            suspend fun get(url: String): String {
                val call = OkHttp.newCall(OkHttp.client(6000L), url, TAG)
                return awaitResponse(call, seq).use {
                    ensureCurrent(seq)
                    if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
                    val bytes = it.peekBody(4194305L).bytes()
                    if (bytes.size > 4194304) throw IOException("oversized comment response")
                    String(bytes, Charsets.UTF_8)
                }
            }
            try {
                if (!remoteOnly) PlatformDanmu.direct(page, ::get)?.let { return it }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { ensureCurrent(seq) }
            if (directOnly) return null
            for (base in listOf(endpoint, BUILTIN_API).filter { !hasPlaceholder(it) && it.startsWith("https://") && !it.contains("?") }
                .map { normalizeBaseUrl(it.trimEnd('/').removeSuffix("/danmaku")) }.distinct()) {
                try {
                    val body = get("$base/api/v2/comment?url=" + encode(page.url) + "&format=json")
                    val xml = if (body.contains("<d p=") && body.contains("</i>")) body else commentJsonToXml(body)
                    if (xml.isNotBlank()) return xml
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { ensureCurrent(seq) }
            }
            return null
        }

        @JvmStatic
        suspend fun searchList(name: String?, episode: String?, builtin: Boolean = false): List<DanmuSearchResult> {
            // Browsing the list must not abort an in-flight automatic match.
            val seq = searchSeq.get()
            return withContext(Dispatchers.IO) {
                PlatformPage.parse(name)?.let { page ->
                    return@withContext listOf(DanmuSearchResult(page.label + " · 播放页弹幕", page.url, true))
                }
                val apiUrl = if (builtin) BUILTIN_API else getApiUrl()
                val local = com.github.avbox.osc.runtime.node.LogVar.endpoint()
                var error: Exception? = null
                var answered = false
                val sources = if (builtin || apiUrl == BUILTIN_API) listOfNotNull(local, BUILTIN_API)
                    else listOfNotNull(apiUrl, local, BUILTIN_API).distinctBy(::normalizeBaseUrl)
                for (endpoint in sources) {
                    ensureCurrent(seq)
                    try {
                        val hits = kotlinx.coroutines.withTimeoutOrNull(11000L) {
                            if (hasPlaceholder(endpoint) || isDanmakuSearchApi(endpoint)) {
                                parseSearchList(requestText(newCall(endpoint, name, episode), seq, true))
                            } else searchBuiltinList(endpoint, name, seq)
                        } ?: throw IOException("弹幕搜索超时")
                        answered = true
                        if (hits.isNotEmpty()) {
                            if (endpoint == local) hits.forEach { it.localQuery = name.orEmpty() }
                            return@withContext hits
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        ensureCurrent(seq)
                        error = e
                    }
                }
                if (!answered && error != null) throw DanmakuException(errorMessage(error))
                emptyList()
            }
        }

        @JvmStatic
        suspend fun loadSearchResult(result: DanmuSearchResult?): String {
            val seq = nextSearch()
            if (result == null || TextUtils.isEmpty(result.url)) throw DanmakuException(str(R.string.danmu_url_empty))
            if (!result.isBuiltIn) return result.url
            PlatformPage.parse(result.url)?.let { page ->
                return withContext(Dispatchers.IO) {
                    com.github.avbox.osc.runtime.node.LogVar.endpoint()?.let { localPageComments(it, page, seq) }
                        ?: platformComments(page, getApiUrl(), seq)
                }
                    ?: throw DanmakuException("该播放页未返回弹幕，请尝试片名搜索")
            }
            return withContext(Dispatchers.IO) {
                val body = try {
                    val target=result.localQuery?.let { query ->
                        val base=com.github.avbox.osc.runtime.node.LogVar.endpoint()
                            ?: throw DanmakuException("本地弹幕服务不可用，请重新搜索")
                        if(result.url.startsWith("$base/")) result.url
                        else searchBuiltinList(base,query,seq).singleOrNull { it.name==result.name }?.url
                            ?: throw DanmakuException("弹幕结果已过期，请重新搜索")
                    } ?: result.url
                    requestText(commentCall(target), seq, true)
                } catch (e: CancellationException) {
                    throw e
                } catch (th: Throwable) {
                    ensureCurrent(seq)
                    throw DanmakuException(errorMessage(th))
                }
                val danmu = try {
                    commentJsonToXml(body)
                } catch (th: Throwable) {
                    ensureCurrent(seq)
                    throw DanmakuException(errorMessage(th))
                }
                if (TextUtils.isEmpty(danmu)) throw DanmakuException(str(R.string.danmu_content_empty))
                danmu
            }
        }

        private suspend fun searchRemote(apiUrl: String, name: String?, episode: String?, seq: Int): String? {
            val call = newCall(apiUrl, name, episode)
            val body = try {
                requestText(call, seq)
            } catch (e: IOException) {
                ensureCurrent(seq)
                AppLog.e("echo-danmaku search error: " + e.message)
                return null
            }
            return try {
                com.github.avbox.osc.bean.DanmuSearchResponse.resolve(body, call.request().url.toString()).ifEmpty { null }
            } catch (th: Throwable) {
                ensureCurrent(seq)
                AppLog.e("echo-danmaku search parse error: " + th.message)
                null
            }
        }

        @JvmStatic
        fun cancel() {
            searchSeq.incrementAndGet()
            OkHttp.cancel(TAG)
            OkHttp.cancel(localClient, TAG)
        }

        private suspend fun searchBuiltinList(apiUrl: String, name: String?, seq: Int): List<DanmuSearchResult> {
            val baseUrl = normalizeBaseUrl(apiUrl)
            val searchUrl = baseUrl + "/api/v2/search/episodes?anime=" + encode(Trans.t2s(name ?: ""))
            val body = requestText(commentCall(searchUrl), seq, true)
            return parseBuiltinSearchList(body, baseUrl)
        }

        private suspend fun searchBuiltin(apiUrl: String, name: String?, episode: String?, seq: Int): String? {
            return searchBuiltin(apiUrl, name, episode, seq, EPISODE_QUERY_NUMBER)
        }

        private suspend fun searchBuiltin(apiUrl: String, name: String?, episode: String?, seq: Int, queryMode: Int): String? {
            val baseUrl = normalizeBaseUrl(apiUrl)
            val simpleName = Trans.t2s(name ?: "") ?: ""
            val simpleEpisode = Trans.t2s(episode ?: "") ?: ""
            val episodeQuery = getEpisodeQuery(simpleEpisode, queryMode)
            val searchUrl = baseUrl + "/api/v2/search/episodes?anime=" + encode(simpleName) +
                    (if (TextUtils.isEmpty(episodeQuery)) "" else "&episode=" + encode(episodeQuery))
            val body = try {
                builtinSearchText(searchUrl, seq)
            } catch (e: IOException) {
                AppLog.e("echo-danmaku builtin search error: " + e.javaClass.simpleName)
                return searchBuiltinAnime(baseUrl, simpleName, simpleEpisode, seq)
            }
            val episodeMatch = try {
                findEpisodeFromSearchEpisodes(body, simpleEpisode)
            } catch (th: Throwable) {
                AppLog.e("echo-danmaku builtin episode parse error: " + th.javaClass.simpleName)
                val nextMode = nextEpisodeQueryMode(simpleEpisode, queryMode)
                return if (nextMode >= 0) searchBuiltin(apiUrl, name, episode, seq, nextMode)
                else searchBuiltinAnime(baseUrl, simpleName, simpleEpisode, seq)
            }
            if (episodeMatch != null && !TextUtils.isEmpty(episodeMatch.id)) {
                return loadBuiltinComment(baseUrl, simpleName, simpleEpisode, episodeMatch, seq)
            }
            if (isSearchEpisodesMovieResult(body)) {
                AppLog.i("echo-danmaku builtin movie result not matched, skip anime fallback")
                return null
            }
            val nextMode = nextEpisodeQueryMode(simpleEpisode, queryMode)
            if (nextMode >= 0) return searchBuiltin(apiUrl, name, episode, seq, nextMode)
            AppLog.i("echo-danmaku builtin episode not matched, title: " + safeLog(simpleName) + ", episode: " + safeLog(simpleEpisode))
            return searchBuiltinAnime(baseUrl, simpleName, simpleEpisode, seq)
        }

        private suspend fun builtinSearchText(url: String, seq: Int): String {
            var attempt = 0
            while (true) {
                try {
                    return requestText(OkHttp.newCall(OkHttp.client(BUILTIN_TIMEOUT), url, TAG), seq)
                } catch (e: IOException) {
                    ensureCurrent(seq)
                    if (attempt >= BUILTIN_MAX_RETRY || e.message?.contains("502") == true) throw e
                    AppLog.e("echo-danmaku builtin search error: " + e.javaClass.simpleName + ", retry later")
                    delay(1500L * (attempt + 1))
                    attempt += 1
                }
            }
        }

        private suspend fun searchBuiltinAnime(baseUrl: String, name: String, episode: String, seq: Int): String? {
            val searchUrl = baseUrl + "/api/v2/search/anime?keyword=" + encode(name)
            val body = try {
                requestText(OkHttp.newCall(OkHttp.client(BUILTIN_TIMEOUT), searchUrl, TAG), seq)
            } catch (e: IOException) {
                AppLog.e("echo-danmaku builtin anime error: " + e.javaClass.simpleName)
                return null
            }
            val animeId = try {
                findAnimeId(body)
            } catch (th: Throwable) {
                AppLog.e("echo-danmaku builtin anime parse error: " + th.javaClass.simpleName)
                return null
            }
            if (TextUtils.isEmpty(animeId)) return null
            return loadBuiltinBangumi(baseUrl, animeId, episode, seq)
        }

        private suspend fun loadBuiltinBangumi(baseUrl: String, animeId: String, episode: String, seq: Int): String? {
            val bangumiUrl = baseUrl + "/api/v2/bangumi/" + animeId
            val body = try {
                requestText(OkHttp.newCall(OkHttp.client(BUILTIN_TIMEOUT), bangumiUrl, TAG), seq)
            } catch (e: IOException) {
                AppLog.e("echo-danmaku builtin bangumi error: " + e.javaClass.simpleName)
                return null
            }
            val episodeMatch = try {
                findEpisode(body, episode)
            } catch (th: Throwable) {
                AppLog.e("echo-danmaku builtin bangumi parse error: " + th.javaClass.simpleName)
                return null
            }
            if (episodeMatch == null || TextUtils.isEmpty(episodeMatch.id)) return null
            return loadBuiltinComment(baseUrl, "", episode, episodeMatch, seq)
        }

        private suspend fun loadBuiltinComment(baseUrl: String, title: String, episode: String, episodeMatch: EpisodeMatch, seq: Int): String? {
            val commentUrl = baseUrl + "/api/v2/comment/" + episodeMatch.id + "?format=json"
            AppLog.i("echo-danmaku builtin load title: " + safeLog(title) +
                    ", request episode: " + safeLog(episode) +
                    ", matched episode: " + safeLog(episodeMatch.title) +
                    ", matched number: " + episodeMatch.number +
                    ", episodeId: " + episodeMatch.id)
            val body = try {
                requestText(commentCall(commentUrl), seq, true)
            } catch (e: IOException) {
                AppLog.e("echo-danmaku builtin comment error: " + e.javaClass.simpleName)
                return null
            }
            val xml = try {
                commentJsonToXml(body)
            } catch (th: Throwable) {
                AppLog.e("echo-danmaku builtin comment parse error: " + th.javaClass.simpleName)
                return null
            }
            return xml.ifEmpty { null }
        }

        private fun nextSearch(): Int {
            val seq = searchSeq.incrementAndGet()
            OkHttp.cancel(TAG)
            OkHttp.cancel(localClient, TAG)
            return seq
        }

        private fun ensureCurrent(seq: Int) {
            if (seq != searchSeq.get()) throw CancellationException("danmaku search superseded")
        }

        private suspend fun requestText(call: Call, seq: Int, checkStatus: Boolean = false): String {
            var attempt = 0
            while (true) {
                val request = if (attempt == 0) call else call.clone()
                awaitResponse(request, seq).use {
                    ensureCurrent(seq)
                    if (it.code !in 502..504) {
                        if (checkStatus && !it.isSuccessful) throw IOException("HTTP " + it.code)
                        return it.body.string()
                    }
                    if (it.code == 502 || attempt >= 1 || call.request().method != "GET")
                        throw IOException("弹幕服务暂时不可用（HTTP ${it.code}）")
                }
                kotlinx.coroutines.delay(500L * ++attempt)
                ensureCurrent(seq)
            }
        }

        private suspend fun awaitResponse(call: Call, seq: Int): Response {
            ensureCurrent(seq)
            return suspendCancellableCoroutine { cont ->
                cont.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        cont.resumeWithException(e)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        if (!cont.isActive) {
                            response.close()
                            return
                        }
                        cont.resume(response)
                    }
                })
            }
        }

        private fun newCall(apiUrl: String, name: String?, episode: String?): Call {
            var name = Trans.t2s(name ?: "") ?: ""
            var episode = Trans.t2s(episode ?: "") ?: ""
            if (hasPlaceholder(apiUrl)) {
                return OkHttp.newCall(fillPlaceholders(apiUrl, name, episode), TAG)
            }
            val params = ArrayMap<String, String>()
            params["name"] = name
            params["episode"] = episode
            return OkHttp.newCall(apiUrl, OkHttp.toBody(params), TAG)
        }

        @JvmStatic
        fun fillPlaceholders(apiUrl: String, name: String, episode: String): String {
            return apiUrl.replace("{name}", encodePlaceholder(name)).replace("{episode}", encodePlaceholder(episode))
        }

        private fun encodePlaceholder(text: String): String {
            return encode(text).replace("+", "%20")
        }

        fun hasAlternative() = getApiUrl().trimEnd('/') != BUILTIN_API

        private fun getApiUrl(): String {
            if (isUseDefault()) return BUILTIN_API
            val custom = KV.get(KVKeys.DANMU_API, "")
            if (!TextUtils.isEmpty(custom)) return custom.trim { it <= ' ' }
            val config = ApiConfig.get().getDanmaku().trim { it <= ' ' }
            if (!TextUtils.isEmpty(config)) return config
            return BUILTIN_API
        }

        private fun hasPlaceholder(apiUrl: String?): Boolean {
            val text = apiUrl ?: return false
            return text.contains("{name}") || text.contains("{episode}")
        }

        private fun isDanmakuSearchApi(apiUrl: String?): Boolean {
            var url = apiUrl?.trim { it <= ' ' } ?: ""
            while (url.endsWith("/")) url = url.substring(0, url.length - 1)
            return url.endsWith("/danmaku")
        }

        private fun normalizeBaseUrl(apiUrl: String?): String {
            var url = apiUrl?.trim { it <= ' ' } ?: ""
            if (url.endsWith("/")) url = url.substring(0, url.length - 1)
            if (url.endsWith("/api/v2")) url = url.removeSuffix("/api/v2")
            return url
        }

        private fun encode(text: String?): String {
            try {
                return URLEncoder.encode(text ?: "", "UTF-8")
            } catch (th: Throwable) {
                return text ?: ""
            }
        }

        private fun getEpisodeQuery(episode: String, queryMode: Int): String {
            if (queryMode == EPISODE_QUERY_EMPTY) return ""
            val number = extractNumber(episode)
            return if (number > 0) number.toString() else ""
        }

        private fun nextEpisodeQueryMode(episode: String, queryMode: Int): Int {
            if (queryMode == EPISODE_QUERY_NUMBER && !TextUtils.isEmpty(getEpisodeQuery(episode, EPISODE_QUERY_NUMBER))) {
                return EPISODE_QUERY_EMPTY
            }
            return -1
        }

        private fun findAnimeId(body: String): String {
            val obj = JSONObject(body)
            var array = obj.optJSONArray("animes")
            if (array == null) array = obj.optJSONArray("anime")
            if (array == null) array = obj.optJSONArray("data")
            if (array == null || array.length() <= 0) return ""
            val item = array.optJSONObject(0) ?: return ""
            var id = item.optString("animeId", "")
            if (TextUtils.isEmpty(id)) id = item.optString("id", "")
            return id
        }

        private fun findEpisode(body: String, episode: String?): EpisodeMatch? {
            return findEpisode(body, episode, true)
        }

        private fun findEpisode(body: String, episode: String?, allowMovieFallback: Boolean): EpisodeMatch? {
            val obj = JSONObject(body)
            val episodeList = findEpisodeList(obj) ?: return null
            val episodes = episodeList.episodes
            if (episodes == null || episodes.length() <= 0) return null
            val targetNumber = extractNumber(episode)
            var first: EpisodeMatch? = null
            var firstMandarin: EpisodeMatch? = null
            for (i in 0 until episodes.length()) {
                val item = episodes.optJSONObject(i) ?: continue
                val id = firstString(item, "episodeId", "id")
                if (TextUtils.isEmpty(id)) continue
                val title = firstString(item, "episodeTitle", "title", "name")
                val number = parseEpisodeNumber(firstString(item, "episodeNumber", "number", "sort"))
                val match = EpisodeMatch(id, title, number)
                val wantedSeason = com.github.avbox.osc.bean.DanmuEpisodeNumber.season(episode.orEmpty())
                val foundSeason = com.github.avbox.osc.bean.DanmuEpisodeNumber.season(title.orEmpty())
                if (wantedSeason != null && foundSeason != null && wantedSeason != foundSeason) continue
                if (first == null) first = match
                if (firstMandarin == null && isMandarinTitle(title)) firstMandarin = match
                if (!episode.isNullOrEmpty() && !title.isNullOrEmpty() && (title == episode || (targetNumber <= 0 && title.contains(episode)))) {
                    return match
                }
                val labelledNumber = extractNumber(title)
                if (targetNumber > 0 && (if (labelledNumber > 0) labelledNumber else number) == targetNumber) return match
            }
            if (TextUtils.isEmpty(episode)) return first
            if (allowMovieFallback && episodeList.isMovie) return firstMandarin ?: first
            return null
        }

        private fun findEpisodeFromSearchEpisodes(body: String, episode: String?): EpisodeMatch? {
            val match = findEpisode(body, episode, false)
            if (match != null) return match
            val movieFallback = findMovieFallback(JSONObject(body), episode)
            if (movieFallback != null) {
                AppLog.i("echo-danmaku episodes movie fallback episode: " + safeLog(movieFallback.title) + ", episodeId: " + movieFallback.id)
            }
            return movieFallback
        }

        private fun findEpisodeList(obj: JSONObject): EpisodeList? {
            var array = obj.optJSONArray("episodes")
            if (array != null) return EpisodeList(array, isMovieType(obj))
            val bangumi = obj.optJSONObject("bangumi")
            if (bangumi != null) {
                array = bangumi.optJSONArray("episodes")
                if (array != null) return EpisodeList(array, isMovieType(bangumi))
            }
            var animes = obj.optJSONArray("animes")
            if (animes == null) animes = obj.optJSONArray("anime")
            if (animes == null) animes = obj.optJSONArray("data")
            if (animes != null) {
                for (i in 0 until animes.length()) {
                    val item = animes.optJSONObject(i) ?: continue
                    array = item.optJSONArray("episodes")
                    if (array != null && array.length() > 0) return EpisodeList(array, isMovieType(item))
                }
            }
            return null
        }

        private fun isMovieType(obj: JSONObject?): Boolean {
            if (obj == null) return false
            if (isMovieTypeText(obj.optString("type", ""))) return true
            if (isMovieTypeText(obj.optString("typeDescription", ""))) return true
            val bangumi = obj.optJSONObject("bangumi")
            if (bangumi != null && isMovieTypeText(bangumi.optString("type", ""))) return true
            var animes = obj.optJSONArray("animes")
            if (animes == null) animes = obj.optJSONArray("anime")
            if (animes == null) animes = obj.optJSONArray("data")
            if (animes == null) return false
            for (i in 0 until animes.length()) {
                val item = animes.optJSONObject(i)
                if (item != null && isMovieTypeText(item.optString("type", ""))) return true
            }
            return false
        }

        private fun isMovieTypeText(type: String?): Boolean {
            return "\u7535\u5f71" == type
        }

        private fun isMandarinTitle(title: String?): Boolean {
            return !title.isNullOrEmpty() && (title.contains("\u56fd\u8bed") || title.contains("\u666e\u901a\u8bdd"))
        }

        private fun isCantoneseTitle(title: String?): Boolean {
            return !title.isNullOrEmpty() && title.contains("\u7ca4\u8bed")
        }

        private fun prefersCantonese(episode: String?): Boolean {
            return isCantoneseTitle(episode)
        }

        private fun isPreferredLanguageTitle(title: String?, preferCantonese: Boolean): Boolean {
            return if (preferCantonese) isCantoneseTitle(title) else isMandarinTitle(title)
        }

        private fun isSearchEpisodesMovieResult(body: String): Boolean {
            try {
                val obj = JSONObject(body)
                var animes = obj.optJSONArray("animes")
                if (animes == null) animes = obj.optJSONArray("anime")
                if (animes == null) animes = obj.optJSONArray("data")
                if (animes == null) return false
                for (i in 0 until animes.length()) {
                    val anime = animes.optJSONObject(i)
                    if (anime != null && isMovieType(anime) && anime.optJSONArray("episodes") != null) return true
                }
            } catch (ignored: Throwable) {
                AppLog.d("DanmakuApi", "search body parse failed, treat as not movie")
            }
            return false
        }

        private fun findMovieFallback(obj: JSONObject, episode: String?): EpisodeMatch? {
            var animes = obj.optJSONArray("animes")
            if (animes == null) animes = obj.optJSONArray("anime")
            if (animes == null) animes = obj.optJSONArray("data")
            if (animes == null) return null
            val preferCantonese = prefersCantonese(episode)
            var firstMovie: EpisodeMatch? = null
            for (i in 0 until animes.length()) {
                val anime = animes.optJSONObject(i)
                if (anime == null || !isMovieType(anime)) continue
                val episodes = anime.optJSONArray("episodes") ?: continue
                for (j in 0 until episodes.length()) {
                    val item = episodes.optJSONObject(j) ?: continue
                    val id = firstString(item, "episodeId", "id")
                    if (TextUtils.isEmpty(id)) continue
                    val title = firstString(item, "episodeTitle", "title", "name")
                    val match = EpisodeMatch(id, title, parseEpisodeNumber(firstString(item, "episodeNumber", "number", "sort")))
                    if (firstMovie == null) firstMovie = match
                    if (isPreferredLanguageTitle(title, preferCantonese)) return match
                }
            }
            return firstMovie
        }

        private fun parseEpisodeNumber(value: String?): Int {
            try {
                if (value.isNullOrEmpty()) return -1
                return value.toFloat().toInt()
            } catch (th: Throwable) {
                return extractNumber(value)
            }
        }

        private fun extractNumber(text: String?): Int {
            return com.github.avbox.osc.bean.DanmuEpisodeNumber.parse(text)
        }

        private fun commentJsonToXml(body: String): String {
            if (body.trimStart().startsWith("<") && body.contains("<d p=") && body.contains("</i>")) return body
            val comments = com.github.avbox.osc.bean.DanmuJsonReader.read(body, dandanFormat = true)
            if (comments.isEmpty()) return ""
            val builder = StringBuilder()
            builder.append("<i>")
            for (item in comments.distinctBy { it.getParam().substringBefore(',') to it.getText() }) {
                builder.append("<d p=\"").append(escapeXml(item.getParam())).append("\">")
                        .append(escapeXml(item.getText())).append("</d>")
            }
            builder.append("</i>")
            val xml = builder.toString()
            AppLog.i("echo-danmaku builtin xml length: " + xml.length)
            return xml
        }

        private fun firstString(obj: JSONObject, vararg keys: String): String {
            for (key in keys) {
                val value = obj.optString(key, "")
                if (!TextUtils.isEmpty(value)) return value
            }
            return ""
        }

        private fun safeLog(text: String?): String? {
            return if (TextUtils.isEmpty(text)) "" else text
        }

        private fun parseSearchList(body: String?): List<DanmuSearchResult> {
            val results: MutableList<DanmuSearchResult> = ArrayList()
            if (body.isNullOrEmpty()) return results
            val text = body.trim { it <= ' ' }
            if (text.startsWith("[")) {
                appendSearchResults(results, JSONArray(text))
                return results
            }
            if (!text.startsWith("{")) return results
            val obj = JSONObject(text)
            var items = obj.optJSONArray("data")
            if (items == null) items = obj.optJSONArray("list")
            if (items == null) items = obj.optJSONArray("results")
            if (items != null) {
                appendSearchResults(results, items)
                return results
            }
            val url = obj.optString("url", "").trim { it <= ' ' }
            if (!TextUtils.isEmpty(url)) {
                results.add(DanmuSearchResult(firstString(obj, "name", "title"), url, false))
            }
            return results
        }

        private fun appendSearchResults(results: MutableList<DanmuSearchResult>, items: JSONArray) {
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                val url = item.optString("url", "").trim { it <= ' ' }
                if (TextUtils.isEmpty(url)) continue
                val name = firstString(item, "name", "title", "episode", "vod_name")
                results.add(DanmuSearchResult(name, url, false))
            }
        }

        private fun parseBuiltinSearchList(body: String, baseUrl: String): List<DanmuSearchResult> {
            val results: MutableList<DanmuSearchResult> = ArrayList()
            val obj = JSONObject(body)
            appendBuiltinResults(results, baseUrl, obj, "")
            val bangumi = obj.optJSONObject("bangumi")
            if (bangumi != null) appendBuiltinResults(results, baseUrl, bangumi, firstString(bangumi, "animeTitle", "title", "name"))
            appendBuiltinAnimeResults(results, baseUrl, obj.optJSONArray("animes"))
            appendBuiltinAnimeResults(results, baseUrl, obj.optJSONArray("anime"))
            appendBuiltinAnimeResults(results, baseUrl, obj.optJSONArray("data"))
            return results
        }

        private fun appendBuiltinAnimeResults(results: MutableList<DanmuSearchResult>, baseUrl: String, animes: JSONArray?) {
            if (animes == null) return
            for (i in 0 until animes.length()) {
                val anime = animes.optJSONObject(i) ?: continue
                appendBuiltinResults(results, baseUrl, anime, firstString(anime, "animeTitle", "title", "name"))
                val bangumi = anime.optJSONObject("bangumi")
                if (bangumi != null) {
                    appendBuiltinResults(results, baseUrl, bangumi, firstString(anime, "animeTitle", "title", "name"))
                }
            }
        }

        private fun appendBuiltinResults(results: MutableList<DanmuSearchResult>, baseUrl: String, obj: JSONObject, animeName: String) {
            val episodes = obj.optJSONArray("episodes") ?: return
            for (i in 0 until episodes.length()) {
                val episode = episodes.optJSONObject(i) ?: continue
                val id = firstString(episode, "episodeId", "id")
                if (TextUtils.isEmpty(id)) continue
                val episodeName = firstString(episode, "episodeTitle", "title", "name")
                var name = if (TextUtils.isEmpty(animeName)) episodeName else animeName + " " + episodeName
                if (TextUtils.isEmpty(name)) name = id
                val url = baseUrl + "/api/v2/comment/" + id + "?format=json"
                results.add(DanmuSearchResult(name, url, true))
            }
        }

        private fun errorMessage(th: Throwable?): String {
            val message = if (th == null) "" else th.message
            return if (TextUtils.isEmpty(message)) str(R.string.danmu_search_failed) else message ?: ""
        }

        private fun escapeXml(text: String?): String {
            if (text.isNullOrEmpty()) return ""
            return text.replace("&", "&amp;")
                    .replace("\"", "&quot;")
                    .replace("'", "&apos;")
                    .replace(">", "&gt;")
                    .replace("<", "&lt;")
        }

        private fun parseUrl(body: String?): String {
            return com.github.avbox.osc.bean.DanmuSearchResponse.resolve(body)
        }
    }
}

internal enum class CommentRoute { LOCAL_PAGE, DIRECT, LOCAL_NAME, PLATFORM, CUSTOM, BUILTIN }

internal class CommentEndpoint(private val start: suspend () -> String?) {
    private var checked = false
    private var address: String? = null

    suspend fun forRoute(route: CommentRoute, hasPage: Boolean, hasTitle: Boolean): String? {
        val needed = (route == CommentRoute.LOCAL_PAGE && hasPage) ||
            (route == CommentRoute.LOCAL_NAME && hasTitle)
        if (!needed) return null
        if (!checked) {
            address = start()
            checked = true
        }
        return address
    }
}

internal data class AutoComments(val content: String, val attempted: Set<CommentRoute>)

internal fun commentRoutes(
    preference: Int, local: Boolean, remote: Boolean, custom: Boolean, tried: Set<CommentRoute>,
): List<CommentRoute> {
    val order = when (preference) {
        1 -> listOf(CommentRoute.CUSTOM, CommentRoute.BUILTIN)
        2 -> listOf(CommentRoute.LOCAL_PAGE, CommentRoute.LOCAL_NAME)
        else -> emptyList()
    }
    return (order + CommentRoute.entries).distinct().filter {
        it !in tried && when (it) {
            CommentRoute.LOCAL_PAGE, CommentRoute.LOCAL_NAME -> local
            CommentRoute.CUSTOM -> remote && custom
            else -> remote
        }
    }
}
