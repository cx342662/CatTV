package com.github.avbox.osc.runtime.node

import android.content.Context
import android.os.Build
import android.system.Os
import android.util.Base64
import com.github.avbox.osc.BuildConfig
import com.github.avbox.osc.R
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.*
import java.security.*
import java.security.spec.X509EncodedKeySpec
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

internal object NodePackage {
    const val base = "https://github.com/cx342662/CatTV/releases/download/node-runtime/"
    private val fields = "name version nodeVersion abi minSdk minCatTV maxCatTV jni url size sha256 elfSize elfSha256 notes".split(" ")
    private val http by lazy {
        OkHttpClient.Builder().followSslRedirects(false).readTimeout(35, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.MINUTES).build()
    }

    fun root(c: Context) = File(c.noBackupFilesDir, "node-v1").apply { mkdirs() }
    fun pointer(c: Context) = File(root(c), "active.json")
    fun library(c: Context, m: JSONObject) = File(root(c), m.getString("elfSha256") + ".so")
    fun lock(c: Context) = RandomAccessFile(File(root(c), "usage.lock"), "rw")

    fun verify(c: Context, m: JSONObject, sdk: Int = Build.VERSION.SDK_INT, abis: List<String> = Build.SUPPORTED_64_BIT_ABIS.toList()) {
        val bytes = fields.joinToString("\n") { key ->
            m.getString(key).also { require('\n' !in it && '\r' !in it) }
        }.toByteArray()
        val pub = c.resources.openRawResource(R.raw.cattv_node_public).use { it.readBytes() }
        val verifier = Signature.getInstance("SHA256withRSA")
        verifier.initVerify(KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(pub)))
        verifier.update(bytes)
        require(verifier.verify(Base64.decode(m.getString("signature"), Base64.DEFAULT))) { "组件数字签名无效" }
        val version = m.getInt("version")
        require(version > 0 && m.getString("name") == "Node.js" &&
            m.getString("url") == base + "node-arm64-v$version.ctnode")
        require(m.getString("abi") == "arm64-v8a" && "arm64-v8a" in abis &&
            sdk >= m.getInt("minSdk") && m.getInt("jni") == 1 &&
            BuildConfig.VERSION_CODE in m.getInt("minCatTV")..m.getInt("maxCatTV")) { "组件与设备或当前 CatTV 版本不兼容" }
        require(m.getLong("size") in 1L..100000000L && m.getLong("elfSize") in 1L..240000000L)
        for (k in listOf("sha256", "elfSha256")) require(m.getString(k).matches(Regex("[0-9a-f]{64}")))
    }

    fun active(c: Context): JSONObject? {
        val p = pointer(c)
        if (!p.isFile) return null
        require(p.length() in 1L..8192L) { "组件描述损坏" }
        return JSONObject(p.readText()).also {
            verify(c, it)
            val lib = library(c, it)
            require(lib.isFile && lib.canonicalFile.parentFile == root(c).canonicalFile &&
                lib.canonicalFile.name == lib.name && lib.length() == it.getLong("elfSize")) { "组件不完整" }
        }
    }

    private fun transfer(input: InputStream, dest: File?, size: Long, expected: String, progress: (Int) -> Unit = {}) {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(65536)
        var total = 0L
        dest?.outputStream().use { out ->
            if (dest != null) check(dest.setReadOnly())
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                require(total <= size) { "文件超出声明大小" }
                digest.update(buf, 0, n)
                out?.write(buf, 0, n)
                progress((total * 100 / size).toInt())
            }
            require(total == size && digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == expected) { "组件校验失败，请重试" }
            out?.fd?.sync()
        }
    }

    fun checked(c: Context): File {
        val m = checkNotNull(active(c)) { "未安装 Node.js" }
        return library(c, m).also { f -> f.inputStream().use { transfer(it, null, m.getLong("elfSize"), m.getString("elfSha256")) } }
    }

    private fun readHeader(input: InputStream): JSONObject {
        val buf = ByteArrayOutputStream()
        while (buf.size() < 8192) {
            val b = input.read()
            if (b == -1 || b == 10) return JSONObject(buf.toString("UTF-8"))
            buf.write(b)
        }
        error("组件描述过长")
    }

    private fun <T> fetch(url: String, read: (InputStream) -> T): T {
        require(url.startsWith(base))
        fun open(address: String, binary: Boolean = false): okhttp3.Response {
            val request = Request.Builder().url(address).header("Cache-Control", "no-cache")
                .header("Accept", if (binary) "application/octet-stream" else "*/*").build()
            val result = http.newCall(request).execute()
            if (!result.isSuccessful || !result.request.url.isHttps) {
                result.close()
                throw java.io.IOException("下载失败 HTTP ${result.code}")
            }
            return result
        }
        val response = try { open(url) } catch (_: java.io.IOException) {
            val api = "https://api.github.com/repos/cx342662/CatTV/releases/"
            try {
                val id = open(api + "tags/node-runtime").use {
                    val assets = JSONObject(it.peekBody(524288L).string()).getJSONArray("assets")
                    (0 until assets.length()).map { i -> assets.getJSONObject(i) }
                        .firstOrNull { asset -> asset.optString("name") == url.removePrefix(base) }
                        ?.getLong("id") ?: error("官方发布中未找到对应组件")
                }
                open(api + "assets/$id", true)
            } catch (e: java.io.IOException) {
                throw java.io.IOException("GitHub 两条线路均连接失败，请切换网络或在运行组件管理中导入 .ctnode", e)
            }
        }
        return response.use { read(it.body.byteStream().buffered()) }
    }

    fun download(c: Context, updateOnly: Boolean, progress: (Int) -> Unit) {
        val m = fetch(base + "node.json") { input ->
            val json = ByteArrayOutputStream().apply {
                while (size() <= 8192) {
                    val byte = input.read()
                    if (byte < 0) break
                    write(byte)
                }
            }.toByteArray()
            require(json.size <= 8192) { "组件描述过长" }
            JSONObject(json.toString(Charsets.UTF_8))
        }
        verify(c, m)
        if (updateOnly && !needsDownload(c, m)) return
        fetch(m.getString("url")) { install(c, it, m.getString("signature"), progress) }
    }

    // Even the current version may need repair after a truncated or damaged installation.
    internal fun needsDownload(c: Context, candidate: JSONObject): Boolean {
        val current = runCatching { active(c) }.getOrNull() ?: return true
        val version = candidate.getInt("version")
        require(version >= current.getInt("version")) { "不允许安装旧版本" }
        if (version > current.getInt("version") || current.getString("signature") != candidate.getString("signature")) return true
        return runCatching { checked(c) }.isFailure
    }

    private fun mutate(c: Context, block: () -> Unit) {
        lock(c).use { file ->
            val held = try { file.channel.tryLock() } catch (_: java.nio.channels.OverlappingFileLockException) { null }
            checkNotNull(held) { "Node.js 正在运行，请重启应用并切换普通源后重试" }
            try { block() } finally { held.release() }
        }
    }

    private fun move(from: File, to: File) {
        if (Build.VERSION.SDK_INT >= 26) {
            java.nio.file.Files.move(from.toPath(), to.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        } else Os.rename(from.path, to.path)
    }

    @Synchronized
    fun install(c: Context, input: InputStream, signature: String?, progress: (Int) -> Unit) {
        check(!BuildConfig.BUNDLED_NODE)
        val m = readHeader(input)
        verify(c, m)
        if (signature != null) require(m.getString("signature") == signature)
        val dir = root(c)
        val gz = File(dir, "payload.part")
        val so = File(dir, "library.part")
        val next = File(dir, "manifest.part")
        try {
            for (part in listOf(gz, so, next)) {
                check(!part.exists() || part.delete()) { "无法清理组件临时文件" }
                check(part.createNewFile()) { "无法创建组件临时文件" }
            }
            transfer(input, gz, m.getLong("size"), m.getString("sha256"), progress)
            GZIPInputStream(gz.inputStream().buffered()).use {
                transfer(it, so, m.getLong("elfSize"), m.getString("elfSha256"))
            }
            so.inputStream().use {
                val header = ByteArray(20)
                DataInputStream(it).readFully(header)
                require(header.take(7) == listOf<Byte>(127,69,76,70,2,1,1) && header[16].toInt() == 3 && header[17].toInt() == 0 &&
                    header[18].toInt() and 255 == 183 && header[19].toInt() == 0) { "ELF 架构错误" }
            }
            val description = m.toString().toByteArray()
            require(description.size <= 8192) { "组件描述过长" }
            next.outputStream().use { it.write(description); it.fd.sync() }
            mutate(c) {
                val old = runCatching { active(c) }.getOrNull()
                require(old == null || m.getInt("version") >= old.getInt("version")) { "不允许安装旧版本" }
                val target = library(c, m)
                if (!target.exists() || runCatching { checked(c) }.getOrNull() != target) move(so, target)
                move(next, pointer(c))
                if (old != null && library(c, old) != target) library(c, old).delete()
            }
        } finally {
            gz.delete()
            so.delete()
            next.delete()
        }
    }

    @Synchronized
    fun remove(c: Context) {
        check(!BuildConfig.BUNDLED_NODE)
        mutate(c) {
            val p = pointer(c)
            val current = runCatching { active(c)?.let { library(c, it) } }.getOrNull()
            // Clean leftovers first. A failure here should leave the usable installation selected.
            root(c).listFiles()?.filter { it != current && (it.name.matches(Regex("[a-f0-9]{64}[.]so")) || it.name.endsWith(".part")) }
                ?.forEach { check(it.delete()) }
            if (current != null) check(current.delete()) { "无法卸载正在使用的组件" }
            check(!p.exists() || p.delete())
        }
    }
}
