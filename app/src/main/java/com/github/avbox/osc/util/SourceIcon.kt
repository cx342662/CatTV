package com.github.avbox.osc.util

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

internal object SourceIcon {
    private val keys = listOf("avatar", "icon", "logo", "pic")

    fun resolve(base: String, raw: String?): String {
        val value = raw?.trim()?.takeIf {
            it.length in 1..4096 && !it.equals("null", true) && it.none(Char::isISOControl)
        } ?: return ""
        val url = value.toHttpUrlOrNull() ?: when {
            value.startsWith("//") -> (if (base.startsWith("http://")) "http:$value" else "https:$value").toHttpUrlOrNull()
            value.startsWith("?") || value.startsWith("#") || ('/' !in value && '.' !in value) -> null
            else -> base.substringBefore(";pk;").toHttpUrlOrNull()?.resolve(value)
        }
        return url?.takeIf { it.username.isEmpty() && it.password.isEmpty() }?.toString().orEmpty()
    }

    fun first(base: String, field: (String) -> String?): String =
        keys.firstNotNullOfOrNull { resolve(base, field(it)).ifEmpty { null } }.orEmpty()

    fun of(base: String, config: JSONObject): String {
        fun icon(obj: JSONObject) = first(base) { obj.opt(it) as? String }
        icon(config).takeIf { it.isNotEmpty() }?.let { return it }
        val video = config.optJSONObject("video")
        if (video != null) icon(video).takeIf { it.isNotEmpty() }?.let { return it }
        val entries = video?.optJSONArray("sites") ?: config.optJSONArray("sites") ?: config.optJSONArray("lives")
        return if (entries?.length() == 1) entries.optJSONObject(0)?.let(::icon).orEmpty() else ""
    }

    fun cached(base: String, body: String): String {
        val json = body.trimStart().removePrefix("\uFEFF").trimStart()
        if (!json.startsWith('{')) return ""
        return runCatching { of(base, JSONObject(json)) }.getOrDefault("")
    }
}
