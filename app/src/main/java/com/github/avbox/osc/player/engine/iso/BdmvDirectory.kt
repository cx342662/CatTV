package com.github.avbox.osc.player.engine.iso

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

internal data class DiscDocument(val uri: String, val name: String, val directory: Boolean, val length: Long)

/** The user grants a single tree. Never derive file paths from provider-specific document IDs. */
internal class BdmvDirectory(
    private val selected: String,
    private val children: (String) -> List<DiscDocument>,
    private val openMetadata: (String) -> InputStream?,
) : IsoFileSource {
    private val entries = ConcurrentHashMap<IsoEntry, DiscDocument>()
    private val listings = ConcurrentHashMap<IsoEntry, List<IsoEntry>>()
    private val root = entry(DiscDocument(selected, "", true, 0L))

    private fun entry(document: DiscDocument): IsoEntry {
        val extents = if (document.directory) emptyList() else listOf(IsoExtent(0L, document.length))
        return IsoEntry(document.name, document.directory, document.length, extents, EntryData.Extents(extents))
            .also { entries[it] = document }
    }

    override fun root() = root

    override fun list(directory: IsoEntry): List<IsoEntry> {
        listings[directory]?.let { return it }
        val parent = entries[directory] ?: return emptyList()
        val docs = children(parent.uri)
        val items = if (directory === root) {
            // Both the disc root and BDMV itself are valid selections.
            val folder = docs.firstOrNull { it.directory && it.name.equals("BDMV", true) }
            when {
                folder != null -> listOf(entry(folder))
                docs.any { it.directory && it.name.equals("STREAM", true) } -> {
                    val direct = entry(parent.copy(name = "BDMV"))
                    listings[direct] = docs.map(::entry)
                    listOf(direct)
                }
                else -> throw IsoFormatException("Missing BDMV or STREAM directory")
            }
        } else docs.map(::entry)
        return listings.putIfAbsent(directory, items) ?: items
    }

    override fun find(directory: IsoEntry, name: String) = list(directory).firstOrNull { it.name.equals(name, true) }

    override fun streamUri(entry: IsoEntry): String =
        entries[entry]?.uri ?: throw IsoFormatException("Unknown M2TS stream")

    override fun readEntry(entry: IsoEntry): ByteArray {
        if (entry.directory || entry.length > MAX_METADATA ||
            !(entry.name.endsWith(".mpls", true) || entry.name.endsWith(".clpi", true))
        ) throw IsoFormatException("Invalid BDMV metadata")
        try {
            val input = openMetadata(streamUri(entry)) ?: throw IsoFormatException("Cannot open metadata")
            return input.use {
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val read = it.read(buffer)
                    if (read <= 0) break
                    if (output.size() + read > MAX_METADATA) throw IsoFormatException("Oversized BDMV metadata")
                    output.write(buffer, 0, read)
                }
                output.toByteArray()
            }
        } catch (e: Exception) {
            throw IsoFormatException("Cannot read BDMV metadata")
        }
    }

    companion object {
        private const val MAX_METADATA = 2 * 1024 * 1024
        private const val MARKER = "?cattv_bdmv=1"

        fun isPlaybackUri(url: String): Boolean =
            url.startsWith("content://") && url.contains("/tree/") && url.endsWith(MARKER)

        fun playbackUri(tree: Uri): String = tree.buildUpon().clearQuery().fragment(null).build().toString() + MARKER

        fun fromTree(resolver: ContentResolver, url: String): BdmvDirectory {
            require(isPlaybackUri(url))
            val tree = Uri.parse(url.removeSuffix(MARKER))
            val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            return BdmvDirectory(root.toString(), { parent ->
                val id = DocumentsContract.getDocumentId(Uri.parse(parent))
                val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
                val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
                    Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE)
                val docs = ArrayList<DiscDocument>()
                resolver.query(uri, columns, null, null, null)?.use { cursor ->
                    val idIndex = cursor.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID)
                    val nameIndex = cursor.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME)
                    val mimeIndex = cursor.getColumnIndexOrThrow(Document.COLUMN_MIME_TYPE)
                    val sizeIndex = cursor.getColumnIndexOrThrow(Document.COLUMN_SIZE)
                    while (cursor.moveToNext()) {
                        val name = cursor.getString(nameIndex) ?: continue
                        val dir = cursor.getString(mimeIndex) == Document.MIME_TYPE_DIR
                        if (!dir && !name.endsWith(".m2ts", true) && !name.endsWith(".mpls", true) &&
                            !name.endsWith(".clpi", true)) continue
                        val child = DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(idIndex))
                        val size = if (cursor.isNull(sizeIndex)) 0L else cursor.getLong(sizeIndex)
                        docs.add(DiscDocument(child.toString(), name, dir, size))
                    }
                } ?: throw IsoFormatException("Cannot list disc directory")
                docs
            }, { uri -> resolver.openInputStream(Uri.parse(uri)) })
        }
    }
}
