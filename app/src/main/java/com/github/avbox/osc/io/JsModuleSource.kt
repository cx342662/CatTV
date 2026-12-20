package com.github.avbox.osc.io

import okhttp3.Call
import java.io.IOException
import java.util.concurrent.TimeUnit

internal object JsModuleSource {
    private const val LIMIT = 8L * 1024 * 1024

    // Keep TVBox's built-in modules, but do not replace bobcat.js or ?script=cat.js.
    fun resolve(name: String): String {
        val file = name.substringBefore('?').substringBefore('#').substringAfterLast('/')
        return when (file) {
            "gbk.js", "模板.js", "cat.js" -> file // i18n: keep(R4:bundled JS module)
            else -> name
        }
    }

    fun usable(text: String?): Boolean {
        if (text == null) return false
        val first = text.indexOfFirst { !it.isWhitespace() && it != '\uFEFF' }
        if (first < 0) return false
        val start = text.substring(first, minOf(text.length, first + 32))
        return !start.startsWith("<") && !start.startsWith("404") &&
            !start.startsWith("not found", ignoreCase = true) && !start.startsWith("{\"code\":404")
    }

    fun fetch(call: Call, save: (String) -> Unit): String {
        call.timeout().timeout(20, TimeUnit.SECONDS)
        return call.execute().use { response ->
            if (response.code != 200) throw IOException("Module HTTP ${response.code}")
            val body = response.body
            if (body.contentLength() > LIMIT || body.source().request(LIMIT + 1)) {
                throw IOException("Module too large")
            }
            val text = body.string().removePrefix("\uFEFF")
            if (!usable(text)) throw IOException("Invalid module response")
            if (!response.cacheControl.noStore && !response.cacheControl.noCache) save(text)
            text
        }
    }
}
