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
        assertEquals(listOf("https://gh-proxy.com/$url", "https://gh-proxy.org/$url", url), CatTvUpdater.downloadUrls(url, true))
        assertEquals(listOf("https://gh-proxy.org/$url", "https://gh-proxy.com/$url", url),
            CatTvUpdater.downloadUrls(url, true, secondFirst = true))
        assertEquals(listOf(url), CatTvUpdater.downloadUrls(url, false))
        assertEquals(listOf("$url?sig=test"), CatTvUpdater.downloadUrls("$url?sig=test", true))
        assertTrue(runCatching { CatTvUpdater.downloadUrls("https://example.org/app.apk", true) }.isFailure)
    }

    @Test fun bothProxiesFailThenRetryOriginalOnce() = kotlinx.coroutines.runBlocking {
        val calls = mutableListOf<String>()
        val result = CatTvUpdater.downloadWithFallback(url,true) {
            calls.add(it)
            if (it != url) error("bad digest")
            "ok"
        }
        assertEquals("ok", result)
        assertEquals(listOf("https://gh-proxy.com/$url", "https://gh-proxy.org/$url", url), calls)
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

    @Test fun fourPartVersionsWorkOnBothRoutes() = kotlinx.coroutines.runBlocking {
        val apk = mobileApk.replace("1.4.3", "1.4.5.1").replace("_195_", "_252_")
        val asset = org.json.JSONObject().put("name", apk.substringAfterLast('/'))
            .put("digest", "sha256:$digest").put("size", 83475969).put("browser_download_url", apk)
        val feed = JSONArray("""[{"tag_name":"v1.4.5"},{"tag_name":"v1.4.5.99.1"}]""")
            .put(org.json.JSONObject().put("tag_name", "v1.4.5.1").put("assets", JSONArray().put(asset)))
        for (useApi in listOf(true, false)) {
            fun read(route: String): String {
                if (route == api) return if (useApi) feed.toString() else error("offline")
                return manifest().put("version", "1.4.5.1").put("url", apk).toString()
            }
            assertEquals(apk, CatTvUpdater.checkFeeds(packageId, "1.4.5", read = ::read)?.assetUrl)
            assertNull(CatTvUpdater.checkFeeds(packageId, "1.4.5.1", read = ::read))
            assertNull(CatTvUpdater.checkFeeds(packageId, "1.4.6", read = ::read))
        }
        feed.put(org.json.JSONObject().put("tag_name", "v1.4.6"))
        assertEquals("v1.4.6", CatTvUpdater.selectMobileRelease(feed)?.getString("tag_name"))
    }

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

    @Test fun previewOptInAndTestPackagesStaySeparate() = kotlinx.coroutines.runBlocking {
        val test = "CatTV-1.4.4-243-ARM64-Test.apk"
        val releases = """[
            {"tag_name":"v1.4.3","assets":[{"name":"${mobileApk.substringAfterLast('/')}","digest":"sha256:$digest",
                "size":123,"browser_download_url":"$mobileApk"}]},
            {"tag_name":"v1.4.4","prerelease":true,"assets":[
                {"name":"$test","digest":"sha256:$digest","size":456,"browser_download_url":"${url.substringBeforeLast('/')}/$test"},
                {"name":"mobile_coexist_arm64-v8a.apk","digest":"sha256:$digest","size":123,
                    "browser_download_url":"${url.substringBeforeLast('/')}/mobile_coexist_arm64-v8a.apk"}]}
        ]"""
        val pkg = CatTvUpdater.TEST_PACKAGE
        assertNull(CatTvUpdater.checkFeeds(pkg, "1.4.4", false, 242) { releases })
        assertNull(CatTvUpdater.checkFeeds(pkg, "1.4.4", true, 243) { releases })
        val next = CatTvUpdater.checkFeeds(pkg, "1.4.4", true, 242) { releases }
        assertEquals(243, next?.buildNumber)
        assertTrue(next?.assetUrl.orEmpty().endsWith(test))
        assertEquals("1.4.3", CatTvUpdater.checkFeeds(packageId, "1.4.2") { releases }?.versionName)
        val preview = CatTvUpdater.checkFeeds(packageId, "1.4.2", true) { releases }
        assertEquals("1.4.4", preview?.versionName)
        assertEquals(true, preview?.preview)
        assertTrue(preview?.assetUrl.orEmpty().endsWith("_coexist_arm64-v8a.apk"))
    }

    @Test fun probesBoundReadsRejectTruncationAndWebPages() {
        val sample = java.io.ByteArrayInputStream(byteArrayOf(80, 75, 3, 4) + ByteArray(300000))
        CatTvUpdater.readSample(sample, 300004)
        assertEquals(300004 - 256 * 1024, sample.available())
        for (invalid in listOf("<html>".toByteArray(), byteArrayOf(80, 75, 3, 4))) {
            assertTrue(runCatching { CatTvUpdater.readSample(invalid.inputStream(), 123) }.isFailure)
        }
    }

    @Test fun originSelectedFirstStillFailsOverToBothLines() = kotlinx.coroutines.runBlocking {
        val tried = mutableListOf<String>()
        CatTvUpdater.downloadWithFallback(url, false, directFirst = true) {
            tried.add(it)
            if (tried.size < 3) error("retry")
        }
        assertEquals(CatTvUpdater.lines(CatTvUpdater.UpdateInfo("1.4.0", url, digest, 100)), tried)
    }

    @Test fun optInSchedulesOneJobAndClearsStaleOffersOnChannelChange() = kotlinx.coroutines.runBlocking {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences("mobile_updates", 0)
        prefs.edit().clear().commit()
        val checks = UpdateChecks(app)
        val jobs = app.getSystemService(android.app.job.JobScheduler::class.java)
        fun scheduled() = jobs.allPendingJobs.filter { it.service.className == UpdateCheckJob::class.java.name }
        assertFalse(checks.automatic)
        assertNull(checks.check(true) { error("no check when disabled") })
        assertTrue(checks.setAutomatic(true))
        assertTrue(checks.schedule())
        val job = scheduled().single()
        assertEquals(86400000L, job.intervalMillis)
        assertTrue(job.isPersisted)
        assertEquals(android.app.job.JobInfo.NETWORK_TYPE_ANY, job.networkType)
        assertTrue(checks.due())
        val update = CatTvUpdater.UpdateInfo("1.4.5", mobileApk, digest, 12345, "changes")
        assertEquals(update, checks.check(true) { update })
        assertFalse(checks.due())
        assertEquals(update, UpdateChecks(app).cached())
        assertNull(checks.check(true) { error("should only run once in 24 hours") })
        assertTrue(checks.due(System.currentTimeMillis() + 86400001L))
        checks.setChannel(!checks.preview)
        assertNull(checks.cached())
        assertTrue(checks.due())
        assertTrue(checks.setAutomatic(false))
        assertTrue(scheduled().isEmpty())
        assertFalse(checks.due())
        assertEquals(update, checks.check { update })
        prefs.edit().clear().commit()
        Unit
    }

    @Test fun disablingAutomaticChecksDiscardsInFlightJob() = kotlinx.coroutines.runBlocking {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val checks = UpdateChecks(app)
        checks.setAutomatic(true)
        val offered = checks.check(true) {
            checks.setAutomatic(false)
            CatTvUpdater.UpdateInfo("1.4.5", mobileApk, digest, 12345)
        }
        assertNull(offered)
        assertNull(checks.cached())
    }
}
