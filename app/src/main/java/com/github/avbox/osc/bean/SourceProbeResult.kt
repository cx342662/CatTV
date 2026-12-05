package com.github.avbox.osc.bean

data class SourceProbeResult(val latencyMs: Long, val siteCount: Int, val success: Boolean, val measuredAt: Long) {
    fun isFresh(now: Long): Boolean = now >= measuredAt && now - measuredAt < if (success) 86400000 else 600000
}
