package com.github.avbox.osc.ui.music

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

// Names/ids are stable across queue reordering. Playback addresses can be temporary.
internal data class LyricTrack(
    val site: String,
    val collectionId: String,
    val line: String,
    val song: String,
    val occurrence: Int = 0,
) {
    fun fileName(): String {
        val key = listOf(site, collectionId, line, song, occurrence.toString()).joinToString("") { "${it.length}:$it" }
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
        return digest.joinToString("") { "%02x".format(it) } + ".lrc"
    }
}

// An ordinary imported LRC cannot start with this private marker (NUL is invalid in LRC).
private val plainTextMarker = "\u0000CatTV:plain:1\n".toByteArray()

/** Imported files must contain timing data. Text manually entered by the user may omit it. */
internal class MusicLyricFiles(private val directory: File) {
    private fun file(track: LyricTrack) = File(directory, track.fileName())

    fun read(track: LyricTrack): List<LyricLine> {
        val path = file(track)
        if (!path.isFile || path.length() !in 1L..MusicLrc.MAX_BYTES.toLong()) return emptyList()
        val bytes = path.readBytes()
        if (bytes.size >= plainTextMarker.size && plainTextMarker.indices.all { bytes[it] == plainTextMarker[it] }) {
            return bytes.decodeToString(plainTextMarker.size).lineSequence().map { it.trim() }
                .filter { it.isNotEmpty() }.map { LyricLine(-1L, it) }.toList()
        }
        return MusicLrc.parseBytes(bytes)
    }

    fun save(track: LyricTrack, input: InputStream): Boolean {
        val bytes = input.readLimited() ?: return false
        if (MusicLrc.parseBytes(bytes).isEmpty()) return false
        return write(track, bytes)
    }

    fun saveText(track: LyricTrack, text: String): Boolean {
        if (text.length > MusicLrc.MAX_BYTES || '\u0000' in text) return false
        val cleaned = text.removePrefix("\uFEFF").trim()
        if (cleaned.isEmpty()) return false
        val bytes = cleaned.toByteArray()
        if (bytes.size > MusicLrc.MAX_BYTES) return false
        if (MusicLrc.parse(cleaned).isNotEmpty()) return write(track, bytes)
        if (bytes.size + plainTextMarker.size > MusicLrc.MAX_BYTES) return false
        return write(track, plainTextMarker + bytes)
    }

    private fun write(track: LyricTrack, bytes: ByteArray): Boolean {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException()
        val temp = File.createTempFile("new", ".tmp", directory)
        try {
            temp.writeBytes(bytes)
            Files.move(temp.toPath(), file(track).toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
        return true
    }

    fun remove(track: LyricTrack): Boolean {
        val path = file(track)
        return !path.exists() || path.delete()
    }

    private fun InputStream.readLimited(): ByteArray? {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = read(buffer)
            if (count == -1) return output.toByteArray()
            if (count <= 0 || count + output.size() > MusicLrc.MAX_BYTES) return null
            output.write(buffer, 0, count)
        }
    }
}
