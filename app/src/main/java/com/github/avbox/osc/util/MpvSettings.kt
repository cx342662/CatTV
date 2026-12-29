package com.github.avbox.osc.util

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

object MpvSettings {
    private val decodeValue = MutableStateFlow(if (AppContextHolder.context() == null) "auto" else KV.get("mpv_hwdec", "auto"))
    val decode = decodeValue.asStateFlow()
    private val cacheValue = MutableStateFlow(if (AppContextHolder.context() == null) 0 else KV.get("mpv_cache_mb", 0))
    val cache = cacheValue.asStateFlow()
    val decoders = listOf("mediacodec-copy", "mediacodec", "no", "auto")
    val caches = listOf(32, 64, 128, 256, 0)
    fun selectDecoder(index: Int) {
        val value = decoders.getOrNull(index) ?: return
        KV.put("mpv_hwdec", value)
        decodeValue.value = value
    }
    fun selectCache(index: Int) {
        val value = caches.getOrNull(index) ?: return
        KV.put("mpv_cache_mb", value)
        cacheValue.value = value
    }
}
