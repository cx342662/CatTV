package com.github.avbox.osc.net

import android.util.Base64

import com.github.avbox.osc.util.AppLog

import com.github.avbox.osc.util.parser.JsonParallel
import com.github.avbox.osc.util.parser.WebViewJs
import org.json.JSONObject

import java.io.ByteArrayInputStream
import java.nio.charset.Charset
import java.util.ArrayList
import java.util.HashMap
import java.util.LinkedHashMap
import java.util.concurrent.ConcurrentHashMap

object SuperParse {
    @JvmField
    val flagWebJx: ConcurrentHashMap<String, ArrayList<String>> = ConcurrentHashMap()
    class ParseTargets(@JvmField val jsonJx: LinkedHashMap<String, String>, @JvmField val webJx: ArrayList<String>) {
        internal val webNames = mutableMapOf<String, String>()
    }

    private fun targetNames(jx: Map<String, Map<String, String>>, flag: String): Set<String> {
        val matches = linkedSetOf<String>()
        for ((name, parser) in jx) {
            if (parser["type"] !in setOf("0", "1")) continue
            val ext = parser["ext"]?.takeIf { it.isNotBlank() } ?: continue
            val flags = runCatching { JSONObject(ext).optJSONArray("flag") }.getOrNull() ?: continue
            if ((0 until flags.length()).any { flags.optString(it) == flag }) matches += name
        }
        return matches
    }

    @JvmStatic
    fun buildTargets(jx: LinkedHashMap<String, HashMap<String, String>>, flag: String): ParseTargets =
        buildTargets(jx, flag, null)

    internal fun buildTargets(jx: LinkedHashMap<String, HashMap<String, String>>, flag: String, rejected: String?): ParseTargets {
        val eligible = targetNames(jx, flag)
        val jsonJx = linkedMapOf<String, String>()
        val webJx = arrayListOf<String>()
        val targets = ParseTargets(jsonJx, webJx)
        for ((name, bean) in jx) {
            if (eligible.isNotEmpty() && name !in eligible) continue
            val endpoint = bean["url"]?.takeIf { it.isNotBlank() } ?: continue
            when (bean["type"]) {
                "1" -> jsonJx[name] = mixUrl(endpoint, bean["ext"].orEmpty())
                "0" -> if (endpoint !in targets.webNames) {
                    targets.webNames[endpoint] = name
                    webJx.add(endpoint)
                }
            }
        }
        if (rejected != null && jsonJx.size + webJx.size > 1) {
            jsonJx.remove(rejected)
            webJx.removeAll { targets.webNames[it] == rejected }
            targets.webNames.values.remove(rejected)
        }
        return targets
    }

    @JvmStatic
    fun parse(jx: LinkedHashMap<String, HashMap<String, String>>, flag: String, url: String): JSONObject {
        return parse(jx, flag, url, buildTargets(jx, flag))
    }

    @JvmStatic
    fun parse(jx: LinkedHashMap<String, HashMap<String, String>>, flag: String, url: String, targets: ParseTargets): JSONObject {
        try {
            if (!targets.webJx.isEmpty()) {
                flagWebJx[flag] = targets.webJx
                val webResult = JSONObject()
                webResult.put("url", "proxy://go=SuperParse&flag=" + flag + "&url=" + Base64.encodeToString(url.toByteArray(Charset.defaultCharset()), Base64.DEFAULT or Base64.URL_SAFE or Base64.NO_WRAP))
                webResult.put("parse", 1)
                webResult.put("ua", WebViewJs.UaWinChrome)
                return webResult
            }
        } catch (e: Exception) {
            AppLog.i("SuperParse: ${e.javaClass.simpleName}")
        }
        return JSONObject()
    }

    @JvmStatic
    fun doJsonJx(json_jxs: LinkedHashMap<String, String>, url: String): JSONObject {
        AppLog.i("JSON candidates=${json_jxs.size}")
        return JsonParallel.parse(json_jxs, url)
    }

    @JvmStatic
    fun stopJsonJx() {
        JsonParallel.cancelTasks()
    }

    private fun mixUrl(url: String, ext: String): String {
        if (ext.trim { it <= ' ' }.length > 0) {
            val idx = url.indexOf("?")
            if (idx > 0) {
                return url.substring(0, idx + 1) + "cat_ext=" + Base64.encodeToString(ext.toByteArray(Charset.defaultCharset()), Base64.DEFAULT or Base64.URL_SAFE or Base64.NO_WRAP) + "&" + url.substring(idx + 1)
            }
        }
        return url
    }

    @JvmStatic
    fun loadHtml(flag: String?, url: String?): Array<Any?>? {
        try {
            val decodedUrl = String(Base64.decode(url, Base64.DEFAULT or Base64.URL_SAFE or Base64.NO_WRAP), Charsets.UTF_8)
            val urls = flagWebJx[flag.orEmpty()].orEmpty().map { it + decodedUrl }
            val candidates = org.json.JSONArray(urls).toString().replace("<", "\\u003c")
            val html = """
                <!doctype html><html><head><meta charset="utf-8"></head><body><script>
                const candidates = $candidates;
                let index = 0;
                function next() {
                  if (index >= candidates.length) return;
                  const frame = document.createElement("iframe");
                  frame.setAttribute("sandbox","allow-scripts allow-same-origin allow-forms");
                  frame.src = candidates[index++];
                  document.body.appendChild(frame);
                  setTimeout(function() {
                    if (index < candidates.length) { frame.remove(); next(); }
                  }, 4500);
                }
                next();
                setTimeout(next, 650);
                </script></body></html>
            """.trimIndent()
            val result = arrayOfNulls<Any>(3)
            result[0] = 200
            result[1] = "text/html; charset=\"UTF-8\""
            val baos = ByteArrayInputStream(html.toString().toByteArray(Charsets.UTF_8))
            result[2] = baos
            return result
        } catch (th: Throwable) {
            AppLog.e("SuperParse", th)
        }
        return null
    }
}
