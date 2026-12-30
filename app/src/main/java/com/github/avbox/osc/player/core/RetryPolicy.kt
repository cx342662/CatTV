package com.github.avbox.osc.player.core

import androidx.media3.datasource.HttpDataSource

object RetryPolicy {

    enum class Transport(val delayMs: Long) {
        OTHER(0), AUTH(-1), EXPIRED(0), MISSING(0), RANGE(0), THROTTLE(2_000), SERVER(850),
        DNS(1_200), TLS(-1), TIMEOUT(500), CONNECTION(600), INVALID_CONTENT(0),
    }

    fun transport(status: Int, error: Throwable? = null): Transport {
        when (status) {
            401 -> return Transport.AUTH
            403, 410 -> return Transport.EXPIRED
            404 -> return Transport.MISSING
            416 -> return Transport.RANGE
            429 -> return Transport.THROTTLE
            in 500..599 -> return Transport.SERVER
        }
        var cause = error
        var network = false
        repeat(MAX_CAUSE_DEPTH + 1) {
            val current = cause ?: return if (network) Transport.CONNECTION else Transport.OTHER
            when (current) {
                is javax.net.ssl.SSLException, is java.security.cert.CertificateException -> return Transport.TLS
                is java.net.UnknownHostException -> return Transport.DNS
                is java.net.SocketTimeoutException -> return Transport.TIMEOUT
                is HttpDataSource.InvalidContentTypeException -> return Transport.INVALID_CONTENT
                is java.net.SocketException, is HttpDataSource.HttpDataSourceException -> network = true
            }
            cause = current.cause
        }
        return if (network) Transport.CONNECTION else Transport.OTHER
    }

    internal class LiveCycle {
        private val failed = mutableSetOf<Triple<Int, Int, Int>>()
        fun reset() = failed.clear()
        fun allowSwitch(group: Int, channel: Int, source: Int): Boolean =
            failed.size < 8 && failed.add(Triple(group, channel, source))
    }

    fun liveDelay(retries: Int, transport: Transport): Long? {
        if (transport.delayMs < 0 || retries !in 0..1) return null
        return maxOf(transport.delayMs, if (retries == 0) 500L else 1500L)
    }

    private const val MANIFEST_MALFORMED = "ERROR_CODE_PARSING_MANIFEST_MALFORMED"

    private const val BAD_HTTP_STATUS = "ERROR_CODE_IO_BAD_HTTP_STATUS"

    private const val MAX_CAUSE_DEPTH = 5

    fun shouldRefreshResolve(errorCodeName: String?): Boolean =
        errorCodeName == MANIFEST_MALFORMED

    fun isHttpStatusError(errorCodeName: String?): Boolean =
        errorCodeName == BAD_HTTP_STATUS

    fun httpStatusOf(error: Throwable?): Int {
        var cause = error
        var depth = 0
        while (cause != null && depth <= MAX_CAUSE_DEPTH) {
            val status = (cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode ?: 0
            if (status > 0) return status
            cause = cause.cause
            depth++
        }
        return 0
    }

    fun httpStatusForTip(error: Throwable?, localProxy: Boolean): Int {
        val status = httpStatusOf(error)
        if (localProxy && status == LOCAL_PROXY_FAILURE_STATUS) return 0
        return status
    }

    private const val LOCAL_PROXY_FAILURE_STATUS = 500
}
