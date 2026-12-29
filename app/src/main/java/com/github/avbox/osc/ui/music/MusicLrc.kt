package com.github.avbox.osc.ui.music

import android.net.Uri
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.net.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.mozilla.universalchardet.UniversalDetector
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import kotlin.math.roundToLong

data class LyricWord(val timeMs: Long, val start: Int)
data class LyricLine(val timeMs: Long, val text: String, val words: List<LyricWord> = emptyList()) {
    // Enhanced LRC timestamps precede the syllable. Never estimate timing for plain text.
    fun sungEnd(positionMs: Long): Int {
        if (words.isEmpty()) return text.length
        val next = words.firstOrNull { it.timeMs > positionMs }
        return next?.start ?: text.indexOf('\n').takeIf { it >= 0 } ?: text.length
    }
}

object MusicLrc {

    internal const val MAX_BYTES = 1024 * 1024

    private val timeTag = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")
    private val offsetTag = Regex("""(?im)^[ \t]*\[offset\s*:\s*([+-]?\d{1,9})\s*]""")
    private val wordTag = Regex("""<(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?>""")
    private val srtTime = Regex("(\\d{1,2}):(\\d{2}):(\\d{2})[,.](\\d{1,3})\\s*-->")
    private val breakTag = Regex("(?i)<br\\s*/?>")
    private val htmlTag = Regex("<[^>]{1,20}>")
    private val braceTag = Regex("\\{[^}]{0,40}\\}")
    private val assTag = Regex("\\{[^}]*\\}")
    private val assBreak = Regex("\\\\[Nn]")
    private val assDialogue = Regex("(?im)^[ \\t]*dialogue[ \\t]*:")

    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/94.0.4606.54 Safari/537.36"

    suspend fun load(source: String?): List<LyricLine> = withContext(Dispatchers.IO) {
        val path = source.orEmpty().trim().removePrefix("\uFEFF").trimStart()
        if (path.isEmpty()) emptyList() else read(path)?.let(::parse).orEmpty()
    }

    private fun isAss(raw: String): Boolean =
        raw.contains("[Script Info]", ignoreCase = true) || assDialogue.containsMatchIn(raw)

    internal fun parseBytes(bytes: ByteArray): List<LyricLine> = decode(bytes)?.let(::parse).orEmpty()

    fun parse(raw: String): List<LyricLine> {
        if (raw.length > MAX_BYTES || '\u0000' in raw) return emptyList()
        val source = raw.removePrefix("\uFEFF")
        // ASS uses \n and \N inside a single dialogue. Keep those escapes for parseAss.
        if (isAss(source)) return parseAss(source)
        val text = if ('\\' in source) source.replace("\\r\\n", "\n").replace("\\n", "\n") else source
        return if (srtTime.containsMatchIn(text)) parseSrt(text) else parseLrc(text)
    }

    private fun parseAss(raw: String): List<LyricLine> {
        val lines = ArrayList<LyricLine>()
        for (line in raw.lineSequence()) {
            val trimmed = line.trim()
            if (!trimmed.startsWith("Dialogue:", ignoreCase = true)) continue
            val fields = trimmed.substringAfter(':').split(",", limit = 10)
            if (fields.size < 10) continue
            val start = assTimeMs(fields[1]) ?: continue
            val text = fields[9]
                .replace(assTag, "")
                .replace(assBreak, "\n")
                .replace("\\h", " ")
                .trim()
            if (text.isEmpty()) continue
            lines.add(LyricLine(start, text))
        }
        lines.sortBy { it.timeMs }
        return lines
    }

    private fun assTimeMs(value: String): Long? {
        val parts = value.trim().split(':')
        if (parts.size < 3) return null
        val hour = parts[0].toIntOrNull() ?: return null
        val minute = parts[1].toLongOrNull() ?: return null
        val second = parts[2].toDoubleOrNull() ?: return null
        if (hour < 0 || minute !in 0L..59L || !second.isFinite() || second < 0 || second >= 60) return null
        return hour * 3_600_000L + minute * 60_000 + (second * 1000).roundToLong()
    }

    private fun parseLrc(raw: String): List<LyricLine> {
        // LRC offsets are global in milliseconds. A positive offset brings the cue forward.
        val offset = offsetTag.find(raw)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val cues = sortedMapOf<Long, LinkedHashSet<String>>()
        val timing = mutableMapOf<Long, List<LyricWord>>()
        val times = ArrayList<Long>()
        var remaining = MAX_BYTES.toLong()
        for (line in raw.lineSequence()) {
            times.clear()
            var start = 0
            for (tag in timeTag.findAll(line)) {
                start = tag.range.last + 1
                val minute = tag.groupValues[1].toLongOrNull() ?: continue
                val second = tag.groupValues[2].toLongOrNull() ?: continue
                if (second >= 60) continue
                val timestamp = minute * 60_000 + second * 1000 + fractionMs(tag.groupValues[3])
                times.add((timestamp - offset).coerceAtLeast(0))
            }
            if (times.isEmpty()) continue
            val words = ArrayList<LyricWord>()
            var removed = 0
            val raw = wordTag.replace(line.substring(start)) { tag ->
                val seconds = tag.groupValues[2].toInt()
                if (seconds < 60 && words.size < 513) {
                    val ms = tag.groupValues[1].toLong() * 60_000 + seconds * 1000 + fractionMs(tag.groupValues[3])
                    words.add(LyricWord((ms - offset).coerceAtLeast(0), tag.range.first - removed))
                }
                removed += tag.value.length
                ""
            }
            val text = raw.trim()
            if (text.isEmpty()) continue
            val spaces = raw.length - raw.trimStart().length
            val markers = if (words.size > 512) emptyList() else words.mapNotNull { word ->
                val index = (word.start - spaces).coerceAtLeast(0)
                if (index < text.length) word.copy(start = index) else null
            }
            val valid = markers.isNotEmpty() && markers.zipWithNext().all { (a, b) ->
                a.timeMs <= b.timeMs && a.start < b.start
            } && (markers.size > 1 || markers.first().timeMs > times.first())
            // A long line with thousands of timestamps must not expand into unbounded text.
            remaining -= times.size.toLong() * (text.length + markers.size * 8)
            if (remaining < 0) return emptyList()
            for (time in times) {
                val lines = cues.getOrPut(time) { linkedSetOf() }
                if (lines.isEmpty() && valid) {
                    timing[time] = markers.map { it.copy(timeMs = (it.timeMs + time - times.first()).coerceAtLeast(time)) }
                }
                lines.add(text)
            }
        }
        return cues.map { (time, lines) -> LyricLine(time, lines.joinToString("\n"), timing[time].orEmpty()) }
    }

    private fun parseSrt(raw: String): List<LyricLine> {
        val lines = ArrayList<LyricLine>()
        for (block in raw.split(Regex("\\r?\\n\\s*\\r?\\n"))) {
            val rows = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val timeRow = rows.indexOfFirst { srtTime.containsMatchIn(it) }
            if (timeRow < 0) continue
            val match = srtTime.find(rows[timeRow]) ?: continue
            val text = rows.drop(timeRow + 1).joinToString("\n")
                .let { breakTag.replace(it, "\n") }
                .let { htmlTag.replace(braceTag.replace(it, ""), "") }
                .trim()
            if (text.isEmpty()) continue
            val hour = match.groupValues[1].toLong()
            val minute = match.groupValues[2].toLong()
            val second = match.groupValues[3].toLong()
            val ms = match.groupValues[4].padEnd(3, '0').take(3).toLong()
            lines.add(LyricLine(hour * 3_600_000 + minute * 60_000 + second * 1000 + ms, text))
        }
        lines.sortBy { it.timeMs }
        return lines
    }

    private fun fractionMs(value: String): Long = when (value.length) {
        0 -> 0L
        1 -> value.toLongOrNull().orZero() * 100
        2 -> value.toLongOrNull().orZero() * 10
        else -> value.take(3).toLongOrNull().orZero()
    }

    private fun Long?.orZero(): Long = this ?: 0L

    private suspend fun read(source: String): String? = try {
        when {
            source.startsWith("data:") -> decodeDataUri(source)
            source.startsWith("http://") || source.startsWith("https://") -> fetch(source.substringBefore('#'))
            source.length > MAX_BYTES -> null
            timeTag.containsMatchIn(source) || srtTime.containsMatchIn(source) || isAss(source) -> source
            else -> {
                val file = File(source)
                if (file.isFile && file.length() <= MAX_BYTES) decode(file.readBytes()) else null
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (th: Throwable) {
        AppLog.i("echo-music lyric load failed: " + th.javaClass.simpleName)
        null
    }

    private fun decodeDataUri(source: String): String? {
        if (source.length > 3 * MAX_BYTES + 1024) return null
        val comma = source.indexOf(',')
        if (comma < 0) return null
        val fragment = source.indexOf('#', comma + 1)
        val meta = source.substring(5, comma).lowercase()
        val payload = source.substring(comma + 1, if (fragment < 0) source.length else fragment)
        val bytes = if (meta.contains(";base64")) {
            android.util.Base64.decode(payload, android.util.Base64.DEFAULT)
        } else {
            Uri.decode(payload).toByteArray(Charsets.UTF_8)
        }
        return decode(bytes)
    }

    private suspend fun fetch(url: String): String? {
        val raw = Http.getRaw(url) {
            headers("User-Agent", UA)
        }
        return decode(raw.body)
    }

    private fun decode(bytes: ByteArray): String? {
        if (bytes.isEmpty() || bytes.size > MAX_BYTES) return null
        fun strict(charset: Charset): String? = try {
            charset.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            null
        }
        if (bytes.size >= 3 && bytes[0] == 0xef.toByte() && bytes[1] == 0xbb.toByte() && bytes[2] == 0xbf.toByte()) {
            return strict(Charsets.UTF_8)
        }
        if (bytes.size >= 2) {
            val prefix = ((bytes[0].toInt() and 255) shl 8) or (bytes[1].toInt() and 255)
            if (prefix == 0xfeff || prefix == 0xfffe) return strict(Charsets.UTF_16)
        }
        // Even without a BOM, UTF-16 time tags have alternating NUL and ASCII bytes.
        if (bytes.size >= 8 && bytes.size % 2 == 0) {
            if ((0..6 step 2).all { bytes[it] == 0.toByte() }) return strict(Charsets.UTF_16BE)
            if ((1..7 step 2).all { bytes[it] == 0.toByte() }) return strict(Charsets.UTF_16LE)
        }
        strict(Charsets.UTF_8)?.let { return it }
        // Short GBK cues often have too few characters for statistical charset detection.
        strict(Charset.forName("GB18030"))?.let { return it }
        val detector = UniversalDetector(null)
        detector.handleData(bytes, 0, bytes.size)
        detector.dataEnd()
        val name = detector.detectedCharset
        detector.reset()
        return name?.takeIf { Charset.isSupported(it) }?.let { strict(Charset.forName(it)) }
    }
}
