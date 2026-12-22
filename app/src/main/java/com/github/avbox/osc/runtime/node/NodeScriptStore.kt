package com.github.avbox.osc.runtime.node

import com.github.avbox.osc.net.HttpClients
import com.github.avbox.osc.net.sourceRequest
import okhttp3.Call
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal object NodeScriptStore {
    private const val MAX_BYTES = 20L * 1024 * 1024
    const val MAX_LOCAL_BYTES = 64L * 1024 * 1024
    private val checksumPattern = Regex("[a-fA-F0-9]{32}")

    // Share connections between the small probe, subscription load and large script transfer.
    // Keep platform certificate validation for both files, including when app DNS is configured.
    private val downloads by lazy {
        val builder = OkHttpClient.Builder()
        HttpClients.defaultClient?.let {
            builder.dns(it.dns).proxySelector(it.proxySelector).proxyAuthenticator(it.proxyAuthenticator)
        }
        builder.connectTimeout(8, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS).build()
    }
    val checksums by lazy {
        downloads.newBuilder().connectTimeout(6, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS).build()
    }

    private fun address(url: String) = url.trim().substringBefore(";pk;").substringBefore('#')

    fun isChecksumUrl(url: String): Boolean = address(url).substringBefore('?').endsWith(".js.md5", true)

    fun checksum(text: String): String? =
        text.trim().removePrefix("\uFEFF").trim().takeIf(checksumPattern::matches)?.lowercase()

    private val localAddress = Regex("cattv-local://cat/([a-f0-9]{32})/([a-f0-9]{32})[.]js[.]md5")

    fun localDigest(url: String): String? = localAddress.matchEntire(url)?.groupValues?.get(2)

    fun localFile(directory: File, url: String): File? = localAddress.matchEntire(url)?.let {
        File(directory, "local/${it.groupValues[1]}/index.js")
    }

    fun isLocalEntry(directory: File, script: File): Boolean {
        val parent = script.parentFile ?: return false
        return script.name == "index.js" && parent.name.matches(checksumPattern) &&
            parent.parentFile == File(directory, "local") &&
            script.canonicalFile == File(directory.canonicalFile, "local/${parent.name}/index.js")
    }

    fun removeLocal(directory: File, url: String): Boolean {
        val entry = localFile(directory, url) ?: return false
        return runCatching {
            if (!isLocalEntry(directory, entry)) return false
            fun remove(file: File): Boolean {
                if (file.isDirectory && file.canonicalFile == file) {
                    val children = file.listFiles() ?: return false
                    if (!children.all { remove(it) }) return false
                }
                return file.delete()
            }
            remove(requireNotNull(entry.canonicalFile.parentFile))
        }.getOrDefault(false)
    }

    class ChecksumMismatch : IOException("Local Cat source checksum mismatch")

    class SizeLimitExceeded : IOException("Cat source exceeds size limit")

    private fun valid(file: File, digest: String, limit: Long = MAX_BYTES): Boolean =
        file.isFile && file.length() in 1..limit && file.inputStream().use { copyAndDigest(it, null, limit) } == digest

    internal fun scriptUrl(url: String): String {
        require(isChecksumUrl(url))
        val request = address(url)
        val path = request.substringBefore('?')
        return path.dropLast(4) + request.substring(path.length)
    }

    fun prepare(
        directory: File, url: String, digest: String, client: OkHttpClient = downloads,
        onDownload: (Call) -> Unit = {},
    ): File {
        require(isChecksumUrl(url) && checksumPattern.matches(digest))
        if (url.startsWith("cattv-local:")) {
            val file = requireNotNull(localFile(directory, url))
            if (localDigest(url) != digest || !isLocalEntry(directory, file) || !valid(file, digest, MAX_LOCAL_BYTES)) {
                throw ChecksumMismatch()
            }
            return file
        }
        val script = File(directory, "$digest.cjs")
        if (valid(script, digest)) return script

        val call = client.newCall(sourceRequest(scriptUrl(url)))
        onDownload(call)
        val temp = File.createTempFile("source-", ".tmp", directory)
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) throw IOException("Cat source HTTP ${response.code}")
                val body = response.body ?: throw IOException("Empty Cat source response")
                if (body.contentLength() > MAX_BYTES) throw IOException("Cat source response exceeds limit")
                val actual = temp.outputStream().use { copyAndDigest(body.byteStream(), it) }
                if (actual != digest) throw IOException("Cat source checksum mismatch")
            }
            if (call.isCanceled()) throw IOException("Cat source download cancelled")
            // File.renameTo cannot replace an existing target on every filesystem.
            // Only discard an invalid cache entry after its replacement has passed verification.
            if (!temp.renameTo(script) && !(script.isFile && script.delete() && temp.renameTo(script))) {
                throw IOException("Could not install Cat source")
            }
            return script
        } finally {
            temp.delete()
        }
    }

    internal fun copyAndDigest(input: InputStream, output: OutputStream?, limit: Long = MAX_BYTES): String {
        val md = MessageDigest.getInstance("MD5")
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > limit) throw SizeLimitExceeded()
            md.update(buffer, 0, read)
            output?.write(buffer, 0, read)
        }
        if (total == 0L) throw IOException("Empty Cat source response")
        return md.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
}
