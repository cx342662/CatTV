package com.undcover.freedom.pyramid

import android.content.Context
import android.net.Uri
import android.util.Base64

import androidx.media3.common.util.UriUtil

import com.chaquo.python.PyObject
import com.github.catvod.crawler.Spider
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.RegexUtils

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

import java.io.ByteArrayInputStream
import java.io.File
import java.nio.charset.Charset
import java.util.HashMap
import java.util.Objects

class PythonSpider : Spider {
    private var app: PyObject? = null
    private var pySpider: PyObject? = null
    private var loadSuccess = false
    private var cachePath = ""
    private var name = ""

    constructor() : this(PythonLoader.getInstance().getCachePath())

    constructor(cache: String) : this("", cache)

    constructor(name: String, cache: String) : super() {
        this.cachePath = cache
        this.name = name
    }

    override fun init(context: Context?) {
        requireNotNull(app).callAttr("init", pySpider)
    }

    override fun init(context: Context?, url: String?) {
        init(context, url, "")
    }

    fun init(context: Context?, url: String?, extend: String?) {
        val pyApp = requireNotNull(PythonLoader.getInstance().pyApp)
        app = pyApp
        val retValue = pyApp.callAttr("downloadPlugin", cachePath, url)
        val uri = Uri.parse(requireNotNull(url))
        var extInfo = extend
        if (extInfo == null || extInfo.length == 0) extInfo = uri.getQueryParameter("extend")
        if (null == extInfo) extInfo = ""
        val path = retValue.toString()
        val file = File(path)
        if (file.exists()) {
            val spider = pyApp.callAttr("loadFromDisk", path)
            pySpider = spider
            try {
                spider.put("siteKey", name)
            } catch (ignored: Exception) {
                AppLog.d("PyLoader", "set siteKey failed")
            }

            val poList = pyApp.callAttr("getDependence", spider).asList()
            for (po in poList) {
                val api = po.toString()
                var depUrl = PythonLoader.getInstance().getUrlByApi(api)
                if (depUrl.isEmpty()) depUrl = resolveDependenceUrl(url, api)
                if (!depUrl.isEmpty()) {
                    val tmpPath = pyApp.callAttr("downloadPlugin", cachePath, depUrl).toString()
                    if (!File(tmpPath).exists()) {
                        PyToast.showCancelableToast(api + "加载失败!")
                        return
                    } else {
                        pyApp.callAttr("registerPluginAlias", api, tmpPath)
                        PyLog.d(api + ": 加载插件依赖成功！")
                    }
                }
            }
            pyApp.callAttr("init", spider, extInfo)
            loadSuccess = true
            PyLog.d(name + ": 下載插件成功！")
        } else {
            PyToast.showCancelableToast(name + "下载插件失败")
        }
    }

    private fun resolveDependenceUrl(baseUrl: String?, api: String?): String {
        if (api == null || api.isEmpty()) return ""
        val dep = if (api.endsWith(".py")) api else api + ".py"
        return UriUtil.resolve(baseUrl, dep)
    }

    fun getName(): String {
        return if (name.isEmpty()) {
            val po = requireNotNull(app).callAttr("getName", pySpider)
            po.toString()
        } else {
            name
        }
    }

    fun isLoadSuccess(): Boolean {
        return loadSuccess && pySpider != null
    }

    fun map2json(extend: HashMap<String, String>?): JSONObject {
        val jo = JSONObject()
        try {
            if (extend != null) {
                for (key in extend.keys) {
                    jo.put(key, extend[key])
                }
            }
        } catch (e: JSONException) {
            AppLog.e("PythonSpider", e)
        }
        return jo
    }

    fun map2json(extend: Map<*, *>?): JSONObject {
        val jo = JSONObject()
        try {
            if (extend != null) {
                for (key in extend.keys) {
                    jo.put(key.toString(), extend[key])
                }
            }
        } catch (e: JSONException) {
            AppLog.e("PythonSpider", e)
        }
        return jo
    }

    fun list2json(array: List<String>?): JSONArray {
        val ja = JSONArray()
        if (array != null) {
            for (str in array) {
                ja.put(str)
            }
        }
        return ja
    }

    fun paramLog(vararg obj: Any?): String {
        val sb = StringBuilder()
        sb.append("request params:[")
        for (o in obj) {
            sb.append(o).append("-")
        }
        sb.append("]")
        return sb.toString()
    }

    override fun proxyLocal(params: Map<String, String>?): Array<Any?>? {
        val proxyResult = requireNotNull(app).callAttr("localProxy", pySpider, map2json(params).toString())
        if (proxyResult == null) return null
        val list = proxyResult.asList()
        if (list == null || list.size < 3) return null
        val base64 = list.size > 4 && list[4].toInt() == 1
        val headerAvailable = list.size > 3 && list[3] != null
        val result = arrayOfNulls<Any?>(4)
        result[0] = list[0].toInt()
        result[1] = list[1].toString()
        result[2] = getStream(list[2], base64)
        result[3] = if (headerAvailable) getHeader(list[3]) else null
        return result
    }

    private fun getHeader(headerObj: PyObject?): Map<String, String>? {
        if (headerObj == null) {
            return null
        }
        val headerMap = HashMap<String, String>()
        for (key in headerObj.asMap().keys) {
            headerMap[key.toString()] = Objects.requireNonNull(headerObj.asMap()[key]).toString()
        }
        return headerMap
    }

    private fun getStream(o: PyObject?, base64: Boolean): ByteArrayInputStream {
        if (o == null) return ByteArrayInputStream(ByteArray(0))
        val typeStr = o.type().toString()
        if (typeStr.contains("bytes")) return ByteArrayInputStream(o.toJava(ByteArray::class.java))
        var content = o.toString()
        if (base64 && content.contains("base64,")) {
            content = RegexUtils.getPattern("base64,").split(content)[1]
        }
        return ByteArrayInputStream(if (base64) decode(content) else content.toByteArray(Charset.defaultCharset()))
    }

    fun replaceLocalUrl(content: String): String {
        return content.replace("http://127.0.0.1:UndCover/proxy", PythonLoader.getInstance().localProxyUrl())
    }

    private fun invokeContent(method: String, vararg args: Any?): String {
        try {
            return requireNotNull(app).callAttr(method, pySpider, *args).toString()
        } catch (error: Exception) {
            // A Python traceback can contain the URL, headers and user queries.
            val message = "Python $method failed: " + error.javaClass.simpleName
            AppLog.e(message)
            throw IllegalStateException(message)
        }
    }

    override fun homeContent(filter: Boolean): String =
        if (pySpider == null) "{}" else invokeContent("homeContent", filter)

    override fun homeVideoContent(): String = invokeContent("homeVideoContent")

    override fun categoryContent(tid: String?, pg: String, filter: Boolean, extend: HashMap<String, String>?): String =
        invokeContent("categoryContent", tid, pg, filter, map2json(extend).toString())

    override fun detailContent(ids: List<String>?): String =
        invokeContent("detailContent", list2json(ids).toString())

    override fun searchContent(key: String?, quick: Boolean): String =
        searchContent(key, quick, "1")

    override fun searchContent(key: String?, quick: Boolean, pg: String?): String =
        invokeContent("searchContent", key, quick, pg ?: "1")

    override fun playerContent(flag: String?, id: String, vipFlags: List<String>?): String =
        replaceLocalUrl(invokeContent("playerContent", flag, id, list2json(vipFlags).toString()))

    override fun liveContent(url: String?): String = invokeContent("liveContent", url)

    override fun isVideoFormat(url: String?): Boolean {
        return false
    }

    override fun manualVideoCheck(): Boolean {
        return false
    }

    @Synchronized
    override fun destroy() {
        val spider = pySpider ?: return
        pySpider = null
        loadSuccess = false
        try {
            app?.callAttr("destroy", spider)
        } catch (ignored: Exception) {
            AppLog.e("Python spider destroy failed")
        } finally {
            app = null
            spider.close()
        }
    }

    companion object {
        @JvmStatic
        fun decode(s: String): ByteArray {
            return decode(s, Base64.DEFAULT or Base64.NO_WRAP)
        }

        @JvmStatic
        fun decode(s: String, flags: Int): ByteArray {
            return Base64.decode(s, flags)
        }
    }
}
