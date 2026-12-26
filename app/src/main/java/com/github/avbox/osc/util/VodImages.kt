package com.github.avbox.osc.util

import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.google.gson.Gson
import com.google.gson.JsonObject
import java.io.File
import java.net.URLDecoder
import java.util.concurrent.TimeUnit
import okhttp3.Cache
import okhttp3.Call
import okhttp3.Dispatcher
import okhttp3.Request
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.OkHttpClient

object VodImages {

    @Volatile
    @JvmStatic
    var dnsProvider: (() -> Dns?)? = null

    private const val PIC_HTTP_CACHE_MB = 250L
    private const val DOUBAN_SMALL_POSTER = "/s_ratio_poster/"
    private const val DOUBAN_LARGE_POSTER = "/l_ratio_poster/"
    @Volatile
    private var picCacheDir: File? = null

    fun init() {
        SingletonImageLoader.setSafe { appContext ->
            ImageLoader.Builder(appContext)
                .components {
                    add(CoilBridge.okhttpFetcher { posterCalls })
                }
                .crossfade(true)
                .build()
        }
    }

    private fun picCache(): File? {
        picCacheDir?.let { return it }
        val dir = File(requireNotNull(AppContextHolder.context()) { "app context not initialized" }.cacheDir, "pic_http_cache")
        picCacheDir = dir
        return dir
    }

    // Only used between Coil and the call factory. Never send this header to a server.
    private const val HERO_HEADER = "X-CatTV-Visible-Poster"
    private val heroHeaders = NetworkHeaders.Builder().set(HERO_HEADER, "1").build()

    internal fun ImageRequest.Builder.visiblePoster() = httpHeaders(heroHeaders)

    private val posterCalls = object : Call.Factory {
        override fun newCall(request: Request): Call {
            LibrarySources.call(request)?.let { return it }
            if (request.header(HERO_HEADER) == null) return sharedPicClient.newCall(request)
            return heroClient.newCall(request.newBuilder().removeHeader(HERO_HEADER).build())
        }
    }

    // Share connections and disk cache, but avoid queueing the visible hero behind
    // rows of thumbnails, episode stills, logos and next-page prefetches.
    private val heroClient by lazy {
        sharedPicClient.newBuilder()
            .dispatcher(Dispatcher().apply { maxRequests = 4; maxRequestsPerHost = 3 })
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(7, TimeUnit.SECONDS)
            .callTimeout(18, TimeUnit.SECONDS)
            .build()
    }

    private val sharedPicClient: OkHttpClient by lazy { OkHttpClient.Builder()
        .dns { hostname -> (dnsProvider?.invoke() ?: Dns.SYSTEM).lookup(hostname) }
        .cache(picCache()?.let { Cache(it, PIC_HTTP_CACHE_MB * 1024L * 1024L) })
        .addInterceptor(picHeaderInterceptor)
        .addInterceptor { chain -> retryPoster(chain) }
        .addNetworkInterceptor(picForceCacheInterceptor)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()
    }

    internal fun alternateImageHost(url: okhttp3.HttpUrl): String? {
        if (!url.isHttps || url.port != 443 || !url.encodedPath.startsWith("/t/p/") ||
            url.query != null || url.username.isNotEmpty() || url.password.isNotEmpty()) return null
        return when (url.host) {
            "img.amodb.dev" -> if (publicPosterPath.matches(url.encodedPath)) "image.tmdb.org" else null
            "images.tmdb.org" -> "image.tmdb.org"
            "image.tmdb.org" -> "images.tmdb.org"
            else -> null
        }
    }

    // Use the same small image and cache key for the anime row, grid, prefetch and category.
    // Only switch hosts for public artwork, never for header overrides or signed URLs.
    private val publicPosterPath = Regex("""/t/p/(?:original|[wh]\d+)/[\w-]+\.(?:jpg|jpeg|png|webp)""")
    private val largePublicArt = Regex(
        """(https://(?:img\.amodb\.dev|images?\.tmdb\.org)/t/p/)(?:original|w780|w1280)(/[\w-]+\.(?:jpg|jpeg|png|webp))"""
    )

    /** Only resize public image paths. Never rewrite private mirrors, tokens or site headers. */
    internal fun heroPreviewUrl(url: String?, site: String?): String? {
        val large = url?.let(largePublicArt::matchEntire)
        if (large != null) {
            return large.groupValues[1] + "w342" + large.groupValues[2]
        }
        val thumb = thumbnailUrl(url)
        return thumb?.takeIf { it != url } ?: site?.takeIf { it.isNotBlank() && it != url }
    }

    internal fun isPublicPoster(url: String) = smallDouban.matches(url) || publicLargePoster.matches(url)

    internal fun animePosterUrls(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        if (!isPublicPoster(raw)) return listOf(raw)
        val path = "/view/photo/s_ratio_poster/public/" + raw.substringAfterLast('/')
        val primary = "https://img9.doubanio.com"
        val original = raw.substringBefore("/view/photo/")
        val alternate = if (original == primary) "https://img3.doubanio.com" else original
        return listOf(primary + path, alternate + path)
    }

    internal fun mediumPosterFallback(url: String): String? =
        url.takeIf { smallDouban.matches(it) && "/s_ratio_poster/" in it }
            ?.replace("/s_ratio_poster/", "/m_ratio_poster/")

    internal fun retryPoster(chain: Interceptor.Chain): okhttp3.Response {
        val request = chain.request()
        if(request.method=="GET" && request.url.host.endsWith(".doubanio.com")){
            val medium = mediumPosterFallback(request.url.toString())
            if (medium != null) {
                val attempt = chain.withConnectTimeout(3, TimeUnit.SECONDS).withReadTimeout(4, TimeUnit.SECONDS)
                try {
                    val response = attempt.proceed(request)
                    if (response.isSuccessful && !response.header("Content-Type").orEmpty().startsWith("text/html", true)) return response
                    response.close()
                } catch (error: java.io.IOException) {
                    if (chain.call().isCanceled()) throw error
                }
                return attempt.proceed(request.newBuilder().url(medium).build())
            }
            val response=chain.proceed(request)
            if(response.networkResponse!=null || response.cacheResponse==null ||
                (response.isSuccessful && !response.header("Content-Type").orEmpty().startsWith("text/html",true))) return response
            response.close()
            return chain.proceed(request.newBuilder().cacheControl(okhttp3.CacheControl.FORCE_NETWORK).build())
        }
        val host = alternateImageHost(request.url)
        if (host == null || request.method != "GET" || request.header("Authorization") != null ||
            request.header("Cookie") != null || HeaderMarker.containsMatchIn(chain.call().request().url.toString())
        ) return chain.proceed(request)
        val attempt = chain.withConnectTimeout(4, TimeUnit.SECONDS).withReadTimeout(7, TimeUnit.SECONDS)
        try {
            val result = attempt.proceed(request)
            if (result.code !in 500..599 && result.code != 408 &&
                !result.header("Content-Type").orEmpty().startsWith("text/html", true)) return result
            result.close()
        } catch (error: java.io.IOException) {
            if (chain.call().isCanceled()) throw error
        }
        val alternate = request.url.newBuilder().host(host).build()
        return attempt.proceed(okhttp3.Request.Builder().url(alternate).build())
    }

    private val picForceCacheInterceptor = Interceptor { chain ->
        val response = chain.proceed(chain.request())
        val cc = response.header("Cache-Control")
        if (response.isSuccessful && response.header("Content-Type").orEmpty().startsWith("image/",true) && cc != null && (cc.contains("no-store") || cc.contains("no-cache") || cc.contains("max-age=0"))) {
            response.newBuilder()
                .removeHeader("Cache-Control")
                .removeHeader("Pragma")
                .header("Cache-Control", "public, max-age=604800")
                .build()
        } else {
            response
        }
    }

    private val picHeaderInterceptor = Interceptor { chain ->
        chain.proceed(posterRequest(chain.request()))
    }

    internal fun posterRequest(request:okhttp3.Request):okhttp3.Request {
        val parsed=parseVodPicUrl(request.url.toString())
        val builder=request.newBuilder()
        if(parsed!=null){
            builder.url(parsed.first)
            parsed.second.forEach { (key,value) -> builder.header(key,value) }
        }
        val clean=builder.build()
        return if(clean.url.host.endsWith(".doubanio.com") && clean.header("Referer")==null)
            clean.newBuilder().header("Referer","https://movie.douban.com/").build()
        else clean
    }

    private val HeaderMarker = Regex("@(?:Headers|Cookie|User-Agent|Referer)=")

    private fun parseVodPicUrl(raw: String): Pair<String, Map<String, String>>? {
        if (raw.startsWith("data:")) return null
        val headerStart = HeaderMarker.find(raw)?.range?.first ?: return null

        fun grab(key: String): String? =
            if (raw.contains("$key=")) raw.split("$key=")[1].split("@")[0] else null

        val url = raw.substring(0, headerStart)
        if (url.isEmpty()) return null

        val headers = LinkedHashMap<String, String>()
        fun put(k: String, v: String?) {
            if (!v.isNullOrEmpty()) headers[k] = v
        }
        grab("@Headers")?.let { json ->
            try {
                val decoded = URLDecoder.decode(json, "UTF-8")
                val obj = Gson().fromJson(decoded, JsonObject::class.java)
                for (key in obj.keySet()) put(key, obj.get(key).asString)
            } catch (ignored: Throwable) {
                AppLog.d("VodImages", "pic url @Headers decode failed, skip extra headers")
            }
        }
        put("Cookie", grab("@Cookie"))
        put("User-Agent", grab("@User-Agent"))
        put("Referer", grab("@Referer"))
        return url to headers
    }

    // Only resize unsigned public Douban posters. Keep TVBox header suffixes intact.
    private val publicLargePoster = Regex(
        """^(https://img\d*\.doubanio\.com/view/photo/)l_ratio_poster(/public/p\d+\.(?:jpg|jpeg|webp|png))$"""
    )

    fun thumbnailUrl(raw: String?): String? {
        if (raw == null || !raw.startsWith("https://img")) return raw
        val url = raw.substringBefore('@')
        if (!publicLargePoster.matches(url)) return raw
        return url.replace(DOUBAN_LARGE_POSTER, "/m_ratio_poster/") + raw.substring(url.length)
    }

    private val smallDouban = Regex("""https://img\d*\.doubanio\.com/view/photo/[sm]_ratio_poster/public/p\d+\.(?:jpg|jpeg|webp|png)""")
    private val smallTmdb = Regex("""https://images?\.tmdb\.org/t/p/w(?:92|154|185|342|500)/[\w-]+\.(?:jpg|png|webp)""")

    private val sizedCardImage = Regex("""https://images?\.tmdb\.org/t/p/w(?:92|154|185|342|500|780)/[\w-]+\.(?:jpg|png|webp)""")

    internal fun cardPosterUrl(raw: String?, width: Int): String? {
        val url = raw?.substringBefore('@') ?: return null
        if (width > 780 && sizedCardImage.matches(url)) {
            return url.substringBefore("/t/p/") + "/t/p/original/" + url.substringAfterLast('/') + raw.substring(url.length)
        }
        return largePosterUrl(raw)
    }

    fun largePosterUrl(raw: String?): String? {
        if (raw.isNullOrEmpty() || !raw.startsWith("https://")) return raw
        val url = raw.substringBefore('@')
        val upgraded = when {
            smallDouban.matches(url) -> url.replace(DOUBAN_SMALL_POSTER, DOUBAN_LARGE_POSTER)
                .replace("/m_ratio_poster/", DOUBAN_LARGE_POSTER)
            smallTmdb.matches(url) -> url.substringBefore("/t/p/") + "/t/p/w780/" + url.substringAfterLast('/')
            else -> return raw
        }
        return upgraded + raw.substring(url.length)
    }
}
