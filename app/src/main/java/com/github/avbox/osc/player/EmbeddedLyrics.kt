package com.github.avbox.osc.player

import androidx.media3.common.Metadata
import androidx.media3.extractor.metadata.id3.BinaryFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

internal object EmbeddedLyrics {
    private const val MAX_SIZE = 128 * 1024
    private val fields = setOf("LRC", "LYRIC", "LYRICS", "USLT", "UNSYNCEDLYRICS", "UNSYNCHRONIZEDLYRICS", "SYNCEDLYRICS")
    private val timestamp = Regex("""\[\d{1,3}:[0-5]?\d(?:[.:]\d{1,3})?]""")
    private val location = Regex("""^(?:[a-zA-Z][a-zA-Z\d+.-]*:\S|[.~]{0,2}[/\\])""")

    fun read(metadata: Metadata?): String? {
        if (metadata == null) return null
        var budget = MAX_SIZE * 2
        for (i in 0 until minOf(metadata.length(), 128)) {
            val raw = when (val entry = metadata[i]) {
                is VorbisComment -> if (isLyricField(entry.key)) entry.value else null
                is TextInformationFrame -> {
                    if (entry.id != "USLT" && !(entry.id == "TXXX" && isLyricField(entry.description))) continue
                    if (entry.values.size > 2048 || entry.values.sumOf { it.length.toLong() + 1 } > MAX_SIZE) continue
                    entry.values.joinToString("\n")
                }
                is BinaryFrame -> if (entry.id == "USLT" || entry.id == "ULT") decodeUslt(entry.data) else null
                else -> null
            } ?: continue
            if (raw.length > MAX_SIZE) continue
            budget -= raw.length
            if (budget < 0) break
            timedText(raw)?.let { return it }
        }
        return null
    }

    private fun isLyricField(key: String?): Boolean = !key.isNullOrBlank() && key.length <= 48 &&
        key.uppercase().replace("_", "").replace(" ", "").replace("-", "") in fields

    private fun timedText(raw: String): String? {
        val text = raw.trim().removePrefix("\uFEFF").trimStart()
        if (!text.startsWith('[') || '\u0000' in text || '\uFFFD' in text) return null
        if (text.length > MAX_SIZE / 3 && text.toByteArray().size > MAX_SIZE) return null
        for (line in text.lineSequence()) {
            val row = line.trimStart()
            if (timestamp.matchAt(row, 0) == null) continue
            val start = timestamp.findAll(row).last().range.last + 1
            val body = row.substring(start).trim()
            if (body.isNotEmpty() && !location.containsMatchIn(body)) return text
        }
        return null
    }

    // Media3 leaves MP3 USLT as a binary payload: encoding, language, terminated description, text.
    private fun decodeUslt(bytes: ByteArray): String? {
        if (bytes.size !in 6..MAX_SIZE) return null
        val encoding = bytes[0].toInt()
        val width = when (encoding) {
            0, 3 -> 1
            1, 2 -> 2
            else -> return null
        }
        val separator = (4..bytes.size - width step width).firstOrNull { index ->
            bytes[index] == 0.toByte() && (width == 1 || bytes[index + 1] == 0.toByte())
        } ?: return null
        val start = separator + width
        if (start >= bytes.size) return null
        val charset = when (encoding) {
            0 -> Charsets.ISO_8859_1
            1 -> if (bytes[4] == 0xFF.toByte() && bytes[5] == 0xFE.toByte()) Charsets.UTF_16LE else Charsets.UTF_16
            2 -> Charsets.UTF_16BE
            else -> Charsets.UTF_8
        }
        return try {
            charset.newDecoder().decode(ByteBuffer.wrap(bytes, start, bytes.size - start)).toString().trimEnd('\u0000')
        } catch (_: CharacterCodingException) {
            null
        }
    }
}
