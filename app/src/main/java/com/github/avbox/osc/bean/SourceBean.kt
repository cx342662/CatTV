package com.github.avbox.osc.bean

import java.util.ArrayList
import java.util.Collections

private const val PYTHON_PLAY_URL_TIMEOUT_SECONDS = 45
private const val PYTHON_METADATA_TIMEOUT_SECONDS = 35

class SourceBean {
    // Calculated from the original subscription, before any local display-name override.
    @Transient internal var manualOnly = false
    @Transient internal var configurationCenter = false
    // Resolved from this subscription's home categories, never persisted with the source.
    @Transient internal var resolvedMusicSite: Boolean? = null

    var key: String? = null
        get() = safeString(field)
        set(value) {
            field = safeString(value)
        }

    var name: String? = null
        get() = safeString(field)
        set(value) {
            field = safeString(value)
        }

    var api: String? = null
        get() = safeString(field)
        set(value) {
            field = safeString(value)
        }

    var type: Int = 0

    var searchable: Int = 0

    var quickSearch: Int = 0

    var changeable: Int = 1

    var filterable: Int = 0

    var playerUrl: String? = null
        get() = safeString(field)
        set(value) {
            field = safeString(value)
        }

    var ext: String? = null
        get() = safeString(field)
        set(value) {
            field = safeString(value)
        }

    var jar: String? = null
        get() = safeString(field)
        set(value) {
            field = safeString(value)
        }

    var categories: ArrayList<String>? = null

    var playerType: Int = 0

    var timeout: Int = 0

    var clickSelector: String? = null
        get() = safeString(field)
        set(value) {
            field = safeString(value)
        }

    var style: String? = null
        get() = safeString(field)
        set(value) {
            field = safeString(value)
        }

    var icon: String? = null
        get() = safeString(field)
        set(value) {
            field = safeString(value)
        }

    var hide: Int = 0

    var indexs: Int = 0

    var danmaku: Int = 1

    var header: MutableMap<String, String>? = null
        get() = field ?: Collections.emptyMap<String, String>()

    private fun safeString(value: String?): String = value ?: ""

    fun isSearchable(): Boolean = searchable != 0

    internal fun canSearchInBackground(): Boolean = !manualOnly && isSearchable()

    fun isQuickSearch(): Boolean = quickSearch != 0


    fun isChangeable(): Boolean = changeable != 0


    val isIndexSource: Boolean
        get() = indexs == 1


    fun isHidden(): Boolean = hide == 1


    fun isDanmakuEnabled(): Boolean = danmaku != 0


    fun playTimeoutSeconds(): Int = if (timeout > 0) Math.max(5, Math.min(60, timeout)) else 15

    internal fun isPythonSpider(): Boolean {
        val endpoint = api ?: return false
        return type == 3 && endpoint.contains(".py") && !endpoint.startsWith("cattv-node://") &&
            !endpoint.endsWith(".js") && !endpoint.contains(".js?")
    }

    internal fun playUrlTimeoutSeconds(): Int =
        if (timeout <= 0 && isPythonSpider()) PYTHON_PLAY_URL_TIMEOUT_SECONDS else playTimeoutSeconds()

    // Python sources can fetch several categories or lines serially in one callback.
    internal fun metadataTimeoutSeconds(): Int =
        if (timeout <= 0 && isPythonSpider()) PYTHON_METADATA_TIMEOUT_SECONDS else playTimeoutSeconds()

    internal fun detailTimeoutMillis(fallback: Boolean): Long =
        if (fallback) 6_000L else metadataTimeoutSeconds() * 1000L
}
