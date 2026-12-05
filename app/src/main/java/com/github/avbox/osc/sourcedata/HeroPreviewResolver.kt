package com.github.avbox.osc.sourcedata

import com.github.avbox.osc.bean.HeroPreview
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.util.AppLog
import com.google.gson.Gson
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

class HeroPreviewResolver {
    private data class Cached(val value: HeroPreview?, val expires: Long)
    private val cache = LinkedHashMap<String, Cached>()
    private val rejected = LinkedHashSet<String>()

    fun reject(preview: HeroPreview) {
        rejected.add(preview.url)
        while (rejected.size > 16) rejected.remove(rejected.first())
        cache.entries.removeAll { it.value.value?.url == preview.url }
    }

    suspend fun resolve(info: VodInfo): HeroPreview? {
        val key = listOf(info.sourceKey, info.id, info.playFlag, info.playIndex).joinToString("|")
        cache[key]?.takeIf { it.expires > android.os.SystemClock.elapsedRealtime() }?.let { return it.value }
        val lines = info.seriesMap.orEmpty().entries.sortedBy { if (it.key == info.playFlag) 0 else 1 }.take(4)
        val value = withTimeoutOrNull(12000) {
            coroutineScope {
                val results = Channel<HeroPreview?>(lines.size.coerceAtLeast(1))
                val jobs = lines.map { (flag, episodes) ->
                    launch {
                        val url = episodes.getOrNull(info.playIndex)?.url ?: episodes.firstOrNull()?.url
                        results.send(if (url.isNullOrBlank()) null else resolveLine(info.sourceKey, flag, url))
                    }
                }
                var found: HeroPreview? = null
                try {
                    repeat(lines.size) { if (found == null) found = results.receive() }
                    found
                } finally {
                    jobs.forEach { it.cancel() }
                    results.close()
                }
            }
        }
        cache[key] = Cached(value, android.os.SystemClock.elapsedRealtime() + if (value == null) 30000 else 150000)
        while (cache.size > 12) cache.remove(cache.keys.first())
        return value
    }

    private suspend fun resolveLine(source: String?, flag: String?, url: String): HeroPreview? {
        val result = SourceChannel<JSONObject?>()
        val loader = PlayLoader(Gson(), ConcurrentHashMap(), result, SourceChannel())
        return try {
            withTimeoutOrNull(10000) {
                withContext(Dispatchers.Main.immediate) { loader.getPlay(source, flag, null, url, null) }
                val preview = decode(result.flow.first()) ?: return@withTimeoutOrNull null
                preview.takeUnless { it.url in rejected }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.e("HeroPreview", e)
            null
        } finally {
            loader.cancelPlayRequest()
        }
    }

    internal fun decode(result: JSONObject?): HeroPreview? {
        result ?: return null
        val rawUrl = result.optString("url").trim()
        val url = if (rawUrl.startsWith("[")) {
            val array = org.json.JSONArray(rawUrl)
            (0 until array.length()).asSequence().map { array.optString(it) }
                .firstOrNull { it.startsWith("http://") || it.startsWith("https://") }.orEmpty()
        } else rawUrl
        val direct = Regex("(?i)\\.(m3u8|mp4|mkv|webm|ts|mov)([?#].*)?$").containsMatchIn(url)
        if (!direct && (result.optInt("parse", 1) != 0 || result.optInt("jx", 0) != 0)) return null
        if (!(url.startsWith("https://") || url.startsWith("http://")) || url.any { it <= ' ' }) return null
        val raw = result.opt("header")
        val headers = if (raw is JSONObject) raw else if (raw is String && raw.startsWith("{")) JSONObject(raw) else JSONObject()
        val safe = headers.keys().asSequence().mapNotNull { name ->
            val value = headers.optString(name)
            if (name.isNotEmpty() && name.all { it.code in 33..126 && it != ':' } && value.all { it == '\t' || it.code in 32..126 }) name to value else null
        }.toMap()
        return HeroPreview(url, safe)
    }
}
