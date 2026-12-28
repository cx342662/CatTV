package com.github.avbox.osc.util

import com.github.avbox.osc.bean.SourceBean
import com.github.catvod.crawler.Spider
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal object LibrarySources {
    private const val PREFIX = "cattv_private_"
    private const val HOST = "library.cattv.invalid"
    private val sources = java.util.concurrent.ConcurrentHashMap<String,LibrarySpider>()
    private data class Ticket(val owner: LibrarySpider, val url: String)
    private class Tickets(private val capacity: Int) : LinkedHashMap<String,Ticket>(128,0.75f,true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String,Ticket>?) = size > capacity
    }
    // Scrolling a large library must never evict the stream needed by a later seek.
    private val covers = Tickets(4096)
    private val streams = Tickets(256)
    private fun table(suffix: String) = if (suffix == "cover.jpg") covers else streams
    private fun discard(owner: LibrarySpider) {
        for (tickets in listOf(covers, streams)) synchronized(tickets) {
            tickets.values.removeAll { it.owner === owner }
        }
    }
    fun key(a: LibraryAccount) = PREFIX + UUID.nameUUIDFromBytes(JSONArray(listOf(a.base,a.name,a.emby)).toString().toByteArray()).toString()
    fun privateKey(key: String?) = key?.startsWith(PREFIX) == true

    fun register(account: LibraryAccount, root: List<LibraryItem>? = null): SourceBean {
        val key = key(account)
        val source = LibrarySpider(account,key,root)
        sources.put(key,source)?.let(::discard)
        return source.bean
    }
    fun remove(account: LibraryAccount) {
        sources.remove(key(account))?.let(::discard)
    }
    fun spider(key: String?): LibrarySpider? {
        if (key == null || !privateKey(key)) return null
        return sources[key] ?: runCatching {
            PersonalLibrary.all().firstOrNull { LibrarySources.key(it) == key }?.let { register(it); sources[key] }
        }.getOrNull()
    }

    fun ticket(owner: LibrarySpider, target: String, suffix: String): String {
        val id = UUID.nameUUIDFromBytes((owner.bean.key + "|" + target).toByteArray()).toString()
        val tickets = table(suffix)
        synchronized(tickets) {
            if (sources[owner.bean.key.orEmpty()] === owner) tickets[id] = Ticket(owner,target)
        }
        return "https://$HOST/$id/$suffix"
    }

    fun call(request: Request): Call? {
        if (request.url.host != HOST) return null
        val tickets = table(request.url.pathSegments.last())
        val ticket = synchronized(tickets) { tickets[request.url.pathSegments.first()] }
            ?: throw java.io.IOException("Library item expired")
        if (sources[ticket.owner.bean.key.orEmpty()] !== ticket.owner) throw java.io.IOException("Library disconnected")
        val direct = Request.Builder().url(ticket.url)
        if (request.method == "HEAD") direct.head()
        for (header in listOf("Range","If-Range","Accept-Encoding")) request.header(header)?.let { direct.header(header,it) }
        return ticket.owner.http.newCall(direct.build())
    }
}

internal class LibrarySpider(private val account: LibraryAccount, key: String, root: List<LibraryItem>? = null) : Spider() {
    val bean = SourceBean().apply {
        this.key = key
        val label = account.note.ifBlank { account.base.toHttpUrl().host }
        name = if (account.emby && !label.contains("Emby", true)) "Emby · $label" else label
        searchable = if (account.emby) 1 else 0
        type = 3
        api = "csp_CatTVLibrary"
        playerType = 2
        changeable = 0
        timeout = 20
    }
    val http = account.client(true)
    private val initial = java.util.concurrent.atomic.AtomicReference(root)
    private val items = object : LinkedHashMap<String,LibraryItem>(128,0.75f,true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String,LibraryItem>?) = size > 3000
    }
    private fun id(item: LibraryItem): String {
        val raw = if (account.emby) item.mediaId else item.path.toHttpUrl().encodedPath
        val code = android.util.Base64.encodeToString(raw.toByteArray(),11)
        synchronized(items) { items[code] = item }
        return code
    }
    private fun resolve(code: String): LibraryItem {
        synchronized(items) { items[code]?.let { return it } }
        val raw = android.util.Base64.decode(code,11).decodeToString()
        if (account.emby) return PersonalLibrary.item(account,raw)
        val base = account.base.toHttpUrl()
        val path = base.newBuilder().encodedPath(raw).build()
        require(path.encodedPath.startsWith(base.encodedPath) && path.encodedPath == raw)
        val file = LibraryItem(path.pathSegments.last { it.isNotBlank() }, path.toString(), raw.endsWith("/"))
        return CloudMedia.identify(file, account.base)
    }
    private fun card(item: LibraryItem) = JSONObject().apply {
        val meta = item.metadata
        put("vod_id", id(item))
        put("vod_name", meta.title.ifBlank { item.title })
        if (item.folder && item.kind !in listOf("Season", "Series")) put("vod_tag", "folder")
        val poster = if (account.emby) {
            account.base.toHttpUrl().newBuilder().addPathSegment("Items").addPathSegment(item.poster ?: item.mediaId)
                .addPathSegment("Images").addPathSegment("Primary").addQueryParameter("MaxWidth", "600").build().toString()
        } else item.poster
        if (poster != null) put("vod_pic", LibrarySources.ticket(this@LibrarySpider, poster, "cover.jpg"))
        put("vod_year", item.year)
        put("vod_remarks", listOf(meta.episodeLabel, item.rating?.toString() ?: item.year, meta.quality)
            .filter(String::isNotBlank).joinToString(" · "))
        put("vod_content", item.overview)
        if (meta.original.isNotBlank()) put("vod_en", meta.original)
        if (meta.genre.isNotBlank()) put("type_name", meta.genre)
        if (meta.actors.isNotBlank()) put("vod_actor", meta.actors)
        if (meta.director.isNotBlank()) put("vod_director", meta.director)
        if (meta.mediaType.isNotBlank()) put("vod_media_type", meta.mediaType)
        meta.season?.let { put("vod_season", it) }
        meta.tmdbId?.let { put("vod_tmdb_id", it) }
    }

    private fun list(items: List<LibraryItem>, page: Int = 1, more: Boolean = false) = JSONObject()
        .put("page",page).put("pagecount",if (more) page+1 else page)
        .put("limit",items.size).put("total",if (more) page*48+1 else (page-1)*48+items.size)
        .put("list",JSONArray(items.map(::card)))

    override fun homeContent(filter: Boolean): String {
        val root = initial.getAndSet(null) ?: PersonalLibrary.list(account,"")
        val categories = JSONArray()
        fun category(key: String,title: String) {
            categories.put(JSONObject().put("type_id",key).put("type_name",title))
        }
        val rec = if (account.emby) {
            category("@recent", AppContextHolder.context()!!.getString(com.github.avbox.osc.R.string.library_latest))
            category("@resume", AppContextHolder.context()!!.getString(com.github.avbox.osc.R.string.emby_resume))
            category("@favorites", AppContextHolder.context()!!.getString(com.github.avbox.osc.R.string.emby_hearts))
            runCatching { PersonalLibrary.page(account,Shelf.RECENT,limit=16).items }.getOrDefault(emptyList())
        } else root.filterNot { it.folder }
        category("@root", if (account.emby) "Emby" else "WebDAV")
        root.filter { it.folder }.forEach { category(id(it),it.title) }
        return list(rec.ifEmpty { root }.take(20)).put("class",categories).toString()
    }
    override fun homeVideoContent(): String = homeContent(false)
    override fun categoryContent(tid: String?, pg: String, filter: Boolean, extend: HashMap<String,String>?): String {
        val page = pg.toIntOrNull()?.coerceAtLeast(1) ?: 1
        val offset = (page-1)*48
        if (!account.emby || tid == "@root") {
            val path = if (tid == "@root") "" else resolve(requireNotNull(tid)).path
            val all = PersonalLibrary.list(account,path)
            return list(all.drop(offset).take(48),page,all.size > offset+48).toString()
        }
        val kind = when (tid) {
            "@recent" -> Shelf.RECENT
            "@resume" -> Shelf.RESUME
            "@favorites" -> Shelf.FAVORITES
            else -> Shelf.CHILDREN
        }
        val parent = if (kind == Shelf.CHILDREN) resolve(requireNotNull(tid)).mediaId else ""
        val result = PersonalLibrary.page(account,kind,parent,start=offset)
        return list(result.items,page,result.next != null).toString()
    }

    override fun searchContent(key: String?, quick: Boolean): String = searchContent(key, quick, "1")

    override fun searchContent(key: String?, quick: Boolean, pg: String?): String {
        val query = key.orEmpty().trim()
        if (!account.emby || query.isBlank()) return list(emptyList()).toString()
        val page = pg?.toIntOrNull()?.coerceIn(1, Int.MAX_VALUE / 48) ?: 1
        val result = PersonalLibrary.page(account, Shelf.SEARCH, query = query, start = (page - 1) * 48)
        return list(result.items, page, result.next != null).toString()
    }

    override fun detailContent(ids: List<String>?): String {
        val code = requireNotNull(ids?.firstOrNull())
        val cached = synchronized(items) { items[code] }
        val item = when {
            account.emby && cached != null ->
                runCatching { PersonalLibrary.item(account, cached.mediaId) }.getOrDefault(cached)
            cached != null -> cached
            account.emby -> resolve(code)
            else -> CloudMedia.restore(account, resolve(code))
        }
        val episodes = if (item.folder) PersonalLibrary.episodes(account,item) else listOf(item)
        val detail = card(if (account.emby) item else CloudMedia.detail(account, item))
        val label = if (account.emby) "Emby" else "WebDAV"
        detail.put("vod_play_from",label)
        detail.put("vod_play_url",episodes.joinToString("#") {
            it.title.replace('#','＃').replace('$','＄') + "$" + id(it)
        })
        return JSONObject().put("list",JSONArray().put(detail)).toString()
    }
    override fun playerContent(flag: String?, id: String, vipFlags: List<String>?): String {
        val item = resolve(id)
        require(!item.folder)
        val url = PersonalLibrary.streams(account,item).first()
        val suffix = if (account.emby) "stream" else "video." + item.title.substringAfterLast('.',"mp4").filter { it.isLetterOrDigit() }
        return JSONObject().put("parse",0).put("url",LibrarySources.ticket(this,url,suffix)).toString()
    }
}
