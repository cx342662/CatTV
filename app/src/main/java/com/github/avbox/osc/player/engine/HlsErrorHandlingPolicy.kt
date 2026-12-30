package com.github.avbox.osc.player.engine

import androidx.media3.common.C
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import com.github.avbox.osc.player.core.RetryPolicy
import java.io.IOException

class HlsErrorHandlingPolicy : DefaultLoadErrorHandlingPolicy() {

    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val base = super.getRetryDelayMsFor(loadErrorInfo)
        if (base == C.TIME_UNSET) return base
        val status = RetryPolicy.httpStatusOf(loadErrorInfo.exception)
        val failure = RetryPolicy.transport(status, loadErrorInfo.exception)
        if (failure.delayMs < 0 || failure == RetryPolicy.Transport.INVALID_CONTENT ||
            status == 403 || status == 410 || status == 416 ||
            loadErrorInfo.errorCount > MAX_RETRIES) return C.TIME_UNSET
        if (status == 404 && loadErrorInfo.errorCount > 1) return C.TIME_UNSET
        return maxOf(base, failure.delayMs, retryDelay(loadErrorInfo.errorCount))
    }

    override fun getMinimumLoadableRetryCount(dataType: Int): Int {
        if (dataType == C.DATA_TYPE_MEDIA) {
            return MAX_RETRIES
        }
        return super.getMinimumLoadableRetryCount(dataType)
    }

    override fun getFallbackSelectionFor(
        fallbackOptions: LoadErrorHandlingPolicy.FallbackOptions,
        loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo,
    ): LoadErrorHandlingPolicy.FallbackSelection? {
        return super.getFallbackSelectionFor(fallbackOptions, loadErrorInfo)
    }

    companion object {
        const val MAX_RETRIES = 3

        const val RETRY_DELAY_MS = 500L
        internal fun retryDelay(count: Int) = RETRY_DELAY_MS shl (count - 1).coerceIn(0, 2)

        @JvmStatic
        fun isChunkError(exception: Throwable?): Boolean = exception is IOException
    }
}
