package com.github.avbox.osc.util

import com.github.avbox.osc.bean.SourceProbeResult
import com.github.avbox.osc.runtime.node.NodeScriptStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.*
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

object SourceProbe {
    private const val KEY = "config_probe_stats_v1"
    private const val MAX_BYTES = 2097152L
    // A successful subscription load already measured the checksum endpoint.
    // Store timings only. Activation always fetches and verifies the current digest.
    private val loadedChecksums = android.util.LruCache<String, SourceProbeResult>(8)

    internal fun recordChecksumLoad(url: String, latencyMs: Long, measuredAt: Long) {
        loadedChecksums.put(url, SourceProbeResult(latencyMs, -1, true, measuredAt, "CAT"))
    }

    internal fun recentChecksum(url: String, previous: SourceProbeResult?, now: Long): SourceProbeResult? =
        loadedChecksums.get(url)?.takeIf {
            now - it.measuredAt in 0L until 300_000L && (previous == null || previous.measuredAt < it.measuredAt)
        }

    private val client by lazy {
        OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS).build()
    }

    fun load(): Map<String, SourceProbeResult> = try {
        val json = JSONObject(KV.get(KEY, "{}"))
        json.keys().asSequence().mapNotNull { key ->
            val item = json.optJSONObject(key) ?: return@mapNotNull null
            key to SourceProbeResult(item.optLong("ms"), item.optInt("count"), item.optBoolean("ok"), item.optLong("time"), item.optString("kind"),
                SourceIcon.resolve(key, item.optString("icon")))
        }.toMap()
    } catch (e: Exception) {
        AppLog.e("SourceProbe", e)
        emptyMap()
    }

    fun save(values: Map<String, SourceProbeResult>) {
        val json = JSONObject()
        values.entries.sortedByDescending { it.value.measuredAt }.take(100).forEach { (url, value) ->
            json.put(url, JSONObject().put("ms", value.latencyMs).put("count", value.siteCount)
                .put("ok", value.success).put("time", value.measuredAt).put("kind", value.kind).put("icon", value.icon))
        }
        KV.put(KEY, json.toString())
    }

    suspend fun probe(url: String, classify: (String) -> String = { "" }, decode: (String) -> String = { it }): SourceProbeResult = withContext(Dispatchers.IO) {
        val started = System.nanoTime()
        try {
            val request = com.github.avbox.osc.net.sourceRequest(url.substringBefore(";pk;"))
            val http = if (NodeScriptStore.isChecksumUrl(url)) NodeScriptStore.checksums else client
            val call = http.newCall(request)
            val response = suspendCancellableCoroutine<Response> { cont ->
                cont.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (cont.isActive) cont.resumeWithException(e)
                    }
                    override fun onResponse(call: Call, response: Response) {
                        cont.resume(response) { _, value, _ -> value.close() }
                    }
                })
            }
            response.use {
                require(it.isSuccessful) { "Config HTTP ${it.code}" }
                val text = it.peekBody(MAX_BYTES + 1).string()
                require(text.toByteArray().size <= MAX_BYTES) { "Config exceeds probe limit" }
                val checksum = com.github.avbox.osc.runtime.node.NodeSourceRuntime.isChecksumSource(url, text)
                val body = if (checksum) text else decode(text)
                val (count, icon) = if (checksum) -1 to "" else sourceInfo(body, it.request.url.toString())
                SourceProbeResult((System.nanoTime() - started) / 1000000, count, true, System.currentTimeMillis(),
                    classify(body), icon)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.e("SourceProbe", e)
            SourceProbeResult(0, 0, false, System.currentTimeMillis())
        }
    }

    internal fun countSites(text: String): Int = sourceInfo(text, "").first

    internal fun sourceInfo(text: String, base: String): Pair<Int, String> {
        val content = text.trim().removePrefix("\uFEFF")
        if (content.startsWith("#EXTM3U")) return content.lineSequence().count { it.startsWith("#EXTINF:") } to ""
        val json = JSONObject(content)
        val sites = json.optJSONArray("sites")
        val lives = json.optJSONArray("lives")
        require(sites != null || lives != null) { "Not a source configuration" }
        return (sites?.length() ?: lives?.length() ?: 0) to SourceIcon.of(base, json)
    }
}
