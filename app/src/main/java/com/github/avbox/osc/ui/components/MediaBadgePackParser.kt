package com.github.avbox.osc.ui.components

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import org.json.JSONArray

internal object MediaBadgePackParser {
    fun parse(json: String): List<MediaBadgeRule> {
        require(json.length <= 2_000_000)
        val source = json.trim().removePrefix("\uFEFF")
        val filters = if (source.startsWith("[")) JSONArray(source) else {
            val root = JSONObject(source)
            root.optJSONArray("filters") ?: root.optJSONArray("rules")
                ?: root.optJSONArray("badges") ?: root.optJSONObject("data")?.optJSONArray("filters")
                ?: throw IllegalArgumentException("Unsupported badge pack structure")
        }
        return (0 until minOf(filters.length(), 3_000)).mapNotNull { index ->
            val item = filters.optJSONObject(index) ?: return@mapNotNull null
            if (!item.optBoolean("isEnabled", true)) return@mapNotNull null
            val label = item.optString("name").ifBlank { item.optString("label") }.trim().take(40)
            val raw = item.optString("pattern").ifBlank { item.optString("regex") }
            if (label.isEmpty() || raw.length !in 1..2_000) return@mapNotNull null
            val pattern = runCatching { BadgePattern.compile(raw) }.getOrNull() ?: return@mapNotNull null
            val rawImage = item.optString("imageURL").ifBlank { item.optString("imageUrl") }
                .ifBlank { item.optString("image") }.trim()
            val image = rawImage.toHttpUrlOrNull()?.takeIf { it.isHttps }?.toString()
            MediaBadgeRule(label, pattern, image, item.optString("groupId").ifBlank { label })
        }
    }

}
