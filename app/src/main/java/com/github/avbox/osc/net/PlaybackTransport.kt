package com.github.avbox.osc.net

import okhttp3.Call
import okhttp3.Connection
import okhttp3.Dispatcher
import okhttp3.EventListener
import okhttp3.OkHttpClient
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy

// Keep the parent's connection pool, but do not queue media behind catalogue requests.
internal fun OkHttpClient.Builder.playbackTransport() = apply {
    dispatcher(Dispatcher().apply { maxRequestsPerHost = 10 })
    eventListenerFactory { call -> call.request().tag(StartupTrace::class.java) ?: EventListener.NONE }
    addInterceptor { chain ->
        chain.request().tag(StartupTrace::class.java)?.dispatched()
        chain.proceed(chain.request())
    }
}

// One trace per sampled call. No hostnames, URLs, addresses or headers retained.
internal class StartupTrace(private val now: () -> Long = { android.os.SystemClock.elapsedRealtime() }) : EventListener() {
    private val start = now()
    private var dnsStartMs = -1L
    private var connectStartMs = -1L
    private var dispatchMs = -1L
    private var dnsMs = 0L
    private var connectMs = 0L
    private var headersAt = -1L
    private var lastHop = -1L
    private var status = 0
    private var redirected = false

    fun dispatched() { dispatchMs = now() - start }
    override fun dnsStart(call: Call, domainName: String) { dnsStartMs = now() }
    override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<InetAddress>) {
        if (dnsStartMs >= 0) dnsMs += now() - dnsStartMs
        dnsStartMs = -1
    }
    @Synchronized override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
        if (connectStartMs < 0) connectStartMs = now()
    }
    @Synchronized override fun connectionAcquired(call: Call, connection: Connection) {
        if (connectStartMs < 0) return
        connectMs += now() - connectStartMs
        connectStartMs = -1
    }
    fun headers(code: Int, waitMs: Long, redirect: Boolean) {
        headersAt = now()
        status = code
        lastHop = waitMs.coerceIn(0L, headersAt - start)
        redirected = redirect
    }
    fun summary(read: Boolean): String {
        val elapsed = now()
        val stages = if (dispatchMs < 0) "" else "调度 ${dispatchMs}ms  DNS ${dnsMs}ms  建连 ${connectMs}ms  "
        val response = if (headersAt < 0) "未收到响应" else
            "HTTP $status  跳转 ${if (redirected) "是" else "否"}  末跳响应 ${lastHop}ms  " +
                "累计到响应头 ${headersAt - start}ms"
        val end = if (read) "响应头到首读 ${elapsed - headersAt}ms" else "未完成首读"
        return "$stages$response  $end  总计 ${elapsed - start}ms"
    }
}
