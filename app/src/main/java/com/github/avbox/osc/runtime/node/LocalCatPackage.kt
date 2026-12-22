package com.github.avbox.osc.runtime.node

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.CRC32
import java.util.zip.ZipException
import java.util.zip.ZipFile

internal object LocalCatPackage {
    class InvalidPackage : IOException("Invalid local Cat package")
    class InvalidChecksum : IOException("Invalid checksum file")

    private const val MAX_EXPANDED = 96L * 1024 * 1024
    private const val MAX_ENTRIES = 4096

    fun checksum(text: String): String {
        val value = text.trim().removePrefix("\uFEFF").trim()
        val hash = value.substringBefore(' ').substringBefore('\t')
        if (value.length > 1024 || '\n' in value || '\r' in value) throw InvalidChecksum()
        return NodeScriptStore.checksum(hash) ?: throw InvalidChecksum()
    }

    @Synchronized
    fun install(
        directory: File,
        input: InputStream,
        archive: Boolean,
        expected: String? = null,
        config: InputStream? = null,
        configExpected: String? = null,
    ): String {
        if (archive && config != null || config == null && configExpected != null) throw InvalidPackage()
        val local = File(directory, "local").apply { mkdirs() }
        val temp = File.createTempFile("source-", ".part", local)
        val stage = File(local, temp.name + ".dir")
        try {
            if (!stage.mkdir()) throw IOException("Could not create staging directory")
            val entry = File(stage, "index.js")
            val limit = NodeScriptStore.MAX_LOCAL_BYTES
            val archiveId = if (archive) {
                val digest = temp.outputStream().use { NodeScriptStore.copyAndDigest(input, it, limit) }
                extract(temp, stage)
                digest
            } else null
            val hash = if (archive) digest(entry) else entry.outputStream().use {
                NodeScriptStore.copyAndDigest(input, it, limit)
            }
            if (expected != null && expected != hash) throw NodeScriptStore.ChecksumMismatch()
            val id = when {
                archiveId != null -> {
                    checkSidecars(stage, "index.js", hash, "index.js.md5", "index.md5")
                    checkSidecars(stage, "index.config.js", null, "index.config.js.md5")
                    archiveId
                }
                config != null -> {
                    val configHash = File(stage, "index.config.js").outputStream().use {
                        NodeScriptStore.copyAndDigest(config, it, minOf(limit, MAX_EXPANDED - entry.length()))
                    }
                    if (configExpected != null && configExpected != configHash) throw NodeScriptStore.ChecksumMismatch()
                    NodeScriptStore.copyAndDigest("$hash:$configHash".byteInputStream(), null)
                }
                else -> hash
            }
            val url = "cattv-local://cat/$id/$hash.js.md5"
            val dest = File(local, id)
            if (dest.exists()) {
                NodeScriptStore.prepare(directory, url, hash)
            } else if (!stage.renameTo(dest)) throw IOException("Could not install local Cat package")
            return url
        } finally {
            temp.delete()
            stage.deleteRecursively()
        }
    }

    private fun digest(file: File): String =
        file.inputStream().use { NodeScriptStore.copyAndDigest(it, null, NodeScriptStore.MAX_LOCAL_BYTES) }

    private fun checkSidecars(stage: File, name: String, hash: String?, vararg names: String) {
        for (sidecarName in names) {
            val sidecar = File(stage, sidecarName)
            if (!sidecar.isFile) continue
            val script = File(stage, name)
            if (!script.isFile || sidecar.length() !in 1..1024) throw InvalidChecksum()
            if (checksum(sidecar.readText()) != (hash ?: digest(script))) throw NodeScriptStore.ChecksumMismatch()
        }
    }

    private fun openArchive(file: File): ZipFile = try {
        ZipFile(file)
    } catch (_: ZipException) {
        ZipFile(file, charset("GB18030"))
    }

    private fun extract(file: File, stage: File) {
        openArchive(file).use { zip ->
            if (zip.size() !in 1..MAX_ENTRIES) throw InvalidPackage()
            val entries = zip.entries().asSequence().filterNot { it.isDirectory }.map { item ->
                val name = item.name.replace('\\', '/').removePrefix("./")
                if (name.length > 512 || ':' in name || '\u0000' in name ||
                    name.split('/').any { it.isEmpty() || it == "." || it == ".." }) throw InvalidPackage()
                name to item
            }.toList()
            val scripts = entries.map { it.first }.filter {
                it.substringAfterLast('/') == "index.js" &&
                    it.split('/').none { segment -> segment == "node_modules" || segment == "__MACOSX" }
            }
            val depth = scripts.minOfOrNull { it.count { ch -> ch == '/' } } ?: throw InvalidPackage()
            val root = scripts.singleOrNull { it.count { ch -> ch == '/' } == depth }
                ?.removeSuffix("index.js") ?: throw InvalidPackage()
            var total = 0L
            val buffer = ByteArray(32 * 1024)
            for ((name, item) in entries) {
                if (!name.startsWith(root)) continue
                val relative = name.removePrefix(root)
                if (item.size > MAX_EXPANDED - total ||
                    (relative == "index.js" || relative == "index.config.js") && item.size > NodeScriptStore.MAX_LOCAL_BYTES) {
                    throw NodeScriptStore.SizeLimitExceeded()
                }
                val out = File(stage, relative)
                if (item.size < 0 || out.exists() ||
                    !out.canonicalFile.startsWith(stage.canonicalFile)) throw InvalidPackage()
                out.parentFile?.mkdirs()
                val crc = CRC32()
                zip.getInputStream(item).use { src ->
                    out.outputStream().use { dst ->
                        while (true) {
                            val count = src.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > MAX_EXPANDED) throw NodeScriptStore.SizeLimitExceeded()
                            crc.update(buffer, 0, count)
                            dst.write(buffer, 0, count)
                        }
                    }
                }
                if (out.length() != item.size || crc.value != item.crc) throw InvalidPackage()
            }
        }
    }
}
