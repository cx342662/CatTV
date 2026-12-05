package com.github.avbox.osc.util

import com.github.avbox.osc.bean.SourceProbeResult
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
    private val client by lazy {
        OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS).build()
    }

    fun load(): Map<String, SourceProbeResult> = try {
        val json = JSONObject(KV.get(KEY, "{}"))
        json.keys().asSequence().mapNotNull { key ->
            val item = json.optJSONObject(key) ?: return@mapNotNull null
            key to SourceProbeResult(item.optLong("ms"), item.optInt("count"), item.optBoolean("ok"), item.optLong("time"))
        }.toMap()
    } catch (e: Exception) {
        AppLog.e("SourceProbe", e)
        emptyMap()
    }

    fun save(values: Map<String, SourceProbeResult>) {
        val json = JSONObject()
        values.entries.sortedByDescending { it.value.measuredAt }.take(100).forEach { (url, value) ->
            json.put(url, JSONObject().put("ms", value.latencyMs).put("count", value.siteCount)
                .put("ok", value.success).put("time", value.measuredAt))
        }
        KV.put(KEY, json.toString())
    }

    suspend fun probe(url: String, decode: (String) -> String = { it }): SourceProbeResult = withContext(Dispatchers.IO) {
        val started = System.nanoTime()
        try {
            val request = Request.Builder().url(url.substringBefore(";pk;")).get().build()
            val call = client.newCall(request)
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
                val count = countSites(decode(text))
                SourceProbeResult((System.nanoTime() - started) / 1000000, count, true, System.currentTimeMillis())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.e("SourceProbe", e)
            SourceProbeResult(0, 0, false, System.currentTimeMillis())
        }
    }

    internal fun countSites(text: String): Int {
        val content = text.trim().removePrefix("\uFEFF")
        if (content.startsWith("#EXTM3U")) return content.lineSequence().count { it.startsWith("#EXTINF:") }
        val json = JSONObject(content)
        val sites = json.optJSONArray("sites")
        val lives = json.optJSONArray("lives")
        require(sites != null || lives != null) { "Not a source configuration" }
        return sites?.length() ?: lives?.length() ?: 0
    }
}
