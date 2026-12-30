package com.github.avbox.osc.util.parser

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal object MediaCandidate {
    private val media = setOf("m3u8", "mp4", "flv", "mkv", "mpd", "ts", "webm", "m4v", "mov")
    private val assets = setOf("htm", "html", "css", "js", "mjs", "map", "woff", "woff2", "ttf",
        "jpg", "jpeg", "png", "webp", "svg", "ico", "gif", "avif", "xml", "vtt", "srt", "ass")
    private val noise = setOf("analytics", "beacon", "collect", "ads", "preroll", "tracking")
    fun acceptable(url: String): Boolean {
        val target = url.toHttpUrlOrNull() ?: return false
        return target.pathSegments.last().substringAfterLast('.', "").lowercase() !in assets &&
            target.pathSegments.none { it.lowercase() in noise }
    }
    fun known(url: String): Boolean =
        url.substringBefore('?').substringBefore('#').substringAfterLast('.', "").lowercase() in media

    fun isPlaylistType(type: String?): Boolean = when (type?.substringBefore(';')?.trim()?.lowercase()) {
        "application/vnd.apple.mpegurl", "application/x-mpegurl", "audio/mpegurl", "audio/x-mpegurl", "application/dash+xml" -> true
        else -> false
    }

    fun indicatesMedia(headers: Map<String, String>): Boolean = headers.any { (name, value) ->
        when {
            name.equals("Sec-Fetch-Dest", true) -> value.equals("video", true) || value.equals("audio", true)
            name.equals("Accept", true) -> value.substringBefore(',').substringBefore(';').trim().lowercase().let {
                it.startsWith("video/") || isPlaylistType(it)
            }
            else -> false
        }
    }

    fun evidence(status: Int, type: String?, prefix: ByteArray): Boolean? {
        if (status !in 200..299 || status == 204) return false
        val mime = type.orEmpty().substringBefore(';').lowercase().trim()
        val text = prefix.take(256).toByteArray().toString(Charsets.UTF_8).trimStart('\uFEFF', ' ', '\r', '\n', '\t')
        if (text.startsWith("<html", true) || text.startsWith("<!doctype html", true) ||
            mime.startsWith("image/") || mime.startsWith("font/") || mime.endsWith("javascript")) return false
        if (text.startsWith("#EXTM3U") || text.startsWith("FLV") || text.contains("<MPD") ||
            (prefix.size >= 8 && text.drop(4).startsWith("ftyp")) ||
            prefix.take(4) == listOf<Byte>(0x1a, 0x45, -0x21, -0x5d) ||
            (prefix.size > 188 && prefix[0] == 0x47.toByte() && prefix[188] == 0x47.toByte())) return true
        if (mime == "text/html" || mime == "application/json") return false
        if (mime.startsWith("video/") || "mpegurl" in mime || mime == "application/dash+xml") return true
        return null
    }
}
