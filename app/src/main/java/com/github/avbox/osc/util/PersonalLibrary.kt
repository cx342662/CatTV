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
            val builder = req.newBuilder().removeHeader("Authorization").removeHeader("X-Emby-Token")
            if (local) {
                if (emby) builder.header("Accept", if (stream) "*/*" else "application/json").header("Authorization", PersonalLibrary.authorization(device)).header("X-Emby-Token", secret)
                else builder.header("Authorization", Credentials.basic(name,secret,Charsets.UTF_8))
            }
            chain.proceed(builder.build())
        }.build()
    }
    fun same(other: LibraryAccount) = base == other.base && name == other.name && emby == other.emby
}

internal data class LibraryItem(val title: String, val path: String, val folder: Boolean)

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
        if (!emby) return LibraryAccount(address,name,"","",password,note)
        val base = if (address.endsWith("/emby/",true)) address else address + "emby/"
        val device = UUID.randomUUID().toString()
        val body = JSONObject().put("Username",name).put("Pw",password).toString()
        val req = Request.Builder().url(base+"Users/AuthenticateByName").header("Accept","application/json").header("Authorization",authorization(device))
            .post(body.toRequestBody("application/json".toMediaType())).build()
        val result = JSONObject(request(client, req))
        return LibraryAccount(base,name,result.getJSONObject("User").getString("Id"),device,result.getString("AccessToken"),note)
    }
    fun logout(account: LibraryAccount) {
        if (account.emby) request(account.client(), Request.Builder().url(account.base+"Sessions/Logout").post(ByteArray(0).toRequestBody()).build())
    }
    fun list(account: LibraryAccount, path: String): List<LibraryItem> {
        val http = account.client()
        if (!account.emby) {
            val url = path.ifEmpty { account.base }
            val body = """<propfind xmlns="DAV:"><prop><resourcetype/></prop></propfind>"""
            val req = Request.Builder().url(url).header("Depth","1").method("PROPFIND",body.toRequestBody("application/xml".toMediaType())).build()
            return dav(request(http, req),url)
        }
        val root = account.base.toHttpUrl().newBuilder().addPathSegment("Users").addPathSegment(account.userId)
        if (path.isEmpty()) root.addPathSegment("Views") else root.addPathSegment("Items").addQueryParameter("ParentId",path)
        val response = JSONObject(request(http,Request.Builder().url(root.build()).build())).getJSONArray("Items")
        return (0 until response.length()).mapNotNull {
            val item = response.getJSONObject(it)
            val id = item.getString("Id")
            val folder = path.isEmpty() || item.optBoolean("IsFolder")
            if (!folder && item.optString("MediaType") != "Video" && item.optString("Type") !in listOf("Movie","Episode","Video")) return@mapNotNull null
            val prefix = if (item.has("IndexNumber")) "${item.optInt("IndexNumber")} · " else ""
            val target = if (folder) id else account.base.toHttpUrl().newBuilder().addPathSegment("Videos").addPathSegment(id)
                .addPathSegment("stream").addQueryParameter("Static","true").build().toString()
            LibraryItem(prefix + item.getString("Name"),target,folder)
        }
    }
    fun dav(xml: String, current: String): List<LibraryItem> {
        val base = current.toHttpUrl()
        val doc = Jsoup.parse(xml,"",Parser.xmlParser())
        val nodes = doc.getAllElements()
        require(nodes.any { it.tagName().substringAfterLast(':').equals("multistatus",true) })
        return nodes.filter { it.tagName().substringAfterLast(':').equals("response",true) }.mapNotNull { node ->
            val children = node.getAllElements()
            val href = children.firstOrNull { it.tagName().substringAfterLast(':').equals("href",true) }?.text() ?: return@mapNotNull null
            val url = base.resolve(href) ?: return@mapNotNull null
            if (url.host != base.host || url.scheme != base.scheme || url.port != base.port ||
                !url.encodedPath.startsWith(base.encodedPath.trimEnd('/')+"/") ||
                url.encodedPath.trimEnd('/') == base.encodedPath.trimEnd('/')) return@mapNotNull null
            val folder = children.any { it.tagName().substringAfterLast(':').equals("collection",true) }
            val title = url.pathSegments.lastOrNull { it.isNotBlank() } ?: return@mapNotNull null
            if (!folder && title.substringAfterLast('.').lowercase() !in setOf("mp4","mkv","avi","ts","mov","webm","m4v","flv","m2ts")) return@mapNotNull null
            LibraryItem(title,if (folder && !url.encodedPath.endsWith("/")) url.newBuilder().addPathSegment("").build().toString() else url.toString(),folder)
        }.sortedWith(compareByDescending<LibraryItem> { it.folder }.thenBy { it.title })
    }
}
