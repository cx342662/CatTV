package com.github.avbox.osc.ui.page

import com.github.avbox.osc.runtime.node.NodeSourceRuntime
import com.github.avbox.osc.runtime.node.NodeScriptStore
import org.json.JSONObject

internal enum class SubscriptionKind(val label: String) {
    BOX("TVBox"), PY("Python"), JS("JavaScript"), CAT("猫源"), UNKNOWN("待识别")
}

// Address hints are only for grouping. A valid response is still required by both the probe and the loader.
internal fun subscriptionKindHint(url: String): SubscriptionKind =
    if (NodeScriptStore.isChecksumUrl(url)) SubscriptionKind.CAT else scriptKind(url)

private fun scriptKind(url: String): SubscriptionKind {
    val script = url.substringBefore('?').substringBefore('#').substringBefore(";md5;")
    return when {
        script.endsWith(".py", true) -> SubscriptionKind.PY
        script.endsWith(".js", true) -> SubscriptionKind.JS
        else -> SubscriptionKind.UNKNOWN
    }
}

internal fun subscriptionKind(url: String, body: String, activeApis: List<String> = emptyList()): SubscriptionKind {
    if (NodeSourceRuntime.isChecksumSource(url, body)) return SubscriptionKind.CAT
    val config = runCatching { JSONObject(body.trimStart().removePrefix("\uFEFF")) }.getOrNull()
    val sites = config?.optJSONArray("sites")
    val apis = if (activeApis.isNotEmpty()) activeApis else List(sites?.length() ?: 0) {
        sites?.optJSONObject(it)?.optString("api").orEmpty()
    }
    if (apis.any { it.startsWith("cattv-node://") }) return SubscriptionKind.CAT
    if (config?.has("urls") == true || config?.has("spider") == true || apis.size > 1) return SubscriptionKind.BOX
    val script = scriptKind(apis.singleOrNull() ?: url)
    if (script != SubscriptionKind.UNKNOWN) return script
    return if (apis.isNotEmpty() || sites != null) SubscriptionKind.BOX else SubscriptionKind.UNKNOWN
}

internal fun SubscribeSource.displayTitle(): String =
    name.trim().takeUnless { it.isBlank() || it == url.trim() || "://" in it }
        ?: url.substringBefore('?').substringBefore('#').substringAfter("://").substringBefore('/').substringAfterLast('@').ifBlank { "未命名接口" }
