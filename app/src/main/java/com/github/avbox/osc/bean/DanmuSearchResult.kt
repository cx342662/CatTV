package com.github.avbox.osc.bean

class DanmuSearchResult(name: String?, url: String?, isBuiltIn: Boolean) {
    internal var seriesName: String? = null
    internal var localQuery: String? = null
    private val rawName: String? = name
    private val rawUrl: String? = url
    private val builtIn: Boolean = isBuiltIn

    val name: String
        get() = if (rawName.isNullOrEmpty()) url else rawName

    val url: String
        get() = rawUrl ?: ""

    val isBuiltIn: Boolean
        get() = builtIn
}
