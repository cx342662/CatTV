package com.github.avbox.osc.sourcedata

import com.github.avbox.osc.bean.SourceSubtitle
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import org.jsoup.Jsoup
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal object SubtitleArchive {
    private val click = Regex("""(?i)onthefly\s*\(\s*['"]?(\d+)['"]?\s*,\s*['"]?(\d+)['"]?\s*,\s*(['"])(.*?)\3""")
    private val extensions = setOf("srt", "ass", "stl", "ttml")
    private fun supported(name: String) = name.substringAfterLast('.', "").lowercase() in extensions
    private fun decode(name: String) = runCatching {
        java.net.URLDecoder.decode(name.replace("+", "%2B"), "UTF-8")
    }.getOrDefault(name)

    fun parse(html: String, base: String, unzip: (String) -> List<SourceSubtitle>): List<SourceSubtitle> {
        val doc = Jsoup.parse(html, base)
        val files = linkedMapOf<String, SourceSubtitle>()
        var archive: String? = null
        for (node in doc.select("[onclick], #detail-filelist a[href], a#btn_download, .download a[href]")) {
            val match = click.find(node.attr("onclick"))
            val url = if (match != null) {
                val (id, index, _, path) = match.destructured
                val file = decode(path)
                if (!supported(file)) continue
                "https://secure.assrt.net/download/$id/-/$index/".toHttpUrlOrNull()?.newBuilder()?.addPathSegment(file)?.build()
            } else node.absUrl("href").toHttpUrlOrNull()
            if (url == null || !url.isHttps || !(url.host == "assrt.net" || url.host.endsWith(".assrt.net"))) continue
            val name = url.pathSegments.last()
            if (supported(name)) {
                files[url.toString()] = SourceSubtitle().apply {
                    this.name = node.selectFirst("#filelist-name, .filelist-name")?.text()?.ifBlank { name } ?: name
                    this.url = url.toString()
                }
            } else if (name.endsWith(".zip", true) || node.id() == "btn_download") archive = url.toString()
        }
        return files.values.toList().ifEmpty { archive?.let(unzip).orEmpty() }
    }

    private fun copyLimited(input: InputStream, target: File, limit: Long): Long {
        var count = 0L
        val buffer = ByteArray(8192)
        target.outputStream().use { out ->
            while (true) {
                val size = input.read(buffer)
                if (size < 0) break
                count += size
                require(count <= limit)
                out.write(buffer, 0, size)
            }
        }
        return count
    }

    fun extract(input: InputStream, cache: File): List<SourceSubtitle> {
        val dir = File(cache, "online-subs").apply { mkdirs() }
        dir.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - 86400000L }?.forEach { it.delete() }
        val tmp = File.createTempFile("sub", ".zip", dir)
        val created = mutableListOf<File>()
        try {
            copyLimited(input, tmp, 16L * 1024 * 1024)
            val zip = try { ZipFile(tmp) } catch (_: java.util.zip.ZipException) { ZipFile(tmp, charset("GB18030")) }
            return zip.use {
                require(zip.size() <= 1024)
                var remaining = 32L * 1024 * 1024
                zip.entries().asSequence().mapNotNull { entry ->
                    val title = entry.name.replace('\\', '/').substringAfterLast('/')
                    if (entry.isDirectory || title.startsWith(".") || !supported(title) || entry.size !in 1..minOf(remaining, 4194304L)) return@mapNotNull null
                    val file = File.createTempFile("track", "." + title.substringAfterLast('.').lowercase(), dir)
                    created.add(file)
                    remaining -= zip.getInputStream(entry).use { stream -> copyLimited(stream, file, entry.size) }
                    SourceSubtitle().apply { name = title; url = file.absolutePath }
                }.toList()
            }
        } catch (e: Exception) {
            created.forEach { it.delete() }
            throw e
        } finally { tmp.delete() }
    }
}
