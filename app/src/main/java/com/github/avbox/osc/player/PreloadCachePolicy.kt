package com.github.avbox.osc.player

object PreloadCachePolicy {
    const val TTL_MS = 180_000L
    const val MAX_ENTRIES = 5

    @JvmStatic
    fun isExpired(nowMs: Long, cachedAtMs: Long): Boolean = nowMs - cachedAtMs > TTL_MS

    // A short-lived URL can expire before the general preload TTL. Ignore relative TTLs
    // and unrelated values, and never alter or reconstruct the signed URL.
    internal fun urlExpiresSoon(url: String, nowMs: Long): Boolean {
        val query = url.substringBefore('#').substringAfter('?', "")
        return query.splitToSequence('&').any { part ->
            val name = part.substringBefore('=')
            if (!name.equals("expires", true) && !name.equals("exp", true)) return@any false
            val value = part.substringAfter('=', "")
            val timestamp = value.toLongOrNull() ?: return@any false
            val expiryMs = when (value.length) {
                10 -> timestamp * 1000L
                13 -> timestamp
                else -> return@any false
            }
            expiryMs <= nowMs + 5_000L
        }
    }

    @JvmStatic
    fun sizeExceeded(size: Int): Boolean = size > MAX_ENTRIES
}
