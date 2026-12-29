package com.github.avbox.osc.player.usecase

import android.content.Context
import android.widget.Toast
import com.github.avbox.osc.R
import com.github.avbox.osc.base.App
import com.github.avbox.osc.server.ControlManager
import com.github.avbox.osc.server.RemoteServer
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.LanguageManager
import com.github.avbox.osc.player.usecase.M3u8
import com.github.avbox.osc.util.RegexUtils
import com.github.avbox.osc.util.net.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.MalformedURLException
import java.net.URL
import java.util.HashMap
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.withTimeoutOrNull

class M3u8PurifyUseCase(context: Context, private val callback: Callback) {

    interface Callback {
        fun startPlayUrl(url: String?, headers: HashMap<String, String>?)

        fun onM3u8ProxyUrl(proxyUrl: String?, sourceUrl: String?)
    }

    private fun str(resId: Int, vararg args: Any?): String {
        val app = App.getInstance() ?: return ""
        return LanguageManager.localized(app).getString(resId, *args)
    }

    private val context: Context = context.applicationContext

    private val scope: CoroutineScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }

    fun playM3u8(url: String, headers: HashMap<String, String>?) {
        cancelActive()
        if (url.contains("url=")) {
            callback.startPlayUrl(url, headers)
            return
        }
        val round = scope.launch(start = CoroutineStart.LAZY) {
            val filtered = resolvePlaylist(url, headers)
            if (activeJob !== coroutineContext[Job]) return@launch
            activeJob = null
            if (filtered == null) {
                callback.startPlayUrl(url, headers)
                return@launch
            }
            val proxy = try {
                val base = ControlManager.get().getAddress(true)
                if (base.isBlank()) null else base + "proxyM3u8/index.m3u8?k=" + RemoteServer.putM3u8Content(filtered.first)
            } catch (_: Exception) {
                null
            }
            if (proxy == null) {
                callback.startPlayUrl(url, headers)
                return@launch
            }
            callback.onM3u8ProxyUrl(proxy, url)
            callback.startPlayUrl(proxy, headers)
            Toast.makeText(context, str(R.string.toast_ads_removed, filtered.second), Toast.LENGTH_SHORT).show()
        }
        activeJob = round
        round.start()
    }

    internal suspend fun resolvePlaylist(
        url: String,
        headers: HashMap<String, String>?,
        fetch: suspend (String, Map<String, String>?) -> Pair<String, String> = Http::playlist,
    ): Pair<String, Int>? = try {
        withTimeoutOrNull(2500L) {
            val (base, content) = fetch(url, headers)
            if (!content.startsWith("#EXTM3U") || content.contains("#EXT-X-MEDIA:") ||
                content.indexOf("#EXT-X-STREAM-INF:") != content.lastIndexOf("#EXT-X-STREAM-INF:")
            ) return@withTimeoutOrNull null
            val forward = extractForwardUrl(base, content)
            val (mediaUrl, media) = if (forward.isEmpty()) base to content else {
                val target = URL(forward)
                if (target.protocol !in listOf("http", "https")) return@withTimeoutOrNull null
                if (!headers.isNullOrEmpty() && !URL(base).authority.equals(target.authority, true)) return@withTimeoutOrNull null
                fetch(forward, headers)
            }
            withContext(Dispatchers.Default) {
                purifyLock.withLock {
                    M3u8.filteredPlaylist(mediaUrl, media)
                }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun extractForwardUrl(baseUrl: String, content: String): String {
        val lines = RegexUtils.getPattern("\\r?\\n").split(content, -1)
        for (i in lines.indices) {
            val line = lines[i].trim { it <= ' ' }
            if (line.startsWith("#EXT-X-STREAM-INF")) {
                for (j in i + 1 until lines.size) {
                    val targetLine = lines[j].trim { it <= ' ' }
                    if (targetLine.isEmpty()) continue
                    if (isValidM3u8Line(targetLine)) {
                        return resolveForwardUrl(baseUrl, targetLine)
                    }
                }
            }
        }
        return ""
    }

    private fun isValidM3u8Line(line: String): Boolean {
        return !line.startsWith("#") && (line.substringBefore('?').endsWith(".m3u8", ignoreCase = true))
    }

    private fun resolveForwardUrl(baseUrl: String, line: String): String {
        return try {
            val base = URL(baseUrl)
            val resolved = URL(base, line)
            resolved.toString()
        } catch (e: MalformedURLException) {
            AppLog.e("echo-resolveForwardUrl异常: " + e.message)
            line
        }
    }

    companion object {

        private val purifyLock = Mutex()

        @Volatile
        private var activeJob: Job? = null

        fun cancelActive() {
            val previous = activeJob
            activeJob = null
            previous?.cancel()
        }
    }
}
