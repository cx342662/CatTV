package com.github.avbox.osc.util

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import com.github.avbox.osc.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * CatTV's opt-in updater. Sources updates exclusively from the project's GitHub Releases.
 * Never installs a release with a different package ID, missing digest, or different signing
 * certificate. Install is always confirmed by Android's system package installer.
 */
object CatTvUpdater {
    private const val RELEASE_API = "https://api.github.com/repos/cx342662/CatTV/releases?per_page=100"
    private const val MAX_APK_BYTES = 250L * 1024 * 1024
    private val downloadLock = Mutex()

    data class UpdateInfo(
        val versionName: String,
        val assetUrl: String,
        val expectedSha256: String,
        val assetSize: Long,
        val releaseNotes: String = "",
        val preview: Boolean = false,
        val buildNumber: Int? = null,
    )

    private const val RELEASES = "https://github.com/cx342662/CatTV/releases/"
    private const val MANIFEST = RELEASES + "latest/download/mobile-update.json"
    private const val ACCELERATOR = "https://gh-proxy.com/"
    private const val SECOND = "https://gh-proxy.org/"
    private const val MOBILE_PACKAGE = "com.cattv.mobile"
    internal const val TEST_PACKAGE = "com.cattv.mobilg"
    private val testApk = Regex("""CatTV-([0-9]+(?:[.][0-9]+){2,3})-([0-9]+)-ARM64-Test[.]apk""")
    private val sha256 = Regex("[a-fA-F0-9]{64}")
    private val mobileTag = Regex("[0-9]{1,9}(?:[.][0-9]{1,9}){2,3}")
    private val releaseTag = Regex("[vV]?" + mobileTag.pattern)

    // Use a separate client with system trust and no site cookies or custom video interceptors.
    private val metadataClient by lazy {
        OkHttpClient.Builder()
            .followSslRedirects(false)
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(7, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    suspend fun checkForUpdate(context: Context, preview: Boolean = false): UpdateInfo? = withContext(Dispatchers.IO) {
        checkFeeds(context.packageName, BuildConfig.VERSION_NAME, preview, BuildConfig.VERSION_CODE, ::readMetadata)
    }

    private fun readMetadata(url: String): String {
        val api = url == RELEASE_API
        val limit = if (api) 2L * 1024 * 1024 else 64L * 1024
        val request = Request.Builder().url(url)
            .header("User-Agent", "CatTV-Android")
            .header("Accept", if (api) "application/vnd.github+json" else "*/*")
            .header("Cache-Control", "no-cache")
            .build()
        return metadataClient.newCall(request).execute().use { response ->
            check(response.code == 200) { "Update check HTTP ${response.code}" }
            val bytes = response.peekBody(limit + 1).bytes()
            check(bytes.isNotEmpty() && bytes.size <= limit) { "Invalid update response length" }
            bytes.toString(Charsets.UTF_8)
        }
    }

    // A healthy feed with no newer version is a success. Only failures advance to the next route.
    internal suspend fun checkFeeds(
        packageName: String,
        current: String,
        preview: Boolean = false,
        currentCode: Int = BuildConfig.VERSION_CODE,
        read: (String) -> String,
    ): UpdateInfo? {
        val routes = if (packageName == MOBILE_PACKAGE) {
            listOf(RELEASE_API, MANIFEST, ACCELERATOR + MANIFEST, SECOND + MANIFEST)
        } else {
            listOf(RELEASE_API)
        }
        for (url in routes) {
            currentCoroutineContext().ensureActive()
            try {
                val text = read(url)
                currentCoroutineContext().ensureActive()
                return if (url == RELEASE_API) {
                    parseReleases(text, packageName, current, preview, currentCode)
                } else {
                    parseManifest(text, current, accelerated = url != MANIFEST)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                currentCoroutineContext().ensureActive()
                if (url == routes.last()) throw failure
                AppLog.e("CatTvUpdater", failure)
            }
        }
        error("No update routes")
    }

    private fun parseReleases(text: String, packageName: String, current: String,
                              preview: Boolean, currentCode: Int): UpdateInfo? {
        val releases = org.json.JSONArray(text)
        // The separately signed test package can only be upgraded by its own numbered APK.
        if (packageName == TEST_PACKAGE) {
            var best: UpdateInfo? = null
            for (i in 0 until releases.length()) {
                val release = releases.getJSONObject(i)
                if (release.optBoolean("draft") || !preview && release.optBoolean("prerelease")) continue
                val assets = release.optJSONArray("assets") ?: continue
                for (j in 0 until assets.length()) {
                    val asset = assets.getJSONObject(j)
                    val match = testApk.matchEntire(asset.optString("name")) ?: continue
                    val version = match.groupValues[1]
                    val code = match.groupValues[2].toIntOrNull() ?: continue
                    if (code <= (best?.buildNumber ?: currentCode) || isNewerVersion(current, version)) continue
                    best = releaseInfo(release, asset, version, code) ?: continue
                }
            }
            return best
        }
        val json = selectMobileRelease(releases, preview) ?: error("No mobile release found")
        val version = json.getString("tag_name").trimStart('v', 'V')
        if (!isNewerVersion(version, current)) return null
        val assets = json.getJSONArray("assets")
        val coexist = packageName == MOBILE_PACKAGE
        for (i in 0 until assets.length()) {
            val asset = assets.getJSONObject(i)
            val name = asset.optString("name")
            if (!name.endsWith(".apk", ignoreCase = true) || testApk.matches(name)) continue
            if (name.endsWith("_coexist_arm64-v8a.apk", ignoreCase = true) != coexist) continue
            releaseInfo(json, asset, version)?.let { return it }
        }
        error("No compatible APK with SHA-256")
    }

    private fun releaseInfo(release: JSONObject, asset: JSONObject, version: String, code: Int? = null): UpdateInfo? {
        val digest = asset.optString("digest")
        if (!digest.startsWith("sha256:") || !sha256.matches(digest.substringAfter(':'))) return null
        val url = asset.optString("browser_download_url")
        val size = asset.optLong("size", 0L)
        if (!url.startsWith(RELEASES + "download/") || size !in 1..MAX_APK_BYTES ||
            url.substringAfterLast('/') != asset.optString("name") || url.any { it in "?#@" }) return null
        return UpdateInfo(version, url, digest.substringAfter(':'), size, release.optString("body"),
            release.optBoolean("prerelease"), code)
    }

    private fun parseManifest(text: String, current: String, accelerated: Boolean): UpdateInfo? {
        val json = JSONObject(text)
        val version = json.getString("version")
        check(mobileTag.matches(version) && json.getString("packageName") == MOBILE_PACKAGE)
        val url = json.getString("url")
        val hash = json.getString("sha256")
        val size = json.getLong("size")
        val prefix = RELEASES + "download/v$version/"
        val file = url.removePrefix(prefix)
        check(url.startsWith(prefix) && file.matches(Regex("[A-Za-z0-9._-]+_coexist_arm64-v8a\\.apk")) &&
            sha256.matches(hash) && size in 1..MAX_APK_BYTES) { "Invalid update manifest" }
        if (!isNewerVersion(version, current)) return null
        // Never present free-form text from a third-party relay. APK signature verification is mandatory.
        return UpdateInfo(version, url, hash, size, if (accelerated) "" else json.optString("notes"))
    }

    internal fun downloadUrls(url: String, accelerated: Boolean, secondFirst: Boolean = false): List<String> {
        require(url.startsWith(RELEASES + "download/"))
        val publicApk = url.endsWith(".apk", ignoreCase = true) && url.none { it in "?#@" }
        if (!accelerated || !publicApk) return listOf(url)
        return if (secondFirst) listOf(SECOND + url, ACCELERATOR + url, url)
            else listOf(ACCELERATOR + url, SECOND + url, url)
    }

    // The index is also the service route ID: 0 is the origin, followed by the two mirrors.
    internal fun lines(info: UpdateInfo) = (listOf(info.assetUrl) + downloadUrls(info.assetUrl, true)).distinct()

    private const val SAMPLE_SIZE = 256 * 1024

    internal fun readSample(input: java.io.InputStream, assetSize: Long) {
        val length = minOf(SAMPLE_SIZE.toLong(), assetSize).toInt()
        val buffer = ByteArray(8192)
        var read = 0
        // Reject proxy landing pages and truncated ranges as speed-test successes.
        for (byte in intArrayOf(0x50, 0x4b, 3, 4)) {
            check(input.read() == byte)
            read++
        }
        while (read < length) {
            val n = input.read(buffer, 0, minOf(buffer.size, length - read))
            check(n > 0)
            read += n
        }
    }

    internal suspend fun probe(info: UpdateInfo, line: Int): Long = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(lines(info)[line])
            .header("User-Agent", "CatTV-Android")
            .header("Range", "bytes=0-${SAMPLE_SIZE - 1}")
            .header("Accept-Encoding", "identity")
            .header("Cache-Control", "no-cache")
            .build()
        val start = System.nanoTime()
        metadataClient.newCall(request).execute().use { response ->
            check(response.code == 200 || response.code == 206)
            readSample(response.body.byteStream(), info.assetSize)
            TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start).coerceAtLeast(1)
        }
    }

    internal suspend fun <T> downloadWithFallback(url: String, accelerated: Boolean, secondFirst: Boolean = false,
        directFirst: Boolean = false, attempt: suspend (String) -> T): T {
        val routes = if (directFirst) (listOf(url) + downloadUrls(url, true)).distinct()
                     else downloadUrls(url, accelerated, secondFirst)
        for (route in routes.dropLast(1)) {
            try {
                return attempt(route)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                AppLog.e("CatTvUpdater", error)
            }
        }
        return attempt(routes.last())
    }

    internal suspend fun download(
        context: Context,
        update: UpdateInfo,
        routeIndex: Int,
        onRoute: (String) -> Unit = {},
        onProgress: (Int) -> Unit,
    ) = downloadLock.withLock {
        withContext(Dispatchers.IO) {
            val file = File(context.cacheDir, "cattv-update.apk")
            downloadWithFallback(update.assetUrl, routeIndex != 0, routeIndex == 2, directFirst = routeIndex == 0) { route ->
                withContext(Dispatchers.Main.immediate) {
                    onRoute(route)
                    onProgress(0)
                }
                val con = (URL(route).openConnection() as HttpURLConnection).apply {
                    connectTimeout = if (route == update.assetUrl) 15000 else 6000
                    readTimeout = if (route == update.assetUrl) 30000 else 10000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "CatTV-Android")
                }
                try {
                    check(con.responseCode == 200) { "下载失败，HTTP ${con.responseCode}" }
                    val length = con.contentLength
                    check(length < 0 || length.toLong() == update.assetSize) { "APK 大小异常" }
                    val sha = MessageDigest.getInstance("SHA-256")
                    var total = 0L
                    var progress = 0
                    con.inputStream.use { input ->
                        file.outputStream().use { out ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                ensureActive()
                                val n = input.read(buffer)
                                if (n < 0) break
                                total += n
                                check(total <= MAX_APK_BYTES && total <= update.assetSize) { "APK 大小异常" }
                                sha.update(buffer, 0, n)
                                out.write(buffer, 0, n)
                                val percent = (total * 100 / update.assetSize).toInt()
                                if (percent != progress) {
                                    progress = percent
                                    withContext(Dispatchers.Main.immediate) { onProgress(percent) }
                                }
                            }
                        }
                    }
                    check(total == update.assetSize) { "APK 文件下载不完整" }
                    ensureActive()
                    val actual = sha.digest().joinToString("") { "%02x".format(it) }
                    check(actual.equals(update.expectedSha256, ignoreCase = true)) { "APK 校验失败" }
                    verifyArchive(context, file, update)
                    file
                } catch (e: Exception) {
                    file.delete()
                    throw e
                } finally {
                    con.disconnect()
                }
            }
        }
    }

    internal fun installIntent(context: Context, apk: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return intent
    }

    @Suppress("DEPRECATION")
    private fun verifyArchive(context: Context, apk: File, update: UpdateInfo) {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28)
            PackageManager.GET_SIGNING_CERTIFICATES
        else PackageManager.GET_SIGNATURES
        val candidate = pm.getPackageArchiveInfo(apk.absolutePath, flags)
            ?: error("不是有效的 Android 安装包")
        check(candidate.packageName == context.packageName) { "安装包应用标识不一致" }
        check(candidate.versionName == update.versionName) { "安装包版本与更新信息不一致" }
        val installed = pm.getPackageInfo(context.packageName, flags)
        val incoming = if (Build.VERSION.SDK_INT >= 28)
            candidate.signingInfo?.apkContentsSigners
        else candidate.signatures
        val current = if (Build.VERSION.SDK_INT >= 28)
            installed.signingInfo?.apkContentsSigners
        else installed.signatures
        check(!incoming.isNullOrEmpty() && !current.isNullOrEmpty() &&
                incoming.map { it.toCharsString() }.toSet() == current.map { it.toCharsString() }.toSet()
        ) { "APK 签名与当前安装版本不一致，无法安全覆盖更新" }
        val incomingCode = if (Build.VERSION.SDK_INT >= 28) candidate.longVersionCode
                           else candidate.versionCode.toLong()
        val currentCode = if (Build.VERSION.SDK_INT >= 28) installed.longVersionCode
                          else installed.versionCode.toLong()
        update.buildNumber?.let { check(incomingCode == it.toLong()) }
        check(incomingCode > currentCode) { "安装包版本号没有提高" }
    }

    internal fun selectMobileRelease(releases: org.json.JSONArray, preview: Boolean = false): JSONObject? =
        (0 until releases.length()).map { releases.getJSONObject(it) }
            .filter { !it.optBoolean("draft") && (preview || !it.optBoolean("prerelease")) &&
                releaseTag.matches(it.optString("tag_name")) }
            .reduceOrNull { best, item ->
                if (isNewerVersion(item.optString("tag_name").trimStart('v', 'V'), best.optString("tag_name").trimStart('v', 'V'))) item else best
            }

    private fun isNewerVersion(candidate: String, current: String): Boolean {
        fun parts(v: String): List<Int> {
            val numbers = v.split('.')
            if (numbers.isEmpty() || numbers.any { it.toIntOrNull() == null }) return emptyList()
            return numbers.map { it.toInt() }
        }
        val a = parts(candidate)
        val b = parts(current)
        if (a.isEmpty() || b.isEmpty()) return false
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }
}
