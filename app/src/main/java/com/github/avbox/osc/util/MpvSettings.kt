package com.github.avbox.osc.util

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

object MpvSettings {
    private val decodeValue = MutableStateFlow(if (AppContextHolder.context() == null) "mediacodec-copy" else KV.get("mpv_hwdec", "mediacodec-copy"))
    val decode = decodeValue.asStateFlow()
    private val cacheValue = MutableStateFlow(if (AppContextHolder.context() == null) 64 else KV.get("mpv_cache_mb", 64))
    val cache = cacheValue.asStateFlow()
    val decoders = listOf("mediacodec-copy", "mediacodec", "no")
    val caches = listOf(32, 64, 128, 256)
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
