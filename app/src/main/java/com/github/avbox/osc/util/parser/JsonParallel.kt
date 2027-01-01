package com.github.avbox.osc.util.parser

import android.util.Base64
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.HeaderGuard
import com.github.avbox.osc.util.RedirectHeaders
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.nio.charset.Charset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

object JsonParallel {
    private val health = ParserHealth()
    private val workers = Executors.newFixedThreadPool(4)
    private val client by lazy {
        OkHttpClient.Builder().addNetworkInterceptor(RedirectHeaders)
            .connectTimeout(4, TimeUnit.SECONDS).readTimeout(6, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS).build()
    }
    private val legacy = AtomicReference<Round?>()

    internal class Round(private val scope: Int, private val connected: () -> Boolean = { true }) {
        private val calls = ConcurrentHashMap.newKeySet<Call>()
        @Volatile private var cancelled = false
        private fun key(target: String) = 31 * scope + target.hashCode()
        fun cancel() {
            cancelled = true
            calls.forEach { it.cancel() }
        }

        fun webDelay(targets: Map<String, String>): Long {
            val best = health.ranked(targets.values.toList(), ::key).firstOrNull() ?: return 0
            return health.fallbackDelay(key(best), com.github.avbox.osc.util.PlaybackPressure.constrained())
        }

        fun parse(targets: Map<String, String>, url: String): JSONObject? {
            val entries = health.ranked(targets.entries.toList()) { key(it.value) }.iterator()
            val pool = ExecutorCompletionService<JSONObject?>(workers)
            val pending = mutableSetOf<java.util.concurrent.Future<JSONObject?>>()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(16)
            try {
                while (!cancelled && System.nanoTime() < deadline) {
                    while (pending.size < 3 && entries.hasNext() && !cancelled) {
                        val (name, target) = entries.next()
                        pending += pool.submit { attempt(name, target, url) }
                    }
                    if (pending.isEmpty()) break
                    val completed = pool.poll(120, TimeUnit.MILLISECONDS) ?: continue
                    pending.remove(completed)
                    val result = completed.get()
                    if (result != null && !cancelled) return result
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (e: java.util.concurrent.ExecutionException) {
                AppLog.d("JsonParallel", "candidate failed: ${e.cause?.javaClass?.simpleName}")
            } finally {
                cancel()
                pending.forEach { it.cancel(true) }
            }
            return null
        }

        private fun attempt(name: String, target: String, input: String): JSONObject? {
            val key = key(target)
            if (cancelled || !health.acquire(key)) return null
            val start = System.nanoTime()
            var reason: ParserHealth.Failure? = ParserHealth.Failure.INVALID
            var call: Call? = null
            try {
                val headers = reqHeader(target)
                val request = Request.Builder().url(requireNotNull(headers.remove("url")) + input)
                headers.forEach { (k,v) -> request.header(k,v) }
                call = client.newCall(request.build())
                calls.add(call)
                if (cancelled) return null
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        reason = ParserHealth.Failure.HTTP
                        return null
                    }
                    val body = response.peekBody(1_048_577)
                    if (body.contentLength() > 1_048_576) return null
                    val result = WebViewJs.jsonParse(input, body.string()) ?: return null
                    if (!MediaCandidate.acceptable(result.optString("url"))) return null
                    reason = null
                    return result.put("jxFrom", name)
                }
            } catch (_: java.io.InterruptedIOException) {
                reason = ParserHealth.Failure.TIMEOUT
            } catch (_: java.io.IOException) {
                reason = ParserHealth.Failure.IO
            } catch (_: Exception) {
                reason = ParserHealth.Failure.INVALID
            } finally {
                if (call != null) calls.remove(call)
                if (cancelled || Thread.currentThread().isInterrupted || call?.isCanceled() == true && reason != ParserHealth.Failure.TIMEOUT ||
                    reason != null && !connected()) health.cancel(key)
                else health.finish(key, (System.nanoTime() - start) / 1_000_000, reason)
            }
            return null
        }
    }

    @JvmStatic
    fun parse(jx: LinkedHashMap<String, String>?, url: String): JSONObject {
        val round = Round(jx.hashCode())
        legacy.getAndSet(round)?.cancel()
        try {
            return round.parse(jx.orEmpty(), url) ?: JSONObject()
        } finally {
            legacy.compareAndSet(round, null)
        }
    }

    @JvmStatic
    fun cancelTasks() {
        legacy.getAndSet(null)?.cancel()
    }

    fun reqHeader(url: String): HashMap<String, String> {
        val reqHeaders = HashMap<String, String>()
        reqHeaders["url"] = url
        if (url.contains("cat_ext")) {
            try {
                val start = url.indexOf("cat_ext=")
                var end = url.indexOf("&", start)
                if (end == -1) end = url.length
                var ext = url.substring(start + 8, end)
                ext = String(Base64.decode(ext, Base64.DEFAULT or Base64.URL_SAFE or Base64.NO_WRAP), Charset.defaultCharset())
                var newUrl = url.substring(0, start)
                if (end < url.length) newUrl += url.substring(end + 1)
                if (newUrl.endsWith("&") || newUrl.endsWith("?")) {
                    newUrl = newUrl.substring(0, newUrl.length - 1)
                }
                val jsonObject = JSONObject(ext)
                if (jsonObject.has("header")) {
                    val headerJson = jsonObject.optJSONObject("header")
                    if (headerJson != null) {
                        val keys = headerJson.keys()
                        while (keys.hasNext()) {
                            val key = keys.next()
                            val value = headerJson.optString(key, "")
                            if (!HeaderGuard.isSendable(key, value)) {
                                AppLog.d("JsonParallel", "drop illegal header: " + key)
                                continue
                            }
                            reqHeaders[key] = value
                        }
                    }
                }
                reqHeaders["url"] = newUrl
            } catch (th: Throwable) {
                AppLog.d("JsonParallel", "cat_ext param decode failed, ignore extended headers")
            }
        }
        return reqHeaders
    }
}
