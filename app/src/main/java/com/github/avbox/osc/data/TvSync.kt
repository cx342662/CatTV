package com.github.avbox.osc.data

import android.content.Context
import androidx.room3.withWriteTransaction
import com.github.avbox.osc.sync.LanMirror
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.sync.LanPair
import com.github.avbox.osc.sync.RemoteWatch
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.osc.util.MD5
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import java.net.Socket
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal object TvSync {
    private val gson = Gson()

    fun settingsDraft(): String {
        val api = com.github.avbox.osc.api.ApiConfig.get()
        val key = api.homeSourceBean().key.orEmpty()
        val url = com.github.avbox.osc.util.KV.get(KVKeys.API_URL, "")
        return com.github.avbox.osc.sync.LanSettings.draft(url,
            if (key.isBlank() || com.github.avbox.osc.util.LibrarySources.privateKey(key)) emptyArray() else arrayOf(key))
    }

    fun useSite(draft: String): Boolean {
        val url = com.github.avbox.osc.sync.LanSettings.url(draft)
        if (url.isBlank() || url != com.github.avbox.osc.util.KV.get(KVKeys.API_URL, "")) return false
        val api = com.github.avbox.osc.api.ApiConfig.get()
        for (key in com.github.avbox.osc.sync.LanSettings.keys(draft)) {
            if (key.isBlank() || com.github.avbox.osc.util.LibrarySources.privateKey(key)) continue
            val site = api.getSource(key) ?: continue
            if (site.key != key || site.manualOnly || site.isHidden()) continue
            api.setSourceBean(site)
            return true
        }
        return false
    }

    fun install(activity: android.app.Activity) {
        val app = activity.applicationContext
        com.github.avbox.osc.sync.LanAuto.install(activity, false) {
            PhoneLibrary(app, runBlocking { MobileBackup.tvSnapshot() })
        }
    }

    suspend fun exchange(context: Context, pair: LanPair): LanPair.Result = coroutineScope {
        val app = context.applicationContext
        suspendCancellableCoroutine { continuation ->
            val socket = Socket()
            continuation.invokeOnCancellation { runCatching { socket.close() } }
            launch(Dispatchers.IO) {
                try {
                    val snapshot = MobileBackup.tvSnapshot()
                    val result = socket.use { pair.connect(it, PhoneLibrary(app, snapshot)) }
                    if (pair.binding()) com.github.avbox.osc.sync.LanAuto.save(pair.remembered())
                    continuation.resume(result)
                } catch (e: Exception) {
                    runCatching { socket.close() }
                    continuation.resumeWithException(e)
                }
            }
        }
    }

    internal fun nativeKey(site: String, id: String, flag: String, index: Int, episode: String) =
        site + id + flag + index + episode

    internal fun watchRows(s: MobileBackup.Snapshot): JSONArray {
        val rows = JSONArray()
        val unique = s.history.groupingBy { it.sourceKey + "|" + it.vodId }.eachCount()
        for (h in s.history.sortedByDescending { it.updateTime }.take(500)) {
            val v = runCatching { gson.fromJson(h.dataJson, VodInfo::class.java) }.getOrNull() ?: continue
            val title = v.name?.takeIf { it.isNotBlank() } ?: continue
            val owner = h.sourceKey + "|" + h.vodId
            val index = WatchProgressIndex.decode(s.progressIndex[WatchProgressIndex.keyOf(owner)])
            val episode = v.playNote.orEmpty()
            val key = nativeKey(h.sourceKey.orEmpty(), h.vodId.orEmpty(), v.playFlag.orEmpty(), v.playIndex, episode)
            val legacy = listOf(owner, v.playFlag.orEmpty(), v.playIndex, v.reverseSort, episode).joinToString("|")
            val raw = index?.eps?.filter { unique[owner] == 1 && (it == key || it == legacy) }
                ?.maxByOrNull { index.time(it) }
            val hash = raw?.let { MD5.string2MD5(it) }
            val at = if (raw == null) h.updateTime else maxOf(h.updateTime, index.time(raw))
            rows.put(RemoteWatch.Item(title, episode, s.positions[hash] ?: 0L, s.durations?.get(hash) ?: 0L, at, false).json())
        }
        for (f in s.favorites.sortedByDescending { it.updateTime }.take(500)) {
            rows.put(RemoteWatch.Item(f.name.orEmpty(), "", 0L, 0L, f.updateTime, true).json())
        }
        return RemoteWatch.clean(rows)
    }

    internal class PhoneLibrary(
        private val context: Context,
        private val snapshot: MobileBackup.Snapshot,
    ) : LanMirror.Store {
        override fun allFavoriteKeys() = snapshot.favorites.mapTo(hashSetOf()) {
            LanMirror.key(LanPair.source(it.cid), it.sourceKey, it.vodId)
        }
        override fun removeFavorite(original: JSONObject) {
            val p = original.getJSONObject("payload")
            val cid = urls[p.getString("url")] ?: return
            runBlocking {
                val db = AppDataManager.get()
                db.withWriteTransaction<Unit> {
                    val dao = db.getVodCollectDao()
                    val item = dao.getVodCollect(cid, p.getString("site"), p.getString("vodId"))
                    if (item != null && item.updateTime == original.getLong("updatedAt")) dao.delete(item)
                }
            }
        }
        private val urls = (snapshot.subscriptions[KVKeys.SUBSCRIBE_LIST].orEmpty().map { it.substringAfter('\t') } +
            listOfNotNull(snapshot.sources[KVKeys.API_URL], snapshot.sources[KVKeys.API_LINE_SOURCE]))
            .distinct().associateBy(LanPair::source).filterKeys { it.isNotEmpty() }

        override fun sources() = urls.keys
        override fun exportRows() = JSONArray(MobileBackup.toRows(snapshot, "phone", forTv = true).first)
        override fun watchRows() = TvSync.watchRows(snapshot)

        override fun merge(rows: JSONArray, watch: JSONArray): Int {
            val allowed = localUpdates(rows, snapshot, urls)
            if (allowed.isNotEmpty()) {
                val data = PortableBackup.write(allowed, "tv", "1", "tv")
                runBlocking {
                    MobileBackup.restore(MobileBackup.Preview("", data, true), urls)
                }
            }
            RemoteWatch.save(context, watch)
            return allowed.size
        }
    }

    internal fun localUpdates(rows: JSONArray, s: MobileBackup.Snapshot, urls: Map<String, String>): List<JSONObject> {
        fun identity(url: String?, site: String?, id: String?) = listOf(url, site, id)
        val history = s.history.associateBy { identity(it.cid, it.sourceKey, it.vodId) }
        val favorites = s.favorites.mapTo(hashSetOf()) { identity(it.cid, it.sourceKey, it.vodId) }
        val incoming = List(rows.length()) { i ->
            val row = rows.getJSONObject(i)
            val p = row.getJSONObject("payload")
            val type = row.getString("recordType")
            require(type in setOf("favorites", "history", "progress") && !row.getBoolean("deleted"))
            require(row.getLong("updatedAt") in 0..System.currentTimeMillis() + 86_400_000L)
            require(row.getString("recordId") == PortableBackup.id(type, p))
            require(p.getString("url") in urls)
            row
        }
        val owners = s.history.groupBy { it.sourceKey + "|" + it.vodId }
            .mapValues { (_, values) -> values.mapTo(hashSetOf<String?>()) { it.cid } }.toMutableMap()
        for (row in incoming) if (row.getString("recordType") == "history") {
            val p = row.getJSONObject("payload")
            owners.getOrPut(p.getString("site") + "|" + p.getString("vodId")) { hashSetOf() }
                .add(urls[p.getString("url")])
        }
        return incoming.filter { row ->
            val p = row.getJSONObject("payload")
            val source = urls.getValue(p.getString("url"))
            val site = p.getString("site")
            val id = p.getString("vodId")
            val at = row.getLong("updatedAt")
            val key = identity(source, site, id)
            when (row.getString("recordType")) {
                "favorites" -> key !in favorites
                "history" -> (history[key]?.updateTime ?: -1) < at
                else -> {
                    val owner = "$site|$id"
                    val progress = WatchProgressIndex.decode(s.progressIndex[WatchProgressIndex.keyOf(owner)])
                    val native = nativeKey(site, id, p.getString("flag"), p.getInt("index"), p.getString("episode"))
                    owners[owner]?.singleOrNull() == source && p.getLong("positionMs") > 0 &&
                        (progress == null || native !in progress.eps || progress.time(native) < at)
                }
            }
        }.distinctBy { it.getString("recordId") }
    }
}
