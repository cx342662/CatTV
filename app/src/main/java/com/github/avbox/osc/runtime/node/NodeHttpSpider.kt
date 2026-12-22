package com.github.avbox.osc.runtime.node

import com.github.catvod.crawler.Spider
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

internal class NodeHttpSpider(
    private val api: String,
    private val extend: String?,
    private val requestClient: OkHttpClient = client,
    private val ensureSession: () -> Pair<Long, Long> = { NodeSourceRuntime.ensureEndpoint(api) },
) : Spider() {
    private val base = api.replaceFirst("cattv-node://", "http://").trimEnd('/')
    private var initialized = false
    private var sessionGeneration: Pair<Long, Long>? = null
    private val activeCalls = java.util.concurrent.ConcurrentHashMap.newKeySet<okhttp3.Call>()

    init {
        val url = base.toHttpUrl()
        require(url.host == "127.0.0.1" && url.encodedPath.startsWith("/spider/")) { "Invalid Cat source endpoint" }
    }

    @Synchronized
    private fun initialize() {
        val generation = ensureSession()
        if (generation != sessionGeneration) {
            initialized = false
            sessionGeneration = generation
        }
        if (initialized) return
        // Some Cat servers implement home/category directly and have no /init route.
        // Treat only that missing route as optional, once per runtime generation.
        try {
            post("init", JSONObject().put("ext", extend.orEmpty()))
        } catch (_: MissingEndpoint) {
            // Let the requested action report its own status.
        }
        initialized = true
    }

    private fun invoke(action: String, args: JSONObject = JSONObject()): String {
        initialize()
        return post(action, args)
    }

    override fun homeContent(filter: Boolean): String = invoke("home", JSONObject().put("filter", filter))
    override fun homeVideoContent(): String = try { invoke("homeVod") } catch (error: MissingEndpoint) {
        try { invoke("homeVideo") } catch (error: MissingEndpoint) { "{\"list\":[]}" }
    }
    override fun categoryContent(tid: String?, pg: String, filter: Boolean, extend: HashMap<String, String>?): String =
        invoke("category", JSONObject().put("id", tid).put("page", pg.toIntOrNull() ?: 1).put("filter", filter).put("filters", JSONObject(extend.orEmpty())))
    override fun detailContent(ids: List<String>?): String = invoke("detail", JSONObject().put("id", JSONArray(ids.orEmpty())))
    override fun searchContent(key: String?, quick: Boolean): String = searchContent(key, quick, "1")
    override fun searchContent(key: String?, quick: Boolean, pg: String?): String =
        invoke("search", JSONObject().put("wd", key).put("quick", quick).put("page", pg?.toIntOrNull() ?: 1))
    override fun playerContent(flag: String?, id: String, vipFlags: List<String>?): String =
        invoke("play", JSONObject().put("flag", flag).put("id", id).put("vipFlags", JSONArray(vipFlags.orEmpty())))
    override fun action(action: String): String = invoke("action", JSONObject().put("action", action))

    override fun cancelByTag() { activeCalls.forEach { it.cancel() } }

    override fun destroy() { cancelByTag() }

    private fun post(action: String, args: JSONObject): String {
        val request = Request.Builder().url("$base/$action").post(args.toString().toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        val call = requestClient.newCall(request)
        activeCalls.add(call)
        try {
        return call.execute().use { response ->
            if (response.code == 404) throw MissingEndpoint(action)
            if (!response.isSuccessful) throw IOException("Cat source $action HTTP ${response.code}")
            val body = response.body ?: throw IOException("Empty Cat source response")
            body.source().apply { request(4 * 1024 * 1024L + 1) }.let { source ->
                if (source.buffer.size > 4 * 1024 * 1024) throw IOException("Cat source response exceeds limit")
                NodeResponseUrls.resolve(source.readUtf8(), base.toHttpUrl().let { "${it.scheme}://${it.host}:${it.port}" })
            }
        }
        } finally { activeCalls.remove(call) }
    }

    private class MissingEndpoint(action: String) : IOException("Cat source endpoint missing: $action")

    companion object {
        private val client = OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY).connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS).callTimeout(65, TimeUnit.SECONDS).build()
    }
}
