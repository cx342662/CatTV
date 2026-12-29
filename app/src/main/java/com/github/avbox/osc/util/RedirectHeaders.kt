package com.github.avbox.osc.util

import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response

internal object RedirectHeaders : Interceptor {
    private val safe = setOf("accept", "accept-encoding", "accept-language", "range", "if-range",
        "user-agent", "host", "connection", "content-type", "content-length", "transfer-encoding")

    private fun canKeepDoubanReferer(first: Request, redirected: Request): Boolean {
        val from = first.url
        val to = redirected.url
        val referer = first.headers("Referer").singleOrNull() ?: return false
        return first.method == "GET" && redirected.method == "GET" &&
            from.scheme == "http" && from.host == "api.douban.com" && from.port == 80 &&
            to.isHttps && to.host == "frodo.douban.com" && to.port == 443 &&
            first.headers("Host").singleOrNull().equals(to.host, ignoreCase = true) &&
            from.encodedPath == to.encodedPath &&
            redirected.headers("Referer").singleOrNull() == referer
    }

    internal fun sanitize(first: Request, redirected: Request): Request {
        val from = first.url
        val to = redirected.url
        if (from.scheme == to.scheme && from.host == to.host && from.port == to.port) return redirected
        val builder = redirected.newBuilder()
        for (name in redirected.headers.names()) {
            if (name.equals("Referer", true) && canKeepDoubanReferer(first, redirected)) continue
            if (name.lowercase() !in safe && (first.header(name) != null ||
                    name.equals("Cookie", true) || name.equals("Authorization", true))) {
                builder.removeHeader(name)
            }
        }
        return builder.build()
    }

    override fun intercept(chain: Interceptor.Chain): Response =
        chain.proceed(sanitize(chain.call().request(), chain.request()))
}
