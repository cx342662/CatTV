package com.github.avbox.osc.player

import android.util.Base64
import com.github.avbox.osc.player.engine.SourcePolicy
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

/** Normalize only the site's lyric fields. The root url and data belong to the media itself. */
internal object PlaybackLyrics {
    private val keys = listOf(
        "lyrics", "lyric", "lrc", "lyricUrl", "lrcUrl", "lyricsUrl",
        "lyric_url", "lrc_url", "lyrics_url", "lyricURL", "lrcURL",
    )
    private val nestedKeys = keys + listOf("data", "content", "text")
    private val lrc = Regex("""\[\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?]""")
    private val tag = Regex("""\[[a-zA-Z]+:[^\r\n]*]""")
    private val srt = Regex("""\d{1,2}:\d{2}:\d{2}[.,]\d{1,3}\s*-->""")
    private val ass = Regex("""(?im)^[ \t]*Dialogue:[^\r\n]*\d:\d{2}:\d{2}[.,]\d+""")

    fun from(info: JSONObject): String? {
        keys.firstNotNullOfOrNull { pick(info.opt(it)) }?.let { return it }
        val subs = info.optJSONArray("subs") ?: return null
        for (i in 0 until subs.length()) {
            val entry = subs.optJSONObject(i) ?: continue
            if (isLyricSubtitle(entry)) pick(entry)?.let { return it }
        }
        return null
    }

    fun isLyricSubtitle(entry: JSONObject): Boolean {
        val name = entry.optString("name").lowercase()
        val format = entry.optString("format").substringBefore(';').trim().lowercase()
        val path = entry.optString("url").substringBefore('?').substringBefore('#')
        return "lyric" in name || "lrc" in name || "歌词" in name || "歌詞" in name ||
            format == "text/lrc" || format == "text/x-lrc" || format == "lrc" || path.endsWith(".lrc", true)
    }

    private fun pick(value: Any?, depth: Int = 0): String? {
        if (depth > 5) return null
        return when (value) {
            is String -> source(value)
            is JSONArray -> lines(value) ?: (0 until value.length()).firstNotNullOfOrNull {
                pick(value.opt(it), depth + 1)
            }
            is JSONObject -> {
                val url = (value.opt("url") as? String)?.let { source(it, value.optString("format")) }
                // Preserve inline content supplied alongside an ephemeral local proxy.
                if (url != null && !SourcePolicy.isLocalProxyUrl(url)) return url
                timedLine(value)?.let { return inline(it, "lrc") }
                nestedKeys.firstNotNullOfOrNull { pick(value.opt(it), depth + 1) } ?: url
            }
            else -> null
        }
    }

    // Distinguish a collection of timed lines from an ordered list of alternative tracks.
    private fun lines(values: JSONArray): String? {
        if (values.length() == 0) return null
        val rows = ArrayList<String>()
        for (i in 0 until values.length()) {
            if (values.isNull(i)) continue
            val row = when (val item = values.opt(i)) {
                is String -> {
                    val line = item.trim()
                    if (line.isEmpty() || tag.matches(line)) continue
                    line.takeIf { lrc.matchesAt(it, 0) && '\n' !in it }
                }
                is JSONObject -> timedLine(item)
                else -> null
            } ?: return null
            rows.add(row)
        }
        return if (rows.isEmpty()) null else inline(rows.joinToString("\n"), "lrc")
    }

    private fun timedLine(item: JSONObject): String? {
        val text = (item.opt("text") as? String ?: item.opt("lyric") as? String)?.trim().orEmpty()
        if (text.isEmpty()) return null
        val time = (item.opt("time") as? String)?.trim()?.removeSurrounding("[", "]")
        if (time != null && lrc.matches("[$time]")) return "[$time]$text"
        // A numeric 'time' has no reliable unit. Only convert explicitly marked milliseconds.
        val ms = item.optLong("timeMs", item.optLong("time_ms", -1L))
        if (ms !in 0L until 60_000_000L) return null
        return "[%02d:%02d.%03d]".format(java.util.Locale.ROOT, ms / 60000, ms / 1000 % 60, ms % 1000) + text
    }

    private fun source(raw: String, format: String = ""): String? {
        val value = raw.trim().removePrefix("\uFEFF").trimStart()
        if (value.isEmpty()) return null
        if (value.startsWith("data:")) {
            val comma = value.indexOf(',')
            return value.takeIf { comma >= 5 && comma + 1 < value.length && value[comma + 1] != '#' }
        }
        if (value.startsWith("http://") || value.startsWith("https://")) {
            if ('\n' in value || '\r' in value) return null
            val url = value.toHttpUrlOrNull() ?: return null
            if (url.fragment != null || '.' in url.pathSegments.last()) return value
            val extension = when (format.substringBefore(';').lowercase()) {
                "text/x-ssa", "ass", "ssa" -> "ass"
                "text/vtt", "vtt" -> "vtt"
                "text/lrc", "text/x-lrc", "lrc" -> "lrc"
                "text/srt", "application/x-subrip", "srt" -> "srt"
                else -> return value
            }
            return "$value#lyrics.$extension"
        }
        // Both consumers treat unknown schemes and plain strings as file paths. Never forward them.
        val extension = when {
            ass.containsMatchIn(value) -> "ass"
            srt.containsMatchIn(value) -> "srt"
            lrc.containsMatchIn(value) -> "lrc"
            else -> return null
        }
        return inline(value, extension)
    }

    private fun inline(text: String, extension: String): String =
        "data:text/plain;base64," + Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP) +
            "#lyrics.$extension"
}
