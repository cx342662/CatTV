package com.github.avbox.osc.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.github.avbox.osc.data.AppGraph
import com.github.avbox.osc.data.WatchProgressStore
import com.github.avbox.osc.sourcedata.SourceHelper
import com.github.avbox.osc.sourcedata.SourceViewModel
import com.github.avbox.osc.util.DefaultConfig
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.osc.util.HistoryHelper
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.MD5
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONArray
import org.json.JSONObject

class PreloadCoordinator(
    private val sourceViewModel: SourceViewModel?,
    private val canStart: (Snapshot) -> Boolean,
    private val queueNext: (Snapshot, String, Map<String, String>?, Long) -> Boolean = { _, _, _, _ -> false },
) {

    private fun enabled() = PreloadManagerHolder.enabled() || KV.get(KVKeys.SEAMLESS_NEXT, false)

    class Snapshot(
        @JvmField val context: Context,
        @JvmField val sourceKey: String,
        @JvmField val playFlag: String?,
        @JvmField val currentKey: String?,
        @JvmField val nextKey: String,
        @JvmField val nextUrl: String?,
        @JvmField val nextSubtitleKey: String,
        @JvmField val startSkipMs: Long,
        @JvmField val exoKernel: Boolean,
    )

    private class CachedEntry(val info: JSONObject, val at: Long)

    private val handler = Handler(Looper.getMainLooper())
    private val evaluatePending = AtomicBoolean(false)

    private var requestToken: String? = null
    private var gaveUpKey: String? = null
    private var preloadedKey: String? = null
    private var activeSnapshot: Snapshot? = null
    private var bufferingCooldownUntil = 0L
    private var requestSeq = 0L

    private val cache = LinkedHashMap<String, CachedEntry>()

    fun scheduleEvaluate(snapshot: Snapshot?) {
        if (snapshot == null || !enabled()) {
            AppLog.i("echo-preload-skip: " + if (snapshot == null) "no next episode" else "switch off")
            return
        }
        postEvaluate(snapshot, EVALUATE_DELAY_MS)
    }

    private fun postEvaluate(snapshot: Snapshot, delayMs: Long) {
        if (!evaluatePending.compareAndSet(false, true)) return
        handler.postDelayed({
            evaluatePending.set(false)
            evaluate(snapshot)
        }, delayMs)
    }

    fun invalidate() {
        handler.removeCallbacksAndMessages(null)
        evaluatePending.set(false)
        if (requestToken != null) sourceViewModel?.cancelPreload()
        requestToken = null
        activeSnapshot = null
    }

    fun dropPreloadData() {
        preloadedKey = null
        PreloadManagerHolder.clearAll()
    }

    fun stopSpeculation() {
        invalidate()
        dropPreloadData()
        clearCache()
    }

    fun onMainPlayerBuffering() {
        stopSpeculation()
        bufferingCooldownUntil = android.os.SystemClock.elapsedRealtime() + BUFFERING_COOLDOWN_MS
    }

    fun destroy() {
        invalidate()
        clearCache()
        PreloadManagerHolder.release()
    }

    private fun evaluate(snapshot: Snapshot) {
        if (!enabled()) return
        if (!snapshot.exoKernel) {
            AppLog.i("echo-preload-skip: non-exo kernel")
            return
        }
        val cooldownRemain = bufferingCooldownUntil - android.os.SystemClock.elapsedRealtime()
        if (cooldownRemain > 0) {
            AppLog.i("echo-preload-skip: buffering cooldown, retry in " + cooldownRemain + "ms")
            postEvaluate(snapshot, cooldownRemain)
            return
        }
        if (snapshot.nextKey == snapshot.currentKey) return
        if (gaveUpKey != null && snapshot.currentKey == gaveUpKey) return
        if (snapshot.nextKey == preloadedKey) {
            AppLog.i("echo-preload-skip: already preloaded")
            return
        }
        if (preloadedKey != null) {
            dropPreloadData()
        }
        if (requestToken != null) return
        if (!canStart(snapshot)) {
            postEvaluate(snapshot, BUFFERING_COOLDOWN_MS)
            return
        }
        val nextUrl = snapshot.nextUrl ?: return
        val vm = sourceViewModel ?: return
        activeSnapshot = snapshot
        val token = snapshot.nextKey + PRELOAD_KEY_SUFFIX + (++requestSeq)
        requestToken = token
        vm.getPlayForPreload(
            snapshot.sourceKey,
            snapshot.playFlag,
            token,
            nextUrl,
            snapshot.nextSubtitleKey + PRELOAD_KEY_SUFFIX,
        )
    }

    suspend fun handlePreloadResult(info: JSONObject?) {
        val snapshot = activeSnapshot
        val token = requestToken
        if (snapshot == null || token == null) return
        if (info != null && token != info.optString("proKey", "")) return
        requestToken = null
        if (info == null) {
            gaveUp(snapshot)
            return
        }
        val msg = info.optString("msg", "")
        val parse = info.optString("parse", "1") == "1"
        val jx = info.optString("jx", "0") == "1"
        val playUrl = info.optString("playUrl", "")
        val rawUrl = info.opt("url")
        val url = if (rawUrl is JSONArray) {
            rawUrl.toString()
        } else if (rawUrl == null) {
            ""
        } else {
            rawUrl.toString()
        }
        if (parse || jx || playUrl.isNotEmpty() || msg.isNotEmpty() ||
            url.isEmpty() ||
            url.startsWith("[") ||
            url.startsWith("data:application")
        ) {
            val reason = if (parse) {
                "parse=1"
            } else if (jx) {
                "jx=1"
            } else if (playUrl.isNotEmpty()) {
                "playUrl"
            } else if (msg.isNotEmpty()) {
                "message"
            } else if (url.isEmpty()) {
                "empty url"
            } else if (url.startsWith("[")) {
                "array url"
            } else {
                "data: url"
            }
            AppLog.i("echo-preload-giveup: " + reason)
            gaveUp(snapshot)
            return
        }
        if (isLocalProxyUrl(url)) {
            AppLog.i("echo-preload-giveup: local proxy url")
            gaveUp(snapshot)
            return
        }
        if (url.contains(".m3u8", ignoreCase = true) &&
            KV.get(KVKeys.M3U8_PURIFY, false) &&
            !DefaultConfig.noAd(snapshot.playFlag)
        ) {
            AppLog.i("echo-preload-giveup: m3u8 purify on")
            gaveUp(snapshot)
            return
        }
        val headers = extractHeaders(info)
        var startPos = snapshot.startSkipMs
        if (!HistoryHelper.isIncognito()) {
            try {
                val history = WatchProgressStore.submitAndAwait {
                    AppGraph.cacheRepository.get(MD5.string2MD5(snapshot.nextKey))
                }
                var rec = 0L
                if (history is Long) {
                    rec = history
                } else if (history is String) {
                    rec = history.toLong()
                }
                startPos = maxOf(startPos, rec)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (ignored: Exception) {
                AppLog.d("PreloadCoordinator", "read saved progress failed, use snapshot start")
            }
        }
        if (activeSnapshot !== snapshot || !enabled()) return
        if (PreloadCachePolicy.urlExpiresSoon(url, System.currentTimeMillis())) {
            gaveUp(snapshot)
            return
        }
        if (!canStart(snapshot)) {
            postEvaluate(snapshot, BUFFERING_COOLDOWN_MS)
            return
        }
        preloadedKey = snapshot.nextKey
        try {
            info.put("proKey", snapshot.nextKey)
            info.put("subtKey", snapshot.nextSubtitleKey)
        } catch (ignored: Throwable) {
            AppLog.d("PreloadCoordinator", "mark preload result keys failed")
        }
        putCache(snapshot.nextKey, info)
        if (KV.get(KVKeys.SEAMLESS_NEXT, false) && queueNext(snapshot, url, headers, startPos)) return
        if (!PreloadManagerHolder.enabled()) return
        PreloadManagerHolder.preload(snapshot.context, url, headers, startPos)
        watchPreload(handler, active = {
            activeSnapshot === snapshot && preloadedKey == snapshot.nextKey &&
                PreloadManagerHolder.completedUrl.value != url && PreloadManagerHolder.isPreloadTargetUrl(url, headers)
        }, canContinue = {
            PreloadManagerHolder.enabled() && canStart(snapshot)
        }, interrupt = {
            dropPreloadData()
            if (enabled()) postEvaluate(snapshot, BUFFERING_COOLDOWN_MS)
        })
    }

    fun consumeResult(realKey: String?): JSONObject? {
        if (realKey == null) return null
        if (!enabled()) {
            if (cache.isNotEmpty()) cache.clear()
            return null
        }
        val entry = cache.remove(realKey) ?: return null
        val now = System.currentTimeMillis()
        if (PreloadCachePolicy.isExpired(now, entry.at) ||
            PreloadCachePolicy.urlExpiresSoon(entry.info.optString("url", ""), now)
        ) {
            AppLog.i("echo-preload-cache-expired")
            return null
        }
        AppLog.i("echo-preload-cache-hit" + " size=" + cache.size)
        return entry.info
    }

    private fun clearCache() {
        cache.clear()
    }

    private fun putCache(key: String, info: JSONObject) {
        val now = System.currentTimeMillis()
        val entries = cache.entries.iterator()
        while (entries.hasNext()) {
            if (PreloadCachePolicy.isExpired(now, entries.next().value.at)) entries.remove()
        }
        cache[key] = CachedEntry(info, now)
        val keys = cache.keys.iterator()
        while (PreloadCachePolicy.sizeExceeded(cache.size) && keys.hasNext()) {
            keys.next()
            keys.remove()
        }
        AppLog.i("echo-preload-cache-put" + " size=" + cache.size)
    }

    private fun gaveUp(snapshot: Snapshot) {
        gaveUpKey = snapshot.currentKey
    }

    companion object {
        private const val EVALUATE_DELAY_MS = 2000L

        private const val BUFFERING_COOLDOWN_MS = 5_000L
        private const val PRELOAD_KEY_SUFFIX = "-preload"

        internal fun watchPreload(handler: Handler, active: () -> Boolean, canContinue: () -> Boolean, interrupt: () -> Unit) {
            val check = object : Runnable {
                override fun run() {
                    if (!active()) return
                    if (canContinue()) handler.postDelayed(this, 1000L) else interrupt()
                }
            }
            handler.postDelayed(check, 1000L)
        }

        private fun isLocalProxyUrl(url: String): Boolean =
            url.startsWith("http://127.0.0.1") || url.startsWith("https://127.0.0.1") ||
                url.startsWith("http://localhost") || url.startsWith("https://localhost")

        private fun extractHeaders(info: JSONObject): HashMap<String, String>? =
            SourceHelper.extractPlayHeaders(info)
    }
}
