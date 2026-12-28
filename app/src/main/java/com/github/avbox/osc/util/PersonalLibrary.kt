package com.github.avbox.osc.util

import com.github.avbox.osc.BuildConfig
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.util.UUID

internal class LibraryAccount(val base: String, val name: String, val userId: String, val device: String, private val secret: String, val note: String = "") {
    val emby get() = userId.isNotEmpty()
    fun json() = JSONArray(listOf(base,name,userId,device,secret,note))
    fun client(stream: Boolean = false): OkHttpClient {
        val origin = base.toHttpUrl()
        return PersonalLibrary.client.newBuilder().followRedirects(stream).addNetworkInterceptor { chain ->
            val req = chain.request()
            val url = req.url
            val local = url.scheme == origin.scheme && url.host == origin.host && url.port == origin.port
            val builder = req.newBuilder().removeHeader("Authorization").removeHeader("X-Emby-Token").removeHeader("X-Emby-Authorization")
            if (local) {
                if (emby) builder.header("X-Emby-Authorization", PersonalLibrary.authorization(device)).header("Accept", if (stream) "*/*" else "application/json").header("Authorization", PersonalLibrary.authorization(device)).header("X-Emby-Token", secret)
                else if (name.isNotBlank()) builder.header("Authorization", Credentials.basic(name,secret,Charsets.UTF_8))
            }
            chain.proceed(builder.build())
        }.build()
    }
    fun same(other: LibraryAccount) = base == other.base && name == other.name && emby == other.emby
}

internal data class LibraryItem(val title: String, val path: String, val folder: Boolean, val mediaId: String = "",
    val year: String = "", val rating: Double? = null, val positionMs: Long = 0,
    val durationMs: Long = 0, val backdrop: String? = null, val series: String = "", val kind: String = "", val overview: String = "",
    val metadata: LibraryMetadata = LibraryMetadata(), val poster: String? = null, val nfo: String? = null) {
    val resumeMs get() = positionMs.takeIf { it > 0 && (durationMs <= 0 || it < durationMs) } ?: 0L
}

internal enum class Shelf { RECENT, RESUME, CHILDREN, FAVORITES, SEARCH }
internal data class LibraryPage(val items: List<LibraryItem>, val next: Int?)

internal object PersonalLibrary {
    private val vault = PrivateMediaFile("CatTV.library.v1", "library.v1")
    val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build()
    fun authorization(device: String) = """Emby Client="CatTV", Device="Android", DeviceId="$device", Version="${BuildConfig.VERSION_NAME}"""".trim()
    @Synchronized fun all(): List<LibraryAccount> {
        val rows = JSONArray(vault.read().ifBlank { "[]" })
        return List(rows.length()) {
            val row = rows.getJSONArray(it)
            LibraryAccount(row.getString(0),row.getString(1),row.getString(2),row.getString(3),row.getString(4),row.optString(5,""))
        }
    }
    @Synchronized fun store(account: LibraryAccount, remove: Boolean) {
        val rows = JSONArray()
        for (old in all()) if (!old.same(account)) rows.put(old.json())
        if (!remove) rows.put(account.json())
        vault.save(rows.toString())
    }
    class Status(val code: Int): Exception()
    private fun request(http: OkHttpClient, request: Request) = http.newCall(request).execute().use {
        if (!it.isSuccessful) throw Status(it.code)
        it.body?.string().orEmpty()
    }
    fun login(address: String, name: String, password: String, emby: Boolean, note: String = ""): LibraryAccount {
        val addressUrl = address.trimEnd('/') + "/"
        if (!emby) return LibraryAccount(addressUrl,name,"","",password,note)
        val root = addressUrl.removeSuffix("web/index.html/").removeSuffix("web/")
        val bases = if (root.endsWith("/emby/",true)) listOf(root) else listOf(root + "emby/", root)
        val device = UUID.randomUUID().toString()
        val body = JSONObject().put("Username",name).put("Pw",password).toString()
        for (base in bases) {
            val req = Request.Builder().url(base+"Users/AuthenticateByName").header("Accept","application/json")
                .header("Authorization",authorization(device)).header("X-Emby-Authorization",authorization(device))
                .post(body.toRequestBody("application/json".toMediaType())).build()
            val response = try { request(client, req) } catch (e: Status) {
                if (e.code in listOf(404,405) && base != bases.last()) continue
                throw e
            }
            if (response.trimStart().startsWith("<") && base != bases.last()) continue
            val result = JSONObject(response)
            val id = result.getJSONObject("User").getString("Id")
            val token = result.getString("AccessToken")
            require(id.isNotBlank() && token.isNotBlank())
            return LibraryAccount(base,name,id,device,token,note)
        }
        throw Status(404)
    }


    fun item(account: LibraryAccount, id: String): LibraryItem {
        require(account.emby)
        val url = account.base.toHttpUrl().newBuilder().addPathSegment("Users").addPathSegment(account.userId)
            .addPathSegment("Items").addPathSegment(id)
            .addQueryParameter("Fields", "Overview,People,Genres,OriginalTitle,ProviderIds").build()
        return requireNotNull(embyItem(account,JSONObject(request(account.client(), Request.Builder().url(url).build()))))
    }

    fun episodes(account: LibraryAccount, item: LibraryItem): List<LibraryItem> {
        require(account.emby && item.kind in listOf("Series","Season"))
        val children = try {
            list(account,item.mediaId,episodesOnly = true)
        } catch (e: Status) {
            if (e.code !in listOf(400,404,422,500)) throw e
            list(account,item.mediaId)
        }
        return children.flatMap { child ->
            if (child.kind == "Season") list(account,child.mediaId).filterNot { it.folder }.map {
                it.copy(title = child.title + " · " + it.title)
            } else listOfNotNull(child.takeUnless { it.folder })
        }
    }

    fun streams(account: LibraryAccount, item: LibraryItem): List<String> {
        if (!account.emby || item.mediaId.isBlank()) return listOf(item.path)
        val url = account.base.toHttpUrl().newBuilder().addPathSegment("Items").addPathSegment(item.mediaId)
            .addPathSegment("PlaybackInfo").addQueryParameter("UserId",account.userId).build()
        val json = try {
            JSONObject(request(account.client(), Request.Builder().url(url).build()))
        } catch (e: Status) {
            if (e.code == 401 || e.code == 403) throw e
            return listOf(item.path)
        } catch (_: java.io.IOException) { return listOf(item.path) }
        catch (_: org.json.JSONException) { return listOf(item.path) }
        val sources = json.optJSONArray("MediaSources") ?: return listOf(item.path)
        return buildList {
            for (i in 0 until minOf(8, sources.length())) {
                val source = sources.optJSONObject(i) ?: continue
                val id = source.optString("Id")
                if (id.isBlank()) continue
                val stream = item.path.toHttpUrl().newBuilder().addQueryParameter("MediaSourceId",id)
                json.optString("PlaySessionId").takeIf { it.isNotBlank() }?.let { stream.addQueryParameter("PlaySessionId",it) }
                add(stream.build().toString())
            }
            add(item.path)
        }.distinct()
    }
    fun logout(account: LibraryAccount) {
        if (account.emby) request(account.client(), Request.Builder().url(account.base+"Sessions/Logout").post(ByteArray(0).toRequestBody()).build())
    }
    fun list(account: LibraryAccount, path: String, episodesOnly: Boolean = false): List<LibraryItem> {
        val http = account.client()
        if (!account.emby) {
            val url = path.ifEmpty { account.base }
            val body = """<propfind xmlns="DAV:"><prop><resourcetype/></prop></propfind>"""
            val req = Request.Builder().url(url).header("Depth","1").method("PROPFIND",body.toRequestBody("application/xml".toMediaType())).build()
            val xml = try { request(http, req) } catch (e: Status) {
                if (e.code !in listOf(405, 415, 501)) throw e
                request(http,req.newBuilder().method("PROPFIND",null).build())
            }
            return dav(xml,url).map { CloudMedia.identify(it, account.base) }
        }
        val root = account.base.toHttpUrl().newBuilder().addPathSegment("Users").addPathSegment(account.userId)
        if (path.isEmpty()) root.addPathSegment("Views") else root.addPathSegment("Items").addQueryParameter("ParentId",path)
        val result = mutableListOf<LibraryItem>()
        val seen = mutableSetOf<String>()
        var start = 0
        do {
            val endpoint = root.build().newBuilder()
            if (episodesOnly) endpoint.addQueryParameter("Recursive","true").addQueryParameter("IncludeItemTypes","Episode")
            if (path.isNotEmpty()) endpoint.addQueryParameter("StartIndex", start.toString())
                .addQueryParameter("Limit","200").addQueryParameter("SortBy",if (episodesOnly) "ParentIndexNumber,IndexNumber" else "SortName")
                .addQueryParameter("SortOrder","Ascending")
            val json = JSONObject(request(http,Request.Builder().url(endpoint.build()).build()))
            val response = json.getJSONArray("Items")
            val previous = seen.size
            result += (0 until response.length()).mapNotNull {
                val item = embyItem(account, response.getJSONObject(it), path.isEmpty()) ?: return@mapNotNull null
                if (!seen.add(item.mediaId)) return@mapNotNull null
                val season = response.getJSONObject(it).optInt("ParentIndexNumber",-1)
                if (episodesOnly && season >= 0) item.copy(title = "S$season · " + item.title) else item
            }
            start += response.length()
            if (path.isEmpty() || seen.size == previous || start >= json.optInt("TotalRecordCount", start)) break
        } while (true)
        return result
    }
    internal fun embyItem(account: LibraryAccount, item: JSONObject, view: Boolean = false): LibraryItem? {
        val id = item.optString("Id").takeIf { it.isNotBlank() } ?: return null
        val type = item.optString("Type")
        val folder = view || item.optBoolean("IsFolder") ||
            type in setOf("Series","Season","Folder","CollectionFolder","BoxSet","Playlist","UserView")
        if (!folder && item.optString("MediaType") != "Video" && type !in setOf("Movie","Episode","Video","MusicVideo")) return null
        val title = item.optString("Name").takeIf { it.isNotBlank() } ?: return null
        val prefix = if (type == "Episode" && item.has("IndexNumber")) "${item.optInt("IndexNumber")} · " else ""
        val target = if (folder) id else account.base.toHttpUrl().newBuilder().addPathSegment("Videos").addPathSegment(id)
            .addPathSegment("stream").addQueryParameter("Static","true").build().toString()
        return LibraryItem(prefix + title, target, folder, id,
            item.optInt("ProductionYear").takeIf { it > 0 }?.toString().orEmpty(),
            item.optDouble("CommunityRating").takeIf { it.isFinite() && it > 0 },
            (item.optJSONObject("UserData")?.optLong("PlaybackPositionTicks") ?: 0L).coerceAtLeast(0) / 10000L,
            item.optLong("RunTimeTicks").coerceAtLeast(0) / 10000L,
            when {
                (item.optJSONArray("BackdropImageTags")?.length() ?: 0) > 0 -> id
                else -> item.optString("ParentBackdropItemId").takeIf { it.isNotBlank() }
            }, item.optString("SeriesName"), type, item.optString("Overview"),
            metadata = LibraryMetadata.fromEmby(item, type),
            poster = item.optString("SeriesId").takeIf { type == "Episode" && it.isNotBlank() })
    }

    fun page(account: LibraryAccount, kind: Shelf, parent: String = "", query: String = "",
             start: Int = 0, limit: Int = 48): LibraryPage {
        require(account.emby)
        val url = account.base.toHttpUrl().newBuilder().addPathSegment("Users").addPathSegment(account.userId).addPathSegment("Items")
        if (kind == Shelf.RESUME) url.addPathSegment("Resume").addQueryParameter("MediaTypes","Video")
        if (parent.isNotBlank()) url.addQueryParameter("ParentId",parent)
        if (kind != Shelf.RESUME) {
            val children = kind == Shelf.CHILDREN
            url.addQueryParameter("Recursive", (!children).toString())
            if (kind != Shelf.SEARCH) {
                url.addQueryParameter("SortBy", if (children) "SortName" else "DateCreated,SortName")
                    .addQueryParameter("SortOrder", if (children) "Ascending" else "Descending")
            }
            if (!children) url.addQueryParameter("IncludeItemTypes", if (kind == Shelf.RECENT) "Movie,Series,Video" else "Movie,Series,Video,Episode")
            if (kind == Shelf.FAVORITES) url.addQueryParameter("Filters","IsFavorite")
            if (kind == Shelf.SEARCH) url.addQueryParameter("SearchTerm",query)
        }
        url.addQueryParameter("StartIndex",start.toString()).addQueryParameter("Limit",limit.toString())
            .addQueryParameter("EnableUserData","true").addQueryParameter("Fields","PrimaryImageAspectRatio,Overview,Genres,OriginalTitle,ProviderIds")
        val json = JSONObject(request(account.client(),Request.Builder().url(url.build()).build()))
        val array = json.getJSONArray("Items")
        val items = (0 until array.length()).mapNotNull { embyItem(account,array.getJSONObject(it)) }.distinctBy { it.mediaId }
        val end = start + array.length()
        return LibraryPage(items, end.takeIf { end > start && end < json.optInt("TotalRecordCount",end) })
    }

    fun artwork(account: LibraryAccount, item: LibraryItem, wide: Boolean): android.graphics.Bitmap? {
        val art = if (wide) item.backdrop else null
        val url = account.base.toHttpUrl().newBuilder().addPathSegment("Items").addPathSegment(art ?: item.mediaId)
            .addPathSegment("Images").addPathSegment(if (art == null) "Primary" else "Backdrop")
            .addQueryParameter("MaxWidth",if (wide) "600" else "336").addQueryParameter("Quality","86").build()
        return account.client(true).newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) return@use null
            val bytes = response.peekBody(4194305L).bytes()
            if (bytes.size > 4194304) return@use null
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
            if (bounds.outWidth !in 1..16000 || bounds.outHeight !in 1..16000) return@use null
            bounds.inJustDecodeBounds = false
            while (maxOf(bounds.outWidth,bounds.outHeight) / bounds.inSampleSize.coerceAtLeast(1) > 900)
                bounds.inSampleSize = bounds.inSampleSize.coerceAtLeast(1) * 2
            android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
        }
    }

    fun dav(xml: String, current: String): List<LibraryItem> {
        val base = current.toHttpUrl()
        val parent = base.pathSegments.dropLastWhile { it.isEmpty() }
        val doc = Jsoup.parse(xml,"",Parser.xmlParser())
        val nodes = doc.getAllElements()
        require(nodes.any { it.tagName().substringAfterLast(':').equals("multistatus",true) })
        val entries = nodes.filter { it.tagName().substringAfterLast(':').equals("response",true) }.mapNotNull { node ->
            val children = node.getAllElements()
            val href = children.firstOrNull { it.tagName().substringAfterLast(':').equals("href",true) }?.text() ?: return@mapNotNull null
            val url = base.resolve(href.replace("#","%23")) ?: return@mapNotNull null
            if (url.host != base.host || url.scheme != base.scheme || url.port != base.port ||
                !url.encodedPath.startsWith(base.encodedPath.trimEnd('/')+"/") ||
                url.pathSegments.dropLastWhile { it.isEmpty() }.dropLast(1) != parent ||
                url.encodedUsername.isNotEmpty() || url.encodedPassword.isNotEmpty()) return@mapNotNull null
            val folder = url.encodedPath.endsWith("/") || children.any { it.tagName().substringAfterLast(':').equals("collection",true) }
            val title = url.pathSegments.lastOrNull { it.isNotBlank() } ?: return@mapNotNull null
            LibraryItem(title,if (folder && !url.encodedPath.endsWith("/")) url.newBuilder().addPathSegment("").build().toString() else url.toString(),folder)
        }.distinctBy { it.path }
        return CloudMedia.attachFiles(entries).sortedWith(compareByDescending<LibraryItem> { it.folder }.thenBy { it.title })
    }
}
