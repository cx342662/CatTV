package com.github.avbox.osc.sourcedata

import org.json.JSONObject

/** Only foreground play requests may refresh an opaque episode reference. */
internal class EpisodeSelection private constructor(
    private val vodId: String,
    private val flag: String,
    private val name: String,
) {
    companion object {
        fun from(vodId: String?, flag: String?, name: String?, url: String?): EpisodeSelection? {
            if (vodId.isNullOrBlank() || flag.isNullOrBlank() || name.isNullOrBlank() ||
                url?.startsWith("xchg:") != true
            ) return null
            return EpisodeSelection(vodId, flag, name)
        }
    }

    fun refreshIfUnresolved(
        first: String?, request: String,
        current: () -> Boolean,
        detail: (String) -> String?,
        resolve: (String) -> String?,
    ): String? {
        if (first.isNullOrBlank() || !current()) return first
        val result = normalizeScriptFlags(JSONObject(first))
        if (result.optString("url").trim() != request || result.optString("parse") != "0" ||
            result.optString("jx", "0") != "0" || result.optString("playUrl").isNotBlank() ||
            result.optString("msg").isNotBlank() || result.optString("message").isNotBlank() ||
            result.optString("error") !in listOf("", "0", "false") ||
            result.optString("code", "0") !in listOf("0", "200")
        ) return first
        // Stay inside the original spider call's timeout. Never guess a new ID or change lines.
        if (!current()) return first
        val raw = detail(vodId)
        if (!current() || raw.isNullOrBlank()) return first
        val items = JSONObject(raw).optJSONArray("list") ?: return first
        if (items.length() != 1) return first
        val vod = items.optJSONObject(0) ?: return first
        if (vod.optString("vod_id") != vodId) return first
        val flags = vod.optString("vod_play_from").split("$$$")
        val lines = vod.optString("vod_play_url").split("$$$")
        if (flags.size != lines.size) return first
        val line = flags.indices.singleOrNull { flags[it].trim() == flag } ?: return first
        val episode = lines[line].splitToSequence('#').singleOrNull {
            it.substringBefore('$').trim() == name
        } ?: return first
        val updated = episode.substringAfter('$', "").trim()
        if (!updated.startsWith("xchg:") || updated == request || !current()) return first
        val retry = resolve(updated)
        return if (current() && !retry.isNullOrBlank()) retry else first
    }
}
