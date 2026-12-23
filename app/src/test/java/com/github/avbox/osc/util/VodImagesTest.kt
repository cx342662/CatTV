package com.github.avbox.osc.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VodImagesTest {
    @Test fun visibleHeroUsesSmallPublicPreviewWithoutRewritingPrivateUrls() {
        val base = KVKeys.TMDB_IMAGE_BASE_DEFAULT
        val url = "$base/original/hero.jpg"
        assertEquals("$base/w342/hero.jpg", VodImages.heroPreviewUrl(url, null))
        assertEquals("https://image.tmdb.org/t/p/w342/bg.png",
            VodImages.heroPreviewUrl("https://image.tmdb.org/t/p/w1280/bg.png", null))
        assertNull(VodImages.heroPreviewUrl("$base/w342/hero.jpg", null))
        assertNull(VodImages.heroPreviewUrl("$url?token=private", null))
        assertNull(VodImages.heroPreviewUrl("$url@Cookie=private", null))
        assertEquals("site", VodImages.heroPreviewUrl("https://custom.test/t/p/original/a.jpg", "site"))
    }

    @Test fun bundledImageMirrorUsesOnlyPublicArtworkFallback() {
        fun host(url: String) = VodImages.alternateImageHost(okhttp3.Request.Builder().url(url).build().url)
        val base = KVKeys.TMDB_IMAGE_BASE_DEFAULT
        assertEquals("image.tmdb.org", host("$base/original/hero.jpg"))
        assertNull(host("$base/original/hero.jpg?token=a"))
        assertNull(host("$base/original/hero.jpg@Cookie=secret"))
        assertNull(host("$base/user/profile"))
    }

    @Test fun stalledDefaultMirrorFallsBackButPrivateRequestsStayOnTheirHost() {
        val attempts = mutableListOf<String>()
        val client = okhttp3.OkHttpClient.Builder()
            .addInterceptor { chain -> chain.proceed(VodImages.posterRequest(chain.request())) }
            .addInterceptor { chain -> VodImages.retryPoster(chain) }
            .addInterceptor { chain ->
                val request = chain.request()
                attempts += request.url.host
                if (request.url.host != "image.tmdb.org") throw java.net.SocketTimeoutException()
                assertTrue(chain.connectTimeoutMillis() <= 4000)
                assertTrue(chain.readTimeoutMillis() <= 7000)
                assertNull(request.header("Cookie"))
                okhttp3.Response.Builder().protocol(okhttp3.Protocol.HTTP_1_1)
                    .request(request).code(200).message("OK").build()
            }.build()
        val url = KVKeys.TMDB_IMAGE_BASE_DEFAULT + "/original/poster.jpg"
        client.newCall(okhttp3.Request.Builder().url(url).build()).execute().use { assertTrue(it.isSuccessful) }
        assertEquals(listOf("img.amodb.dev", "image.tmdb.org"), attempts)
        listOf("?token=a", "@Cookie=secret", "@Referer=https://site.test/").forEach { suffix ->
            attempts.clear()
            val request = okhttp3.Request.Builder().url(url + suffix).build()
            val result = runCatching { client.newCall(request).execute().use { it.code } }
            assertTrue(result.exceptionOrNull() is java.net.SocketTimeoutException)
            assertEquals(listOf("img.amodb.dev"), attempts)
        }
    }

    @Test fun preservePostersUnlessMemoryIsTight() {
        val mb = 1024L * 1024
        assertEquals(false, ImgUtil.shouldTrimPosters(false, 120 * mb, 256 * mb))
        assertTrue(ImgUtil.shouldTrimPosters(true, 120 * mb, 256 * mb))
        assertTrue(ImgUtil.shouldTrimPosters(false, 210 * mb, 256 * mb))
        assertTrue(ImgUtil.shouldTrimPosters(false, 100 * mb, 128 * mb))
    }

    @Test fun animePostersKeepTheSameImageAcrossHostsAndSizes() {
        val original = "https://img3.doubanio.com/view/photo/s_ratio_poster/public/p2937733578.jpg"
        val primary = original.replace("img3", "img9")
        for (url in listOf(original, primary, original.replace("s_ratio", "m_ratio"),
                original.replace("s_ratio", "l_ratio"))) {
            assertEquals(listOf(primary, original), VodImages.animePosterUrls(url))
        }
        val another = original.replace("img3", "img2")
        assertEquals(listOf(primary, another), VodImages.animePosterUrls(another))
    }

    @Test fun animePostersNeverReplayHeadersOrSignedUrlsOnAnotherHost() {
        val original = "https://img3.doubanio.com/view/photo/s_ratio_poster/public/p123.jpg"
        for (url in listOf(original + "?sig=abc", original + "@Cookie=abc",
                original + "@Referer=https://example.org/", original.replace("img3.", "other."),
                original.replace("https", "http"), original.replace("public", "private"))) {
            assertEquals(listOf(url), VodImages.animePosterUrls(url))
        }
        assertTrue(VodImages.animePosterUrls(null).isEmpty())
        assertTrue(VodImages.animePosterUrls(" ").isEmpty())
    }

    @Test fun fallbackOnlyForSmallDoubanPosters() {
        val small = "https://img3.doubanio.com/view/photo/s_ratio_poster/public/p123.jpg"
        val medium = small.replace("s_ratio", "m_ratio")
        check(VodImages.mediumPosterFallback(small) == medium)
        check(VodImages.mediumPosterFallback(medium) == null)
        check(VodImages.mediumPosterFallback(small + "?token=1") == null)
    }

    @Test fun cardImageUsesNativeSizeAndKeepsHeaders() {
        val small = "https://image.tmdb.org/t/p/w342/test.jpg@Referer=https://example.com/"
        assertEquals(small.replace("w342","original"), VodImages.cardPosterUrl(small,1000))
        assertEquals(small.replace("w342","w780"), VodImages.cardPosterUrl(small,460))
        val signed = small.substringBefore("@") + "?sig=test"
        assertEquals(signed, VodImages.cardPosterUrl(signed,1200))
    }
    @Test fun bundledKeyIsScopedToOfficialHosts() {
        assertEquals("user", TmdbImages.selectKey(" user ", "", "default"))
        assertEquals("default", TmdbImages.selectKey("", "", "default"))
        assertEquals("", TmdbImages.selectKey("", "https://api.tmdb.org.example.com", "default"))
        assertEquals("", TmdbImages.selectKey("", "", ""))
    }

    @Test fun heroUpgradesKnownPublicSizesOnly() {
        val tmdb="https://image.tmdb.org/t/p/w342/abc.jpg"
        val db="https://img1.doubanio.com/view/photo/m_ratio_poster/public/p123.jpg"
        assertEquals(tmdb.replace("w342","w780"),VodImages.largePosterUrl(tmdb))
        assertEquals(db.replace("/m_","/l_"),VodImages.largePosterUrl(db))
        for (raw in listOf(tmdb+"?sign=1",db+"?sign=2",tmdb.replace("image.tmdb.org","example.org")))
            assertEquals(raw,VodImages.largePosterUrl(raw))
    }

    @Test fun onlyResizePublicPosters() {
        val url = "https://img3.doubanio.com/view/photo/l_ratio_poster/public/p480747492.jpg"
        val suffix = "@Referer=https://example.org/"
        assertEquals(url.replace("/l_", "/m_") + suffix, VodImages.thumbnailUrl(url + suffix))
        for (other in listOf(url + "?sign=abc", url.replace("img3.doubanio.com","example.org"),
            url.replace("/l_", "/s_"), "data:image/png;base64,AAAA")) {
            assertEquals(other, VodImages.thumbnailUrl(other))
        }
        assertNull(VodImages.thumbnailUrl(null))
    }

    @Test fun doubanHeadersAreParsedBeforeDefaults(){
        val url="https://img3.doubanio.com/view/photo/s_ratio_poster/public/p1.jpg"
        fun build(s:String)=VodImages.posterRequest(okhttp3.Request.Builder().url(s).build())
        val custom=build(url+"@Referer=https://example.org/@User-Agent=Custom")
        assertEquals(url,custom.url.toString())
        assertEquals("Custom",custom.header("User-Agent"))
        assertEquals("https://example.org/",custom.header("Referer"))
        val json=build(url+"@Headers=%7B%22Referer%22%3A%22https%3A%2F%2Fm.douban.com%2F%22%7D")
        assertEquals(url,json.url.toString())
        assertEquals("https://m.douban.com/",json.header("Referer"))
        assertEquals("https://movie.douban.com/",build(url).header("Referer"))
    }

    @Test
    fun alternateOnlyForPublicTmdbImages() {
        fun host(url: String) = VodImages.alternateImageHost(okhttp3.Request.Builder().url(url).build().url)
        assertEquals("image.tmdb.org", host("https://images.tmdb.org/t/p/w780/a.jpg"))
        assertEquals("images.tmdb.org", host("https://image.tmdb.org/t/p/original/b.png"))
        assertNull(host("https://example.com/t/p/w780/a.jpg"))
        assertNull(host("https://image.tmdb.org/t/p/w780/a.jpg?token=test"))
        assertNull(host("https://image.tmdb.org/other"))
    }


    @Test
    fun upgradesDoubanSmallPosterToLarge() {
        assertEquals(
            "https://img3.doubanio.com/view/photo/l_ratio_poster/public/p2931851430.jpg",
            VodImages.largePosterUrl("https://img3.doubanio.com/view/photo/s_ratio_poster/public/p2931851430.jpg"),
        )
    }

    @Test
    fun keepsExtendedHeaderSuffix() {
        val raw = "https://img3.doubanio.com/view/photo/s_ratio_poster/public/p1.jpg@Headers={\"Referer\":\"https://movie.douban.com/\"}"
        val upgraded = VodImages.largePosterUrl(raw).orEmpty()
        assertTrue(upgraded.startsWith("https://img3.doubanio.com/view/photo/l_ratio_poster/public/p1.jpg@Headers="))
        assertTrue(upgraded.endsWith("@Headers={\"Referer\":\"https://movie.douban.com/\"}"))
    }

    @Test
    fun doesNotTouchNonDoubanUrl() {
        assertEquals("https://cdn.example.com/a.jpg", VodImages.largePosterUrl("https://cdn.example.com/a.jpg"))
    }

    @Test
    fun nonDoubanWithSuffixStaysRaw() {
        val raw = "https://cdn.example.com/a.jpg@Referer=https://x.com/"
        assertEquals(raw, VodImages.largePosterUrl(raw))
    }

    @Test
    fun doesNotTouchDataUri() {
        val raw = "data:image/png;base64,AAAA"
        assertEquals(raw, VodImages.largePosterUrl(raw))
    }

    @Test
    fun doesNotTouchLargePosterAgain() {
        val raw = "https://img3.doubanio.com/view/photo/l_ratio_poster/public/p1.jpg"
        assertEquals(raw, VodImages.largePosterUrl(raw))
    }

    @Test
    fun nullStaysNull() {
        assertNull(VodImages.largePosterUrl(null))
    }
}
