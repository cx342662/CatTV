package com.github.avbox.osc.ui.page

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.mutableIntStateOf
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.URL
import java.util.UUID
import javax.net.ssl.HttpsURLConnection

internal data class LibraryIcon(val name: String, val url: String)

internal fun LibraryIcon.groupName(): String {
    val path = url.lowercase()
    return when {
        path.substringBefore('?').endsWith(".gif") -> "GIF"
        "/tubiao/icons/emby/" in path -> "Emby"
        "/liangyou/" in path -> "良友"
        "/01country/" in path -> "国家地区"
        "/03cnsoft/" in path -> "应用"
        "/06jichang/" in path || "proxysoft" in path -> "网络"
        "/collection/" in path -> "合集"
        "/ftufkc/" in path -> "Emby · ftufkc"
        "/sooyaaabo/" in path -> "Emby · sooyaaabo"
        "/fang" in path -> "Fileball"
        "emby-icon.vercel.app" in path -> "Emby · Vercel"
        else -> "其他"
    }
}

internal object SubscriptionIcons {
    private const val LIBRARY = "subscription.icons.library"
    private val revision = mutableIntStateOf(0)
    private fun key(url: String) = "subscription.icon." + UUID.nameUUIDFromBytes(url.toByteArray())
    fun selected(url: String): String {
        revision.intValue
        return if (url.isBlank()) "" else KV.get(key(url), "")
    }

    fun save(url: String, icon: String): Boolean {
        if (url.isBlank() || !KV.put(key(url), icon)) return false
        revision.intValue++
        return true
    }

    fun targets(): List<Pair<SubscribeMode, SubscribeSource>> =
        listOf(SubscribeMode.Vod to KVKeys.SUBSCRIBE_LIST, SubscribeMode.Live to KVKeys.LIVE_SUBSCRIBE_LIST)
            .flatMap { (mode, key) -> KV.get(key, ArrayList<String>()).map { mode to parseSubscribe(it) } }
            .filter { it.second.url.isNotBlank() }.distinctBy { it.second.url }

    fun library(): List<LibraryIcon> = runCatching {
        val list = JSONArray(KV.get(LIBRARY, "[]"))
        List(list.length()) { i ->
            val item = list.getJSONObject(i)
            LibraryIcon(item.getString("name"), item.getString("url"))
        }
    }.getOrDefault(emptyList())

    fun store(icons: List<LibraryIcon>): List<LibraryIcon> {
        val list = icons.distinctBy { it.url }
        val json = JSONArray()
        list.forEach { json.put(JSONObject().put("name", it.name).put("url", it.url)) }
        check(KV.put(LIBRARY, json.toString()))
        return list
    }

    fun parse(text: String, base: URL? = null): List<LibraryIcon> {
        val root = JSONTokener(text.removePrefix("\uFEFF")).nextValue()
        val data = (root as? JSONObject)?.let { it.opt("icons") ?: it.opt("list") ?: it.opt("data") } ?: root
        val entries = mutableListOf<LibraryIcon>()
        fun add(name: String, raw: String) {
            if (raw.isBlank() || raw.length > 2048) return
            val url = runCatching { URL(base, raw.trim()) }.getOrNull() ?: return
            if (url.protocol !in listOf("http", "https") || url.host.isBlank() || url.userInfo != null) return
            entries += LibraryIcon(name.trim().ifBlank { url.path.substringAfterLast('/').ifBlank { url.host } }.take(64), url.toString())
        }
        when (data) {
            is JSONArray -> for (i in 0 until data.length()) {
                when (val item = data.opt(i)) {
                    is String -> add("", item)
                    is JSONObject -> add(item.optString("name", item.optString("title")),
                        item.optString("url", item.optString("icon", item.optString("src"))))
                }
            }
            is JSONObject -> if (data.has("url") || data.has("icon")) {
                add(data.optString("name"), data.optString("url", data.optString("icon")))
            } else data.keys().forEach { add(it, data.optString(it)) }
        }
        return entries.distinctBy { it.url }
    }

    private fun InputStream.limited(limit: Int): ByteArray = use { input ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            require(out.size() + n <= limit)
            out.write(buffer, 0, n)
        }
        out.toByteArray()
    }

    suspend fun readJson(context: Context, uri: Uri?, input: String): List<LibraryIcon> = withContext(Dispatchers.IO) {
        if (uri != null) {
            parse(requireNotNull(context.contentResolver.openInputStream(uri)).limited(1048576).decodeToString())
        } else if (input.trim().startsWith("https://", true)) {
            val con = URL(input.trim()).openConnection() as HttpsURLConnection
            try {
                con.connectTimeout = 6000
                con.readTimeout = 10000
                check(con.responseCode == 200)
                parse(con.inputStream.limited(1048576).decodeToString(), con.url)
            } finally { con.disconnect() }
        } else parse(input)
    }

    suspend fun readImages(context: Context, uris: List<Uri>): List<LibraryIcon> = withContext(Dispatchers.IO) {
        val folder = File(context.filesDir, "subscription-icons").apply { mkdirs() }
        uris.take(50).mapNotNull { uri ->
            runCatching {
                val bytes = requireNotNull(context.contentResolver.openInputStream(uri)).limited(4194304)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                require(bounds.outWidth in 1..4096 && bounds.outHeight in 1..4096)
                val file = File(folder, UUID.nameUUIDFromBytes(bytes).toString())
                if (!file.exists() || file.length() != bytes.size.toLong()) file.writeBytes(bytes)
                LibraryIcon(uri.lastPathSegment.orEmpty().substringAfterLast('/').take(64), Uri.fromFile(file).toString())
            }.getOrNull()
        }
    }
}
