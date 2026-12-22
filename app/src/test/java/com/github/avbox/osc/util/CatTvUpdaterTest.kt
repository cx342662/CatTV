package com.github.avbox.osc.util

import android.app.Application
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, manifest = Config.NONE, sdk = [35])
class CatTvUpdaterTest {
    private val url = "https://github.com/cx342662/CatTV/releases/download/v1.4.0/mobile.apk"

    @Test fun onlyPublicProjectApksUseProxy() {
        assertEquals(listOf("https://gh-proxy.com/$url", url), CatTvUpdater.downloadUrls(url, true))
        assertEquals(listOf(url), CatTvUpdater.downloadUrls(url, false))
        assertEquals(listOf("$url?sig=test"), CatTvUpdater.downloadUrls("$url?sig=test", true))
        assertTrue(runCatching { CatTvUpdater.downloadUrls("https://example.org/app.apk", true) }.isFailure)
    }

    @Test fun proxyFailureRetriesOriginalOnce() = kotlinx.coroutines.runBlocking {
        val calls = mutableListOf<String>()
        val result = CatTvUpdater.downloadWithFallback(url,true) {
            calls.add(it)
            if (it != url) error("bad digest")
            "ok"
        }
        assertEquals("ok", result)
        assertEquals(listOf("https://gh-proxy.com/$url", url), calls)
    }

    @Test fun cancelledDownloadDoesNotRetry() = kotlinx.coroutines.runBlocking {
        var calls = 0
        val result = runCatching {
            CatTvUpdater.downloadWithFallback<Unit>(url, true) {
                calls++
                throw kotlinx.coroutines.CancellationException()
            }
        }
        assertTrue(result.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertEquals(1, calls)
    }

    @Test fun tvLatestDoesNotHideMobileUpdate() {
        val releases = JSONArray("""[{"tag_name":"tv-arm32-v70"},{"tag_name":"v1.3.4"},{"tag_name":"v1.3.5","body":"评分修复"}]""")
        val selected = CatTvUpdater.selectMobileRelease(releases)
        assertEquals("v1.3.5", selected?.getString("tag_name"))
        assertEquals("评分修复", selected?.getString("body"))
    }
    @Test fun draftAndPrereleaseAreNotOffered() {
        val releases = JSONArray("""[{"tag_name":"v1.4.0","draft":true},{"tag_name":"v1.3.9","prerelease":true},{"tag_name":"v1.3.5"}]""")
        assertEquals("v1.3.5", CatTvUpdater.selectMobileRelease(releases)?.getString("tag_name"))
    }

    private val packageId = "com.cattv.mobile"
    private val api = "https://api.github.com/repos/cx342662/CatTV/releases?per_page=100"
    private val manifestUrl = "https://github.com/cx342662/CatTV/releases/latest/download/mobile-update.json"
    private val mobileApk = "https://github.com/cx342662/CatTV/releases/download/v1.4.3/CatTV_1.4.3_195_coexist_arm64-v8a.apk"
    private val digest = "d7".repeat(32)
    private fun manifest() = org.json.JSONObject().put("version", "1.4.3").put("packageName", packageId)
        .put("url", mobileApk).put("sha256", digest).put("size", 83475969).put("notes", "弹幕匹配")

    @Test fun interruptedGithubConnectionsUseAcceleratedManifest() = kotlinx.coroutines.runBlocking {
        val routes = mutableListOf<String>()
        val update = CatTvUpdater.checkFeeds(packageId, "1.4.2") {
            routes += it
            when (it) {
                api -> throw java.io.IOException("HTTP 403")
                manifestUrl -> throw java.io.EOFException("unexpected end of stream")
                else -> manifest().toString()
            }
        }
        assertEquals(listOf(api, manifestUrl, "https://gh-proxy.com/$manifestUrl"), routes)
        assertEquals(CatTvUpdater.UpdateInfo("1.4.3", mobileApk, digest, 83475969), update)
    }

    @Test fun truncatedReleaseListUsesDirectManifestFirst() = kotlinx.coroutines.runBlocking {
        val routes = mutableListOf<String>()
        val update = CatTvUpdater.checkFeeds(packageId, "1.4.2") {
            routes += it
            if (it == api) "[{" else manifest().toString()
        }
        assertEquals(listOf(api, manifestUrl), routes)
        assertEquals("弹幕匹配", update?.releaseNotes)
    }

    @Test fun noUpdateDoesNotContactProxy() = kotlinx.coroutines.runBlocking {
        val routes = mutableListOf<String>()
        assertNull(CatTvUpdater.checkFeeds(packageId, "1.4.3") {
            routes += it
            """[{"tag_name":"v1.4.3"}]"""
        })
        assertEquals(listOf(api), routes)
    }

    @Test fun relayCannotSupplyOtherPackagesVersionsOrPaths() = kotlinx.coroutines.runBlocking {
        for (bad in listOf(
            manifest().put("packageName", "com.other"),
            manifest().put("version", "1.4.4"),
            manifest().put("version", "1.4.3b"),
            manifest().put("url", "https://example.org/app.apk"),
            manifest().put("url", mobileApk + "?key=secret"),
            manifest().put("url", mobileApk.replace("CatTV_", "../CatTV_")),
            manifest().put("size", 0),
            manifest().put("size", 268435456),
            manifest().put("sha256", "z".repeat(64))
        )) {
            val result = runCatching {
                CatTvUpdater.checkFeeds(packageId, "1.4.2") {
                    if (it == api || it == manifestUrl) throw java.io.EOFException()
                    bad.toString()
                }
            }
            assertTrue(result.isFailure)
        }
    }

    @Test fun cancelledCheckStopsImmediately() = kotlinx.coroutines.runBlocking {
        var calls = 0
        val result = runCatching {
            CatTvUpdater.checkFeeds(packageId, "1.4.2") {
                calls++
                throw kotlinx.coroutines.CancellationException()
            }
        }
        assertTrue(result.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertEquals(1, calls)
    }

    @Test fun otherAppIdDoesNotUseMobileManifest() = kotlinx.coroutines.runBlocking {
        val routes = mutableListOf<String>()
        val failed = runCatching {
            CatTvUpdater.checkFeeds("com.cattv.mobilg", "1.4.2") {
                routes += it
                throw java.io.EOFException()
            }
        }
        assertTrue(failed.isFailure)
        assertEquals(listOf(api), routes)
    }
}
