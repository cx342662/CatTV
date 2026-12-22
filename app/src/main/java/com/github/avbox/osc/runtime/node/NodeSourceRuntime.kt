package com.github.avbox.osc.runtime.node

import android.content.Context
import android.content.Intent
import android.content.ComponentName
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import okhttp3.OkHttpClient
import okhttp3.Call
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import okhttp3.HttpUrl.Companion.toHttpUrl

internal object NodeSourceRuntime {
    private val localClient = OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY)
        .connectTimeout(1, TimeUnit.SECONDS).callTimeout(4, TimeUnit.SECONDS).build()
    private var activeDigest: String? = null
    private var hostComments = false
    private var webPaths = listOf("/website")
    internal fun isWebPage(body: String): Boolean {
        val start = body.trimStart().removePrefix("\uFEFF").trimStart()
        return start.startsWith("<") && listOf("<html", "<!doctype html", "<body", "<script").any { start.contains(it, true) }
    }
    private var activePort = 0
    private var binding: RuntimeConnection? = null
    private var activeContext: Context? = null
    private var activeScript: File? = null
    private var generation = 0L
    private val recovery = NodeRecoveryBudget()
    private val spiders = ConcurrentHashMap<String, NodeHttpSpider>()

    fun spider(api: String, extend: String?): NodeHttpSpider =
        spiders.computeIfAbsent(api + "\u0000" + extend.orEmpty()) { NodeHttpSpider(api, extend) }

    @Synchronized
    fun configurationUrl(): String {
        if (activeDigest == null) throw IOException("猫源尚未启动，请重新加载接口")
        ensureEndpoint("cattv-node://127.0.0.1:$activePort/spider/config")
        val base = "http://127.0.0.1:$activePort"
        val probe = localClient.newBuilder().followRedirects(false).callTimeout(2, TimeUnit.SECONDS).build()
        for (path in webPaths) {
            val request = okhttp3.Request.Builder().url(base + path).header("Accept", "text/html").build()
            try {
                probe.newCall(request).execute().use { response ->
                    if (response.isRedirect) {
                        val next = response.header("Location")?.let { request.url.resolve(it) }
                        if (next != null && next.scheme == "http" && next.port == activePort &&
                            next.host in setOf("127.0.0.1", "localhost"))
                            return next.newBuilder().host("127.0.0.1").build().toString()
                    }
                    if (response.isSuccessful && isWebPage(response.peekBody(4096L).string())) return base + path
                }
            } catch (_: IOException) { continue }
        }
        throw IOException("猫源已启动，但未找到网盘网页。可返回站点列表选择「我的云盘」或重新加载接口。")
    }

    @Synchronized
    fun ensureEndpoint(api: String): Pair<Long, Long> {
        check(Looper.myLooper() != Looper.getMainLooper()) { "Node requests must run off the main thread" }
        val endpoint = api.replaceFirst("cattv-node://", "http://").toHttpUrl()
        if (endpoint.host != "127.0.0.1" || endpoint.port != activePort || activeDigest == null) {
            throw IOException("Cat source session is no longer active")
        }
        if (isListening(activePort)) return generation to (binding?.epoch?.get() ?: 0L)
        if (!recovery.tryAcquire(SystemClock.elapsedRealtime())) throw IOException("Cat runtime restart limit reached")
        val context = activeContext ?: throw IOException("Cat runtime context unavailable")
        val script = activeScript ?: throw IOException("Cat runtime script unavailable")
        stopBinding(context)
        startBinding(context, script, activePort)
        awaitConfig(activePort)
        generation++
        return generation to (binding?.epoch?.get() ?: 0L)
    }

    fun isChecksumSource(url: String, content: String): Boolean =
        NodeScriptStore.isChecksumUrl(url) && NodeScriptStore.checksum(content) != null

    @Synchronized
    fun config(context: Context, checksumUrl: String, checksum: String, onDownload: (Call) -> Unit = {}): String {
        check(Looper.myLooper() != Looper.getMainLooper()) { "Node source loading must run off the main thread" }
        val digest = requireNotNull(NodeScriptStore.checksum(checksum)) { "Invalid Cat source checksum" }
        val directory = File(context.filesDir, "catnode").apply { mkdirs() }
        val expectedScript = NodeScriptStore.localFile(directory, checksumUrl) ?: File(directory, "$digest.cjs")
        if (activeDigest == digest && activeScript == expectedScript && activePort != 0 && hostComments == LogVar.enabled(context)) {
            try { return loadConfig(activePort) } catch (error: IOException) {
                com.github.avbox.osc.util.AppLog.e("echo-catnode-session-unavailable", error)
            }
        }
        // Keep the existing session if the new script cannot be downloaded or verified.
        val script = NodeScriptStore.prepare(directory, checksumUrl, digest, onDownload = onDownload)
        stopBinding(context)
        activeDigest = null
        spiders.clear()
        val port = ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress()).use { it.localPort }
        activePort = port
        activeContext = context.applicationContext
        activeScript = script
        startBinding(context, script, port)
        try {
            val config = awaitConfig(port)
            activeDigest = digest
            generation++
            recovery.reset()
            return config
        } catch (error: Exception) {
            stopBinding(context)
            throw error
        }
    }

    private fun startBinding(context: Context, script: File, port: Int) {
        val connection = RuntimeConnection()
        hostComments = LogVar.enabled(context)
        val intent = Intent(context, NodeService::class.java)
            .putExtra("script", script.absolutePath)
            .putExtra("port", port)
            .putExtra(NodeService.HOST_COMMENTS, hostComments)
        check(context.bindService(intent, connection, Context.BIND_AUTO_CREATE)) {
            "Could not bind Cat runtime"
        }
        binding = connection
    }

    private fun awaitConfig(port: Int): String {
        val deadline = SystemClock.elapsedRealtime() + 30_000
        var lastError: Exception? = null
        while (SystemClock.elapsedRealtime() < deadline) {
            try {
                val config = loadConfig(port)
                return config
            } catch (error: IOException) {
                lastError = error
            } catch (error: org.json.JSONException) {
                lastError = error
            }
            Thread.sleep(200)
        }
        throw IOException("Cat source did not become ready; inspect catnode/runtime.log", lastError)
    }

    private fun stopBinding(context: Context) {
        val connection = binding ?: return
        connection.connected.await(3, TimeUnit.SECONDS)
        val binder = connection.binder
        val stopped = CountDownLatch(1)
        val death = IBinder.DeathRecipient { stopped.countDown() }
        try {
            try { binder?.linkToDeath(death, 0) } catch (error: android.os.RemoteException) { stopped.countDown() }
            context.unbindService(connection)
            binding = null
            if (binder?.isBinderAlive == true && !stopped.await(3, TimeUnit.SECONDS)) {
                throw IOException("Previous Cat runtime has not stopped")
            }
        } finally {
            if (binder?.isBinderAlive == true) binder.unlinkToDeath(death, 0)
        }
    }

    private class RuntimeConnection : ServiceConnection {
        val connected = CountDownLatch(1)
        val epoch = AtomicLong()
        @Volatile var binder: IBinder? = null
            private set

        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            binder = service
            epoch.incrementAndGet()
            connected.countDown()
        }
        override fun onServiceDisconnected(name: ComponentName?) = Unit
        override fun onNullBinding(name: ComponentName?) { connected.countDown() }
        override fun onBindingDied(name: ComponentName?) { connected.countDown() }
    }

    private fun loadConfig(port: Int): String {
        val root = JSONObject(get("http://127.0.0.1:$port/config", 4 * 1024 * 1024).toString(Charsets.UTF_8))
        val normalized = normalizeConfig(root, port)
        val declared = listOf("website", "webui", "configUrl").map { root.optString(it) }
            .filter { it.startsWith("/") && !it.startsWith("//") && !it.contains("..") && !it.contains('\\') }
        webPaths = (declared + listOf("/website", "/website/", "/webui/", "/")).distinct()
        return normalized.toString()
    }

    internal fun normalizeConfig(root: JSONObject, port: Int): JSONObject {
        require(port in 1024..65535)
        val sites = root.optJSONObject("video")?.optJSONArray("sites") ?: root.optJSONArray("sites")
            ?: throw IOException("Cat source returned no video sites")
        val output = JSONArray()
        for (index in 0 until sites.length()) {
            val original = sites.optJSONObject(index) ?: continue
            val path = original.optString("api")
            if (!path.startsWith("/spider/") || path.contains("..") || path.contains('?') || path.contains('#')) continue
            val site = JSONObject(original.toString())
            site.put("type", 3)
            site.put("api", "cattv-node://127.0.0.1:$port$path")
            output.put(site)
        }
        if (output.length() == 0) throw IOException("Cat source returned no compatible video sites")
        return JSONObject().put("sites", output).apply {
            val icon = com.github.avbox.osc.util.SourceIcon.of("", root)
            if (icon.isNotEmpty()) put("icon", icon)
        }
    }

    private fun get(url: String, limit: Int): ByteArray = localClient.newCall(com.github.avbox.osc.net.sourceRequest(url)).execute().use { response ->
        if (!response.isSuccessful) throw IOException("Cat source HTTP ${response.code}")
        val body = response.body ?: throw IOException("Empty Cat source response")
        body.byteStream().use { stream ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                if (output.size() + read > limit) throw IOException("Cat source response exceeds limit")
                output.write(buffer, 0, read)
            }
            output.toByteArray()
        }
    }

    private fun isListening(port: Int): Boolean = try {
        java.net.Socket().use { it.connect(java.net.InetSocketAddress("127.0.0.1", port), 100) }
        true
    } catch (_: IOException) { false }
}
