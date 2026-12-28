package com.github.avbox.osc.data

import androidx.room3.withReadTransaction
import androidx.room3.withWriteTransaction
import androidx.annotation.Keep
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.osc.util.MD5
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import com.github.avbox.osc.bean.VodInfo
import java.io.InputStream
import java.io.OutputStream

internal object MobileBackup {
    private const val VERSION = 1
    private const val MAX_BYTES = 16 * 1024 * 1024
    private val lock = Mutex()
    private val gson = Gson()
    private val settings = setOf(KVKeys.API_URL, KVKeys.LIVE_API_URL, KVKeys.API_LINE_SOURCE, KVKeys.LIVE_API_LINE_SOURCE)
    private val subscriptions = setOf(KVKeys.SUBSCRIBE_LIST, KVKeys.LIVE_SUBSCRIBE_LIST)

    @Keep
    internal data class Snapshot(
        val version: Int,
        val sources: Map<String, String>,
        val subscriptions: Map<String, List<String>>,
        val history: List<VodRecord>,
        val favorites: List<VodCollect>,
        val progressIndex: Map<String, String>,
        val positions: Map<String, Long>,
        val follows: List<VodFollow>? = null,
        val durations: Map<String, Long>? = null,
    )

    private fun local(name: String) = java.io.File(
        requireNotNull(com.github.avbox.osc.util.AppContextHolder.context()).noBackupFilesDir, name)

    private fun atomic(name: String, bytes: ByteArray) {
        val file = android.util.AtomicFile(local(name))
        val out = file.startWrite()
        try {
            out.write(bytes)
            file.finishWrite(out)
        } catch (error: Throwable) {
            file.failWrite(out)
            throw error
        }
        check(file.readFully().contentEquals(bytes))
    }

    private const val JOURNAL = "restore-pending.json"
    private const val MARKER = "cattv.restore.commit"

    fun pending() = local(JOURNAL).exists()

    internal suspend fun recover() {
        if (!local(JOURNAL).exists()) return
        val journal = android.util.AtomicFile(local(JOURNAL))
        val state = org.json.JSONObject(journal.readFully().decodeToString())
        val marker = AppDataManager.get().getCacheDao().getCache(MARKER)
        if (marker?.data?.decodeToString() != state.getString("id")) {
            val before = state.getJSONObject("before")
            for (key in before.keys()) {
                require(key in settings || key in subscriptions || key.startsWith(WatchProgressIndex.KEY_PREFIX))
                val old: Any? = when {
                    before.isNull(key) -> null
                    key in subscriptions -> before.getJSONArray(key).let { a -> ArrayList(List(a.length()){ a.getString(it) }) }
                    else -> before.getString(key)
                }
                check(KV.put(key, old))
            }
            KV.flushBackupWrites()
        }
        journal.delete()
        check(!local(JOURNAL).exists())
    }

    suspend fun safetyCopy(): Preview = inspect {
        local("before-restore.json").inputStream()
    }

    suspend fun export(open: () -> OutputStream?) = lock.withLock {
        withContext(Dispatchers.IO) {
            val bytes = WatchProgressStore.submitAndAwait { recover(); capture() }
            requireNotNull(open()).use { it.write(bytes) }
        }
    }

    private suspend fun snapshot(): Snapshot {
            val index = KV.keys(WatchProgressIndex.KEY_PREFIX).associateWith { KV.get(it, "") }
            val db = AppDataManager.get()
            val snapshot = db.withReadTransaction {
                val positions = progressKeys(index).mapNotNull { key ->
                    (AppGraph.cacheRepository.get(key) as? Long)?.let { key to it }
                }.toMap()
                Snapshot(
                    VERSION,
                    settings.associateWith { KV.get(it, "") },
                    subscriptions.associateWith { KV.get(it, arrayListOf<String>()) },
                    db.getVodRecordDao().backupRows(),
                    db.getVodCollectDao().getAll(),
                    index,
                    positions,
                    db.getVodFollowDao().backupRows(),
                    positions.keys.mapNotNull { k -> (AppGraph.cacheRepository.get(k+"_duration") as? Long)?.let { k to it } }.toMap(),
                )
            }
            return snapshot
    }

    private suspend fun capture(): ByteArray {
            val snapshot = snapshot()
            val bytes = gson.toJson(snapshot).toByteArray(Charsets.UTF_8)
            require(bytes.size <= MAX_BYTES)
            return bytes
    }

    class Preview internal constructor(val summary:String, internal val bytes:ByteArray, internal val sync:Boolean=false)

    suspend fun inspect(open: () -> InputStream?): Preview = withContext(Dispatchers.IO) {
            val bytes = requireNotNull(open()).use { input ->
                val result = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(result.size() + count <= MAX_BYTES)
                    result.write(buffer, 0, count)
                }
                result.toByteArray()
            }
            val portable = bytes.take(2)==listOf(80.toByte(),75.toByte())
            val summary = if(portable) {
                val tmp=java.io.File.createTempFile("inspect",".zip",local("unused").parentFile)
                try {
                    tmp.writeBytes(bytes)
                    val rows=PortableBackup.read(tmp)
                    val m=java.util.zip.ZipFile(tmp).use { zip ->
                        JSONObject(zip.getInputStream(zip.getEntry("manifest.json")).bufferedReader().readText())
                    }
                    val labels=mapOf("subscriptions" to "订阅","favorites" to "收藏","history" to "历史","progress" to "进度","follows" to "追剧")
                    val counts=rows.groupingBy { it.getString("recordType") }.eachCount()
                    m.getString("platform")+" · "+m.getString("appVersion").take(32)+" · "+java.util.Date(m.getLong("createdAt"))+"\n"+
                        counts.entries.joinToString("，"){ (k,n)-> "${labels[k]} $n" }+"\n文件校验通过。保留本地已有进度和当前接口。"+
                        if(m.getString("platform")=="tv") "TV 集序按第 N 集换算，合并前请确认列表顺序一致。" else ""
                } finally { tmp.delete() }
            } else {
                val old=requireNotNull(gson.fromJson(bytes.decodeToString(throwOnInvalidSequence=true),Snapshot::class.java))
                require(old.version==VERSION && old.sources.keys==settings && old.subscriptions.keys==subscriptions)
                "旧版 Android JSON · 历史 ${old.history.size}，收藏 ${old.favorites.size}，进度 ${old.positions.size}。旧版会更新当前接口，仅恢复可信文件。"
            }
            Preview(summary,bytes)
    }

    internal suspend fun tvSnapshot() = lock.withLock {
        withContext(Dispatchers.IO) { WatchProgressStore.submitAndAwait { recover(); snapshot() } }
    }

    suspend fun restore(preview:Preview, tvSources: Map<String, String>? = null): Unit = lock.withLock {
        withContext(Dispatchers.IO) {
            val bytes=preview.bytes
            val portable=bytes.take(2)==listOf(80.toByte(),75.toByte())
            val snapshot = if(portable) {
                val file=java.io.File.createTempFile("incoming", ".zip", local("unused").parentFile)
                try { file.writeBytes(bytes); fromRows(PortableBackup.read(file), tvSources) } finally { file.delete() }
            } else requireNotNull(gson.fromJson(bytes.decodeToString(throwOnInvalidSequence=true), Snapshot::class.java))
            require(snapshot.version == VERSION)
            require((if(portable) snapshot.sources.isEmpty() else snapshot.sources.keys == settings) && snapshot.subscriptions.keys == subscriptions)
            require(snapshot.sources.values.all { it.length <= 8192 })
            require(snapshot.subscriptions.values.all { entries -> entries.all { it.length <= 8192 } })
            require(snapshot.history.all { !it.vodId.isNullOrBlank() && it.cid != null && it.sourceKey != null })
            require(snapshot.favorites.all { !it.vodId.isNullOrBlank() && it.cid != null && it.sourceKey != null })
            val index = snapshot.progressIndex
            require(index.all { (key, value) ->
                key.startsWith(WatchProgressIndex.KEY_PREFIX) && WatchProgressIndex.decode(value) != null
            })
            val allowedPositions = progressKeys(index)
            require(snapshot.positions.keys.all { it in allowedPositions } && snapshot.positions.values.all { it >= 0 })

            withContext(kotlinx.coroutines.NonCancellable) {
            WatchProgressStore.submitAndAwait {
            recover()
            atomic("before-restore.json", capture())
            require(snapshot.durations.orEmpty().all { (k,v) -> k in snapshot.positions && v>=0 })
            val db = AppDataManager.get()
            val newer=mutableSetOf<String>()
            val changes = LinkedHashMap<String, Any>()
            for ((key, value) in index) {
                val entry = requireNotNull(WatchProgressIndex.decode(value))
                var merged = KV.get(key, "")
                val old = WatchProgressIndex.decode(merged)
                require((old?.eps.orEmpty()+entry.eps).distinct().size<=WatchProgressIndex.MAX_EPS_PER_TITLE)
                for (episode in entry.eps) {
                    val at=entry.time(episode)
                    val hash=requireNotNull(MD5.string2MD5(episode))
                    if(old!=null && episode in old.eps && AppGraph.cacheRepository.get(hash)!=null){
                        if(!preview.sync || at<=old.time(episode))continue
                        newer+=hash
                    }
                    merged=WatchProgressIndex.withEp(merged,episode,at)
                }
                changes[key] = merged
            }
            if(portable && index.isNotEmpty()){
                val known=db.getVodRecordDao().backupRows()+snapshot.history
                val byOwner=known.groupBy { it.sourceKey+"|"+it.vodId }
                for(key in index.keys){
                    val candidates=byOwner[WatchProgressIndex.ownerOf(key)].orEmpty()
                    require(candidates.map { it.cid }.distinct().size==1)
                }
            }
            changes.putAll(snapshot.sources.filterValues { it.isNotBlank() })
            if (tvSources == null) snapshot.subscriptions.forEach { (key, entries) ->
                changes[key] = ArrayList((KV.get(key, arrayListOf<String>()) + entries).distinctBy { it.substringAfter('\t') })
            }
            val previous = changes.keys.associateWith { key ->
                if (key in subscriptions) KV.get<ArrayList<String>>(key) else KV.get<String>(key)
            }
            val id = java.util.UUID.randomUUID().toString()
            val before = org.json.JSONObject()
            previous.forEach { (key, value) ->
                before.put(key, when(value) {
                    null -> org.json.JSONObject.NULL
                    is List<*> -> org.json.JSONArray(value)
                    else -> value
                })
            }
            atomic(JOURNAL, org.json.JSONObject().put("id",id).put("before",before).toString().encodeToByteArray())
            try {
                db.withWriteTransaction<Unit> {
                    val history = db.getVodRecordDao()
                    for (record in snapshot.history) {
                        val existing = history.getVodRecord(record.cid, record.sourceKey, record.vodId)
                        if (existing != null && (existing.updateTime > record.updateTime ||
                            (tvSources != null && existing.updateTime == record.updateTime))) continue
                        record.id = existing?.id ?: 0
                        history.insert(record)
                    }
                    val favorites = db.getVodCollectDao()
                    for (favorite in snapshot.favorites) {
                        if (favorites.getVodCollect(favorite.cid, favorite.sourceKey, favorite.vodId) != null) continue
                        favorite.id = 0
                        favorites.insert(favorite)
                    }
                    val follows = db.getVodFollowDao()
                    for(item in snapshot.follows.orEmpty()){
                        require(!item.vodId.isNullOrBlank() && item.cid!=null && item.sourceKey!=null)
                        if(follows.getVodFollow(item.cid,item.sourceKey,item.vodId)==null){
                            item.id=0
                            follows.insert(item)
                        }
                    }
                    for ((key, value) in snapshot.positions) {
                        if (key in newer || AppGraph.cacheRepository.get(key) == null) {
                            AppGraph.cacheRepository.save(key, value)
                            snapshot.durations?.get(key)?.let { AppGraph.cacheRepository.save(key+"_duration",it) }
                        }
                    }
                    changes.forEach { (key, value) -> check(KV.put(key, value)) }
                    KV.flushBackupWrites()
                    db.getCacheDao().save(CacheEntry().apply { key = MARKER; data = id.encodeToByteArray() })
                }
            } finally {
                recover()
            }
            }
            }
        }
    }

    suspend fun exchange():Pair<Preview?,Int> = BackupDav.run {
        val (localRows,skipped)=lock.withLock {
            val snap=WatchProgressStore.submitAndAwait { recover();snapshot() }
            toRows(snap,"local")
        }
        journal().use { journal ->
            val rows=journal.exchange(this,localRows)
            if(rows.isEmpty())return@run null to skipped
            val bytes=PortableBackup.write(rows,journal.device,com.github.avbox.osc.BuildConfig.VERSION_NAME)
            inspect { bytes.inputStream() }
            Preview("WebDAV · 远端变更 · ${rows.size} 条。\n合并不会删除本地记录。仅在本地没有更新的观看操作时写入进度。",bytes,true) to skipped
        }
    }

    suspend fun exportPortable(open: () -> OutputStream?): Int = lock.withLock {
        withContext(Dispatchers.IO) {
            val snap = WatchProgressStore.submitAndAwait { recover(); snapshot() }
            val deviceFile=local("sync-id")
            val device=if(deviceFile.exists()) deviceFile.readText() else java.util.UUID.randomUUID().toString().also {
                atomic("sync-id",it.encodeToByteArray())
            }
            val (rows,skipped)=toRows(snap,device)
            val data=PortableBackup.write(rows,device,com.github.avbox.osc.BuildConfig.VERSION_NAME)
            requireNotNull(open()).use { it.write(data) }
            skipped
        }
    }

    internal fun toRows(s: Snapshot,device:String, forTv: Boolean = false):Pair<List<JSONObject>,Int> {
        val out=mutableMapOf<String,JSONObject>()
        var skipped=0
        fun add(type:String,p:JSONObject,time:Long){
            if (forTv) {
                if (type == "subscriptions" || type == "follows") return
                if (com.github.avbox.osc.util.LibrarySources.privateKey(p.optString("site"))) return
                p.put("url", com.github.avbox.osc.sync.LanPair.source(p.getString("url")))
            }
            val r=try { PortableBackup.row(type,p,time,device) }
                catch(_:IllegalArgumentException) { skipped++;return }
            val id=r.getString("recordId")
            if((out[id]?.getLong("updatedAt") ?: -1L)<time) out[id]=r
        }
        for ((kind,key) in listOf("live" to KVKeys.LIVE_SUBSCRIBE_LIST,"vod" to KVKeys.SUBSCRIBE_LIST)){
            val active=s.sources[if(kind=="vod") KVKeys.API_URL else KVKeys.LIVE_API_URL]
            (s.subscriptions[key].orEmpty().map { it.substringAfter('\t') }+listOfNotNull(active)).distinct().filter { it.isNotBlank() }.forEach {
                add("subscriptions",JSONObject().put("url",it).put("kind",kind),0)
            }
        }
        fun ref(url:String?,site:String?,vod:String?)=JSONObject().put("url",url.orEmpty()).put("site",site.orEmpty()).put("vodId",vod.orEmpty())
        fun JSONObject.title(name:String?,pic:String?)=put("name",name.orEmpty()).put("pic",pic.orEmpty().takeIf {
            it.startsWith("https://") && !it.contains('?') && !it.contains('@') && !it.contains('#')
        }.orEmpty())
        for(f in s.favorites) add("favorites",ref(f.cid,f.sourceKey,f.vodId).title(f.name,f.pic),f.updateTime)
        for(f in s.follows.orEmpty()) add("follows",ref(f.cid,f.sourceKey,f.vodId).title(f.name,f.pic)
            .put("days",f.updateDays).put("hour",f.updateHour),f.addedTime)
        val native = mutableMapOf<String, Pair<String, VodInfo>>()
        val owners=s.history.groupBy { it.sourceKey+"|"+it.vodId }
        for(h in s.history){
            val v=runCatching { gson.fromJson(h.dataJson,VodInfo::class.java) }.getOrNull()
            if(v==null){ skipped++;continue }
            if (forTv) {
                val key = TvSync.nativeKey(h.sourceKey.orEmpty(), h.vodId.orEmpty(), v.playFlag.orEmpty(), v.playIndex, v.playNote.orEmpty())
                native[h.sourceKey + "|" + h.vodId] = key to v
            }
            add("history",ref(h.cid,h.sourceKey,h.vodId).title(v.name,v.pic).put("flag",v.playFlag.orEmpty())
                .put("index",v.playIndex).put("reverse",v.reverseSort).put("episode",v.playNote.orEmpty()),h.updateTime)
        }
        for((key,raw) in s.progressIndex){
            val owner=WatchProgressIndex.ownerOf(key)
            val h=owners[owner]?.singleOrNull()
            val entry=WatchProgressIndex.decode(raw) ?: continue
            for(ep in entry.eps){
                val video = native[owner]?.takeIf { it.first == ep }?.second
                val parts = if (video == null) ep.split('|') else listOf(
                    h?.sourceKey.orEmpty(), h?.vodId.orEmpty(), video.playFlag.orEmpty(),
                    video.playIndex.toString(), video.reverseSort.toString(), video.playNote.orEmpty()
                )
                val k=MD5.string2MD5(ep) ?: continue
                val pos=s.positions[k] ?: continue
                if(h==null || parts.size!=6 || (video==null && !ep.startsWith(owner+"|")) || parts[3].toIntOrNull()==null || parts[4].toBooleanStrictOrNull()==null){skipped++;continue}
                add("progress",ref(h.cid,h.sourceKey,h.vodId).put("flag",parts[2]).put("index",parts[3].toInt())
                    .put("reverse",parts[4].toBoolean()).put("episode",parts[5]).put("positionMs",pos)
                    .put("durationMs",s.durations?.get(k) ?: 0L),entry.time(ep))
            }
        }
        return out.values.toList() to skipped
    }

    internal fun fromRows(rows:List<JSONObject>, tvSources: Map<String, String>? = null):Snapshot {
        val lists=subscriptions.associateWith { mutableListOf<String>() }
        val history=mutableListOf<VodRecord>()
        val favorites=mutableListOf<VodCollect>()
        val follows=mutableListOf<VodFollow>()
        val index=mutableMapOf<String,String>()
        val positions=mutableMapOf<String,Long>()
        val durations=mutableMapOf<String,Long>()
        val progressOwners=mutableMapOf<String,String>()
        for(r in rows.sortedBy { it.getLong("updatedAt") }){
            val p=r.getJSONObject("payload")
            val source=p.getString("url")
            val url=tvSources?.getValue(source) ?: source
            val site=p.optString("site")
            val vod=p.optString("vodId")
            val at=r.getLong("updatedAt")
            when(r.getString("recordType")){
                "subscriptions" -> lists.getValue(if(p.getString("kind")=="vod") KVKeys.SUBSCRIBE_LIST else KVKeys.LIVE_SUBSCRIBE_LIST).add(url)
                "favorites" -> favorites+=VodCollect().apply {
                    cid=url;sourceKey=site;vodId=vod;updateTime=at;name=p.getString("name");pic=p.getString("pic")
                }
                "follows" -> follows+=VodFollow().apply {
                    cid=url;sourceKey=site;vodId=vod;addedTime=at;name=p.getString("name");pic=p.getString("pic")
                    updateDays=p.getString("days");updateHour=p.getInt("hour")
                }
                "history" -> history+=VodRecord().apply {
                    cid=url;sourceKey=site;vodId=vod;updateTime=at
                    dataJson=gson.toJson(VodInfo(id=vod,sourceKey=site,name=p.getString("name"),pic=p.getString("pic"),
                        playFlag=p.getString("flag"),playIndex=p.getInt("index"),playNote=p.getString("episode"),reverseSort=p.getBoolean("reverse")))
                }
                "progress" -> {
                    val owner=site+"|"+vod
                    require(progressOwners.getOrPut(owner){url}==url)
                    val key=WatchProgressIndex.keyOf(owner)
                    val ep = if (tvSources != null) TvSync.nativeKey(site, vod, p.getString("flag"), p.getInt("index"), p.getString("episode"))
                        else listOf(owner,p.getString("flag"),p.getInt("index"),p.getBoolean("reverse"),p.getString("episode")).joinToString("|")
                    val hash=requireNotNull(MD5.string2MD5(ep))
                    require(hash !in positions)
                    require(WatchProgressIndex.decode(index[key])?.eps.orEmpty().size<WatchProgressIndex.MAX_EPS_PER_TITLE)
                    positions[hash]=p.getLong("positionMs")
                    durations[hash]=p.getLong("durationMs")
                    index[key]=WatchProgressIndex.withEp(index[key],ep,at)
                }
            }
        }
        for(h in history) {
            val expected=progressOwners[h.sourceKey+"|"+h.vodId] ?: continue
            require(h.cid==expected)
        }
        return Snapshot(VERSION,emptyMap(),lists,history,favorites,index,positions,follows,durations)
    }

    private fun progressKeys(index: Map<String, String>): Set<String> =
        index.values.flatMap { WatchProgressIndex.decode(it)?.eps.orEmpty() }
            .mapNotNull(MD5::string2MD5).toSet()
}
