package com.github.avbox.osc.io

import android.content.Context
import android.net.Uri
import com.github.avbox.osc.runtime.node.LocalCatPackage
import java.io.File
import java.io.IOException

internal sealed interface LocalInput {
    data class Regular(val uri: Uri) : LocalInput
    data class ChooseJs(val uri: Uri) : LocalInput
    data class NeedScript(val digest: String) : LocalInput
    data class Ready(val name: String, val api: String) : LocalInput
    data class Error(val message: Int) : LocalInput
}

internal fun importLocalDocuments(
    context: Context,
    files: List<Uri>,
    cat: Boolean,
    expected: String? = null,
): LocalInput {
    if (files.size !in 1..4 || files.distinct().size != files.size) throw LocalCatPackage.InvalidPackage()
    val names = files.associateWith { getDisplayName(context, it) }
    val config = files.singleOrNull { names.getValue(it).equals("index.config.js", true) }
    val configMd5 = files.singleOrNull { names.getValue(it).equals("index.config.js.md5", true) }
    if (configMd5 != null && config == null) throw LocalCatPackage.InvalidPackage()
    val main = files.filter { it != config && it != configMd5 }
    val checksum = main.singleOrNull { names.getValue(it).endsWith(".md5", true) }
    if (expected != null && checksum != null) throw LocalCatPackage.InvalidChecksum()
    fun readDigest(uri: Uri): String {
        val data = readBytes(context, uri, 1024) ?: throw LocalCatPackage.InvalidChecksum()
        return LocalCatPackage.checksum(data.toString(Charsets.UTF_8))
    }
    val digest = expected ?: checksum?.let(::readDigest)
    if (checksum != null && names.size == 1) return LocalInput.NeedScript(requireNotNull(digest))
    val uri = main.singleOrNull { it != checksum } ?: throw LocalCatPackage.InvalidPackage()
    if (config != null && !names.getValue(uri).equals("index.js", true)) throw LocalCatPackage.InvalidPackage()
    val name = names.getValue(uri)
    val ext = name.substringAfterLast('.', "").lowercase()
    if (digest == null && config == null) {
        if (ext == "py") {
            val (title, api) = importPyDocument(context, uri) ?: throw IOException()
            return LocalInput.Ready(title, api)
        }
        if (!cat && ext == "js") return LocalInput.ChooseJs(uri)
        if (!cat && ext != "zip") return LocalInput.Regular(uri)
    }
    if (ext != "zip" && ext != "js") throw LocalCatPackage.InvalidPackage()
    val configDigest = configMd5?.let(::readDigest)
    fun open(document: Uri) = context.contentResolver.openInputStream(document) ?: throw IOException()
    val url = open(uri).use { input ->
        config?.let(::open).use { settings ->
            LocalCatPackage.install(File(context.filesDir, "catnode"), input, ext == "zip", digest, settings, configDigest)
        }
    }
    return LocalInput.Ready(localSourceName(name), url)
}
