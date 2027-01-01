package com.github.avbox.osc.player.engine.iso

import java.io.IOException
import okhttp3.Interceptor
import okhttp3.Response

internal class DiscRangeException : IOException("Disc server did not honor byte range")

// OkHttpDataSource normally handles a server ignoring Range by skipping from the
// beginning. On a disc that could consume tens of gigabytes just to read a UDF block.
internal object IsoRangeGuard : Interceptor {
    private val requestRange = Regex("""bytes=(\d+)-\d*""", RegexOption.IGNORE_CASE)
    private val contentRange = Regex("""bytes\s+(\d+)-(\d+)/(?:\d+|\*)""", RegexOption.IGNORE_CASE)

    internal fun accepts(request: String?, status: Int, received: String?): Boolean {
        val start = request?.let { requestRange.matchEntire(it.trim())?.groupValues?.get(1)?.toLongOrNull() }
            ?: return true
        if (status !in 200..299) return true // retain HTTP errors for the player's status handling
        if (status == 200 && start == 0L) return true // bounded leading probe
        if (status != 206) return false
        val result = contentRange.matchEntire(received?.trim().orEmpty()) ?: return false
        return result.groupValues[1].toLongOrNull() == start &&
            (result.groupValues[2].toLongOrNull() ?: -1L) >= start
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val response = chain.proceed(request)
        if (!accepts(request.header("Range"), response.code, response.header("Content-Range"))) {
            response.close()
            throw DiscRangeException()
        }
        return response
    }
}

internal fun Throwable.isDiscRangeFailure(): Boolean =
    generateSequence(this) { it.cause }.take(10).any { it is DiscRangeException }
