package com.github.avbox.osc.bean

data class SourceProbeResult(val latencyMs: Long, val siteCount: Int, val success: Boolean, val measuredAt: Long, val kind: String = "", val icon: String = "") {
    fun isFresh(now: Long, checksumSource: Boolean = false): Boolean {
        val lifetime = when {
            success -> 86_400_000L
            checksumSource -> 30_000L
            else -> 600_000L
        }
        return now >= measuredAt && now - measuredAt < lifetime
    }
}
