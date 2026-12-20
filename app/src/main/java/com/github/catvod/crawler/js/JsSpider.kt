package com.github.catvod.crawler.js

import android.content.Context
import android.text.TextUtils
import android.util.Base64

import com.github.catvod.crawler.Spider
import com.github.avbox.osc.io.FileUtils
import com.github.avbox.osc.io.JsModuleSource
import com.github.avbox.osc.net.ProxyHeaderPolicy
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.MD5
import com.github.avbox.osc.util.RegexUtils

import com.whl.quickjs.wrapper.ContextSetter
import com.whl.quickjs.wrapper.Function
import com.whl.quickjs.wrapper.JSArray
import com.whl.quickjs.wrapper.JSCallFunction
import com.whl.quickjs.wrapper.JSMethod
import com.whl.quickjs.wrapper.JSObject
import com.whl.quickjs.wrapper.JSUtils
import com.whl.quickjs.wrapper.ModuleLoader
import com.whl.quickjs.wrapper.QuickJSContext
import com.whl.quickjs.wrapper.UriUtil

import org.json.JSONException
import org.json.JSONObject

import java.io.ByteArrayInputStream
import java.lang.reflect.Method
import java.nio.charset.Charset
import java.util.HashMap
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

class JsSpider : Spider {

    private val executor: ExecutorService
    private val dex: Class<*>?
    private var ctx: QuickJSContext? = null
    private var jsObject: JSObject? = null
    @Volatile private var global: Global? = null
    private val key: String
    private val api: String
    private var cat: Boolean = false
    private var emptyModuleBytecode: ByteArray? = null
    private val destroyed = AtomicBoolean(false)

    @Throws(Exception::class)
    constructor(key: String, api: String, cls: Class<*>?) {
        this.key = "J" + MD5.encode(key)
        this.executor = Executors.newSingleThreadExecutor()
        this.api = api
        this.dex = cls
        try {
            initializeJS()
        } catch (th: Throwable) {
            // QuickJS contexts must always be released on their owning thread.
            destroy()
            throw th
        }
    }

    override fun cancelByTag() {
        global?.cancelPending()
        Connect.cancelByTag(global?.getHttpTag() ?: "js_okhttp_tag")
    }

    private fun createObject(): JSObject {
        return requireNotNull(ctx) { "js context not ready" }.createNewJSObject()
    }

    private fun createArray(): JSArray {
        return requireNotNull(ctx) { "js context not ready" }.createNewJSArray()
    }

    private fun set(obj: JSObject, name: String, value: Any?) {
        requireNotNull(ctx) { "js context not ready" }.setProperty(obj, name, value)
    }

    private fun get(obj: JSObject, name: String): Any? {
        return requireNotNull(ctx) { "js context not ready" }.getProperty(obj, name)
    }

    private fun bind(target: JSObject, receiver: Any) {
        for (method in receiver.javaClass.methods) {
            if (method.isAnnotationPresent(ContextSetter::class.java)) {
                try {
                    method.invoke(receiver, ctx)
                } catch (ignored: Throwable) {
                    AppLog.d("JsSpider", "context setter invoke failed")
                }
            }
        }
        for (method in receiver.javaClass.methods) {
            if (!isQuickJsMethod(method)) continue
            val name = methodName(method)
            set(target, name, object : JSCallFunction {
                override fun call(vararg args: Any?): Any? {
                    try {
                        return method.invoke(receiver, *com.github.avbox.osc.util.JsBridgeArguments.adapt(args, method.parameterTypes))
                    } catch (error: Throwable) {
                        AppLog.e("JS host function failed: " + name, error)
                        return null
                    }
                }
            })
        }
    }

    private fun isQuickJsMethod(method: Method): Boolean {
        return method.isAnnotationPresent(Function::class.java) || method.isAnnotationPresent(JSMethod::class.java)
    }

    private fun methodName(method: Method): String {
        val function = method.getAnnotation(Function::class.java)
        if (function != null && !TextUtils.isEmpty(function.name)) return function.name
        return method.name
    }

    private fun submit(runnable: Runnable) {
        if (!destroyed.get()) executor.submit(runnable)
    }

    private fun <T> submit(callable: Callable<T>): Future<T> {
        return executor.submit(callable)
    }

    private fun <T> submitAndWait(task: Callable<T>): T? {
        val pending = executor.submit(task)
        try {
            return pending.get(CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            pending.cancel(true)
            Thread.currentThread().interrupt()
            throw e
        } catch (e: TimeoutException) {
            pending.cancel(true)
            cancelByTag()
            AppLog.e("QuickJS argument conversion timed out")
            throw e
        } catch (e: Exception) {
            AppLog.e("QuickJS argument conversion failed: " + e.javaClass.simpleName)
            return null
        }
    }

    private fun call(func: String, vararg args: Any?): Any? =
        callConverted(func, { value -> if (value is JSObject) value.stringify() else value }, *args)

    private fun cfg(ext: String?): JSObject {
        val cfg = createObject()
        set(cfg, "stype", 3)
        set(cfg, "skey", if (TextUtils.isEmpty(siteKey)) key else siteKey)
        if (Json.invalid(ext)) set(cfg, "ext", ext)
        else set(cfg, "ext", requireNotNull(ctx) { "js context not ready" }.parse(ext) as JSObject)
        return cfg
    }

    override fun init(context: Context?, extend: String?) {
        try {
            global?.setSiteKey(siteKey)
            if (cat) call("init", submitAndWait(Callable { cfg(extend) }))
            else call("init", if (Json.valid(extend)) com.github.avbox.osc.util.JsInitArguments.parse(
                executor, requireNotNull(ctx) { "js context not ready" }, extend, CALL_TIMEOUT_MS,
            ) else extend)
        } catch (e: Exception) {
            throw IllegalStateException("QuickJS initialization failed: " + e.javaClass.simpleName)
        }
    }

    override fun homeContent(filter: Boolean): String? {
        try {
            return call("home", filter) as String?
        } catch (e: Exception) {
            return null
        }
    }

    override fun homeVideoContent(): String? {
        try {
            return call("homeVod") as String?
        } catch (e: Exception) {
            return null
        }
    }

    override fun categoryContent(tid: String?, pg: String, filter: Boolean, extend: HashMap<String, String>?): String? {
        try {
            val obj = submitAndWait(Callable { JSUtils<String>().toObj(requireNotNull(ctx) { "js context not ready" }, extend) })
            return call("category", tid, pg, filter, obj) as String?
        } catch (e: Exception) {
            return null
        }
    }

    override fun detailContent(ids: List<String>?): String? {
        try {
            val id = ids?.firstOrNull() ?: return null
            return call("detail", id) as String?
        } catch (e: Exception) {
            return null
        }
    }

    override fun searchContent(key: String?, quick: Boolean): String? {
        try {
            return call("search", key, quick) as String?
        } catch (e: Exception) {
            return null
        }
    }

    override fun searchContent(key: String?, quick: Boolean, pg: String?): String? =
        if (pg.isNullOrEmpty() || pg == "1") searchContent(key, quick)
        else call("search", key, quick, pg) as? String

    override fun playerContent(flag: String?, id: String, vipFlags: List<String>?): String? {
        try {
            val array = submitAndWait(Callable { JSUtils<String>().toArray(requireNotNull(ctx) { "js context not ready" }, vipFlags) })
            return call("play", flag, id, array) as String?
        } catch (e: Exception) {
            return null
        }
    }

    override fun liveContent(url: String?): String? {
        try {
            return call("live", url) as String?
        } catch (e: Exception) {
            return null
        }
    }

    override fun manualVideoCheck(): Boolean {
        try {
            return call("sniffer") as Boolean
        } catch (e: Exception) {
            return false
        }
    }

    override fun isVideoFormat(url: String?): Boolean {
        try {
            return call("isVideo", url) as Boolean
        } catch (e: Exception) {
            return false
        }
    }

    override fun proxyLocal(params: Map<String, String>?): Array<Any?>? {
        try {
            val p = params ?: return arrayOfNulls(0)
            if ("catvod" == p.get("from")) return proxy2(p)
            return proxy1(p) ?: arrayOfNulls(0)
        } catch (e: Exception) {
            AppLog.e("JsSpider", e)
            return arrayOfNulls(0)
        }
    }

    override fun action(action: String): String? {
        try {
            return call("action", action) as String?
        } catch (e: Exception) {
            return null
        }
    }

    override fun destroy() {
        if (!destroyed.compareAndSet(false, true)) return
        runCatching { cancelByTag() }
        try {
            executor.submit(Runnable {
                try {
                    runCatching { global?.destroy() }
                    ctx?.destroy()
                } catch (th: Throwable) {
                    AppLog.e("QuickJS context release failed: " + th.javaClass.simpleName)
                } finally {
                    jsObject = null
                    ctx = null
                    global = null
                    emptyModuleBytecode = null
                }
            })
        } finally {
            executor.shutdown()
        }
    }

    @Throws(Exception::class)
    private fun initializeJS() {
        val init = submit(Callable<Any?> {
            if (ctx == null) createCtx()
            if (dex != null) createDex()

            val loaded = FileUtils.loadModule(api)
            if (isInvalidModuleContent(loaded)) {
                return@Callable null
            }
            var content: String = loaded ?: return@Callable null

            if (content.startsWith("//bb")) {
                cat = true
                val b = Base64.decode(content.replace("//bb", ""), 0)
                try {
                    requireNotNull(ctx) { "js context not ready" }.execute(byteFF(b))
                    requireNotNull(ctx) { "js context not ready" }.evaluateModule(String.format(SPIDER_STRING_CODE, JSONObject.quote(key + ".js")) + "globalThis." + key + " = globalThis.__JS_SPIDER__;", "tv_box_root.js")
                } catch (th: Throwable) {
                    AppLog.e("QuickJS bytecode execution failed: " + th.javaClass.simpleName)
                    return@Callable null
                }
            } else {
                if (content.contains("__JS_SPIDER__")) {
                    content = content.replace(Regex("__JS_SPIDER__\\s*="), "export default ")
                }
                if (content.contains("__jsEvalReturn") && !content.contains("export default")) {
                    cat = true
                }
                try {
                    requireNotNull(ctx) { "js context not ready" }.evaluateModule(content, api)
                    requireNotNull(ctx) { "js context not ready" }.evaluateModule(String.format(SPIDER_STRING_CODE, JSONObject.quote(api)) + "globalThis." + key + " = globalThis.__JS_SPIDER__;", "tv_box_root.js")
                } catch (th: Throwable) {
                    AppLog.e("QuickJS entry evaluation failed: " + th.javaClass.simpleName)
                    return@Callable null
                }
            }
            jsObject = get(requireNotNull(ctx) { "js context not ready" }.globalObject, key) as JSObject?
            jsObject?.hold()
            return@Callable null
        })
        try {
            init.get(INIT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            check(jsObject != null) { "QuickJS module has no spider export" }
        } catch (e: ExecutionException) {
            val cause = e.cause
            if (cause is Exception) throw cause
            throw Exception(cause)
        } catch (e: TimeoutException) {
            AppLog.e("QuickJS module initialization timed out")
            init.cancel(true)
            throw e
        } catch (e: InterruptedException) {
            init.cancel(true)
            Thread.currentThread().interrupt()
            throw e
        }
    }

    private fun createCtx() {
        ctx = QuickJSContext.create().apply { setMemoryLimit(128 * 1024 * 1024) }
        set(requireNotNull(ctx) { "js context not ready" }.globalObject, "__jsSiteKey", key)
        emptyModuleBytecode = requireNotNull(ctx) { "js context not ready" }.compileModule(EMPTY_MODULE_CODE, "empty.js")
        requireNotNull(ctx) { "js context not ready" }.setModuleLoader(object : ModuleLoader() {
            override fun isBytecodeMode(): Boolean {
                return true
            }

            override fun getModuleBytecode(moduleName: String): ByteArray? {
                val ss = FileUtils.loadModule(moduleName)
                if (isInvalidModuleContent(ss)) {
                    return compileEmptyModule(moduleName)
                }
                val text = ss ?: return compileEmptyModule(moduleName)
                if (text.startsWith("//DRPY")) {
                    try {
                        val bytes = bytecode(Base64.decode(text.replace("//DRPY", ""), Base64.URL_SAFE))
                        return bytes ?: compileEmptyModule(moduleName)
                    } catch (th: Throwable) {
                        AppLog.e("QuickJS bytecode module failed: " + th.javaClass.simpleName)
                        return compileEmptyModule(moduleName)
                    }
                } else if (text.startsWith("//bb")) {
                    try {
                        val b = Base64.decode(text.replace("//bb", ""), 0)
                        return byteFF(b)
                    } catch (th: Throwable) {
                        AppLog.e("QuickJS bytecode module failed: " + th.javaClass.simpleName)
                        return compileEmptyModule(moduleName)
                    }
                } else {
                    return compileModule(moduleName, text)
                }
            }

            override fun getModuleStringCode(moduleName: String): String? {
                return null
            }

            override fun moduleNormalizeName(moduleBaseName: String?, moduleName: String?): String {
                return UriUtil.resolve(moduleBaseName, moduleName)
            }
        })
        requireNotNull(ctx) { "js context not ready" }.setConsole(object : QuickJSContext.Console {
            override fun log(s: String?) {
                AppLog.i("echo-QuJs " + s)
            }

            override fun info(s: String?) {
                AppLog.i("echo-QuJs " + s)
            }

            override fun warn(s: String?) {
                AppLog.i("echo-QuJs " + s)
            }

            override fun error(s: String?) {
                AppLog.i("echo-QuJs " + s)
            }
        })

        global = Global(executor, key)
        bind(requireNotNull(ctx) { "js context not ready" }.globalObject, requireNotNull(global) { "global not ready" })

        val localObj = createObject()
        set(requireNotNull(ctx) { "js context not ready" }.globalObject, "local", localObj)
        bind(localObj, local())

        val net = FileUtils.loadModule("net.js")
        if (!isInvalidModuleContent(net)) {
            try {
                requireNotNull(ctx) { "js context not ready" }.globalObject.context.evaluate(net)
            } catch (th: Throwable) {
                AppLog.e("JsSpider", th)
            }
        }
        preloadTemplate()
    }

    private fun compileEmptyModule(moduleName: String?): ByteArray? {
        AppLog.i("QuickJS module unavailable, using empty export")
        return emptyModuleBytecode
    }

    private fun compileModule(moduleName: String?, content: String): ByteArray? {
        try {
            return requireNotNull(ctx) { "js context not ready" }.compileModule(content, moduleName)
        } catch (th: Throwable) {
            AppLog.e("QuickJS module compilation failed: " + th.javaClass.simpleName)
            return compileEmptyModule(moduleName)
        }
    }

    private fun isInvalidModuleContent(content: String?): Boolean {
        return !JsModuleSource.usable(content)
    }

    private fun preloadTemplate() {
        try {
            // i18n: keep(R4:模板.js import 语句)
            val template = "import tpl from '模板.js';\n" +
                    "globalThis.muban = tpl.muban;\n" +
                    "globalThis.getMubans = tpl.getMubans;"
            requireNotNull(ctx) { "js context not ready" }.evaluateModule(template, "tv_box_template.js")
        } catch (th: Throwable) {
            AppLog.i("echo-preloadTemplate-error " + th.message)
        }
    }

    private fun createDex() {
        try {
            val obj = createObject()
            val clz = requireNotNull(dex) { "dex is null" }
            val classes = clz.declaredClasses
            set(requireNotNull(ctx) { "js context not ready" }.globalObject, "jsapi", obj)
            if (classes.isEmpty()) invokeSingle(clz, obj)
            if (classes.size >= 1) invokeMultiple(clz, obj)
        } catch (e: Throwable) {
            AppLog.e("JsSpider", e)
        }
    }

    @Throws(Throwable::class)
    private fun invokeSingle(clz: Class<*>, jsObj: JSObject) {
        invoke(clz, jsObj, clz.getDeclaredConstructor(QuickJSContext::class.java).newInstance(ctx))
    }

    @Throws(Throwable::class)
    private fun invokeMultiple(clz: Class<*>, jsObj: JSObject) {
        for (subClz in clz.declaredClasses) {
            val javaObj = subClz.getDeclaredConstructor(clz).newInstance(clz.getDeclaredConstructor(QuickJSContext::class.java).newInstance(ctx))
            val subObj = createObject()
            invoke(subClz, subObj, javaObj)
            set(jsObj, subClz.simpleName, subObj)
        }
    }

    private fun invoke(clz: Class<*>, jsObj: JSObject, javaObj: Any) {
        for (method in clz.methods) {
            if (!isQuickJsMethod(method)) continue
            invoke(jsObj, method, javaObj)
        }
    }

    private fun invoke(jsObj: JSObject, method: Method, javaObj: Any) {
        set(jsObj, methodName(method), object : JSCallFunction {
            override fun call(vararg objects: Any?): Any? {
                try {
                    return method.invoke(javaObj, *objects)
                } catch (e: Throwable) {
                    return null
                }
            }
        })
    }

    private fun getContent(): String? {
        val global = "globalThis." + key
        val content = FileUtils.loadModule(api)
        if (isInvalidModuleContent(content)) {
            return null
        }
        val text = content ?: return null
        return if (text.contains("__jsEvalReturn")) {
            requireNotNull(ctx) { "js context not ready" }.evaluate("req = http")
            text + global + " = __jsEvalReturn()"
        } else if (text.contains("__JS_SPIDER__")) {
            text.replace("__JS_SPIDER__", global)
        } else {
            text.replace(Regex("export default.*?[{]"), global + " = {")
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun proxy1(params: Map<String, String>): Array<Any?>? {
        if (destroyed.get() || jsObject == null) return null
        val args = submitAndWait(Callable {
            JSUtils<String>().toObj(requireNotNull(ctx) { "js context not ready" }, params)
        }) ?: return null
        return callConverted("proxy", { value -> toProxyResult(value) }, args) as? Array<Any?>
    }

    private fun callConverted(func: String, converter: (Any?) -> Any?, vararg args: Any?): Any? {
        val target = jsObject ?: return null
        if (destroyed.get()) return null
        val started = System.nanoTime()
        var pending: Future<Async.Result>? = null
        return try {
            pending = executor.submit(Callable { Async.run(target, func, args, converter) })
            val result = pending.get(CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            val remaining = CALL_TIMEOUT_MS - TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            if (remaining <= 0L) throw TimeoutException()
            result.get(remaining)
        } catch (e: Exception) {
            if (e is TimeoutException || e is InterruptedException) {
                pending?.cancel(true)
                if (e is InterruptedException) Thread.currentThread().interrupt()
                if (e is TimeoutException) cancelByTag()
            }
            AppLog.e("QuickJS $func failed: " + e.javaClass.simpleName)
            if (func == "init") throw e
            null
        }
    }

    private fun toProxyResult(value: Any?): Array<Any?>? {
        val array = value as? JSArray ?: run {
            AppLog.i("echo-js-proxy-result " + (value?.javaClass?.simpleName ?: "null"))
            return null
        }
        val size = array.length()
        if (size < 3) return null
        val encoded = size > 4 && (array.get(4) as? Number)?.toInt() == 1
        val body = (if (encoded) base64Body(array.get(2)) else proxyBody(array.get(2))) ?: return null
        val result = arrayOfNulls<Any?>(4)
        result[0] = (array.get(0) as? Number)?.toInt() ?: 0
        result[1] = array.get(1) as? String ?: DEFAULT_MIME
        result[2] = body
        result[3] = proxyHeaders(if (size > 3) array.get(3) else null)
        return result
    }

    private fun proxyBody(raw: Any?): Any? {
        if (raw == null) return null
        if (raw is JSObject) {
            val token = proxyToken(raw)
            if (token != null) return global?.consumeStream(token)
            return ByteArrayInputStream(raw.stringify().toByteArray(Charset.defaultCharset()))
        }
        if (raw is JSArray) {
            val bytes = ByteArray(raw.length())
            for (index in bytes.indices) bytes[index] = (raw.get(index) as? Number)?.toInt()?.toByte() ?: 0
            return ByteArrayInputStream(bytes)
        }
        return ByteArrayInputStream(raw.toString().toByteArray(Charset.defaultCharset()))
    }

    private fun proxyToken(handle: JSObject): Int? {
        return try {
            (handle.getProperty("__token") as? Number)?.toInt()
        } catch (th: Throwable) {
            null
        }
    }

    private fun base64Body(raw: Any?): Any? {
        val text = raw as? String ?: return proxyBody(raw)
        return try {
            var content = text
            if (content.contains("base64,")) content = content.substring(content.indexOf("base64,") + 7)
            ByteArrayInputStream(Base64.decode(content, Base64.DEFAULT))
        } catch (e: Exception) {
            AppLog.e("JsSpider", e)
            proxyBody(raw)
        }
    }

    private fun proxyHeaders(raw: Any?): Map<String, String> {
        if (raw == null) return emptyMap()
        val headers = if (raw is JSObject) getHeader(raw.stringify()) else getHeader(raw)
        return ProxyHeaderPolicy.filter(headers)
    }

    private fun getHeader(headerRaw: Any?): Map<String, String> {
        val headers = HashMap<String, String>()
        if (headerRaw is JSONObject) {
            val json = headerRaw
            val keys = json.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                headers[key] = json.optString(key)
            }
        } else if (headerRaw is String) {
            try {
                val json = JSONObject(headerRaw)
                val keys = json.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    headers[key] = json.optString(key)
                }
            } catch (e: JSONException) {
                AppLog.i("getHeader: 无法解析 String 为 JSON" + e)
            }
        } else if (headerRaw is Map<*, *>) {
            for ((k, v) in headerRaw) {
                headers[k.toString()] = v.toString()
            }
        }
        return headers
    }

    @Throws(Exception::class)
    private fun proxy2(params: Map<String, String>?): Array<Any?> {
        val p = requireNotNull(params) { "params is null" }
        val url = p.get("url") ?: return arrayOfNulls(0)
        val header = p.get("header")
        val array = submitAndWait(Callable { JSUtils<String>().toArray(requireNotNull(ctx) { "js context not ready" }, RegexUtils.getPattern("/").split(url).toList()) })
        val obj = submitAndWait(Callable { requireNotNull(ctx) { "js context not ready" }.parse(header) })
        if (array == null || obj == null) return arrayOfNulls(0)
        val json = call("proxy", array, obj) as String? ?: return arrayOfNulls(0)
        val res = Res.objectFrom(json)
        var contentType = res.getContentType()
        if (TextUtils.isEmpty(contentType)) contentType = "application/octet-stream"
        val result = arrayOfNulls<Any?>(3)
        result[0] = 200
        result[1] = contentType
        if (res.getBuffer() == 2) {
            result[2] = ByteArrayInputStream(Base64.decode(res.getContent(), Base64.DEFAULT))
        } else {
            result[2] = ByteArrayInputStream(res.getContent().toByteArray(Charset.defaultCharset()))
        }
        return result
    }

    companion object {

        private const val DEFAULT_MIME = "application/octet-stream"

        private const val BYTECODE_VERSION: Byte = 67
        private const val EMPTY_MODULE_CODE: String =
            "const empty = null;\n" +
                    "export default empty;\n" +
                    "export const JSEncrypt = empty;\n" +
                    "export const NodeRSA = empty;\n" +
                    "export const pako = empty;\n" +
                    "export const JSON5 = empty;\n" +
                    "export const mb = empty;\n" +
                    "export const parse = empty;\n" +
                    "export const stringify = empty;\n" +
                    "export const inflate = empty;\n" +
                    "export const deflate = empty;\n" +
                    "export const gzip = empty;\n" +
                    "export const ungzip = empty;\n" +
                    "export const encrypt = empty;\n" +
                    "export const decrypt = empty;"

        private const val CALL_TIMEOUT_MS: Long = 120_000
        private const val INIT_TIMEOUT_MS: Long = 45_000

        private const val SPIDER_STRING_CODE: String = "import * as spider from %s\n\n" +
                "if (!globalThis.__JS_SPIDER__) {\n" +
                "    if (spider.__jsEvalReturn) {\n" +
                "        globalThis.req = http\n" +
                "        globalThis.__JS_SPIDER__ = spider.__jsEvalReturn()\n" +
                "        globalThis.__JS_SPIDER__.is_cat = true\n" +
                "    } else if (spider.default) {\n" +
                "        globalThis.__JS_SPIDER__ = typeof spider.default === 'function' ? spider.default() : spider.default\n" +
                "    }\n" +
                "}\n"

        @JvmStatic
        fun byteFF(bytes: ByteArray): ByteArray {
            val newBt = ByteArray(bytes.size - 4)
            newBt[0] = BYTECODE_VERSION
            System.arraycopy(bytes, 5, newBt, 1, bytes.size - 5)
            return newBt
        }

        private fun bytecode(bytes: ByteArray?): ByteArray? {
            if (bytes == null || bytes.isEmpty()) return null
            if (bytes[0] == BYTECODE_VERSION) return bytes
            AppLog.i("echo-bytecode-version-mismatch actual=" + bytes[0] + ", expected=" + BYTECODE_VERSION)
            return null
        }
    }
}
