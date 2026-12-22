package com.github.avbox.osc.util

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal object SmartSkipSettings {
    private const val DEFAULT_TVMAZE = true

    data class Config(
        val intro: Boolean = true,
        val outro: Boolean = true,
        val autoIntro: Boolean = false,
        val autoOutro: Boolean = false,
        val prompts: Boolean = true,
        val tvmaze: Boolean = DEFAULT_TVMAZE,
    )

    private fun read(key: String, default: Boolean) = if (AppContextHolder.context() == null) default else KV.get(key, default)
    private val current = MutableStateFlow(Config(
        read("smart_skip_intro", true), read("smart_skip_outro", true),
        read("smart_skip_auto_intro", false), read("smart_skip_auto_outro", false), read("smart_skip_prompts", true),
        read("smart_skip_tvmaze", DEFAULT_TVMAZE),
    ))
    val config = current.asStateFlow()

    fun update(key: String, enabled: Boolean) {
        val updated = when (key) {
            "smart_skip_intro" -> current.value.copy(intro = enabled)
            "smart_skip_outro" -> current.value.copy(outro = enabled)
            "smart_skip_auto_intro" -> current.value.copy(autoIntro = enabled)
            "smart_skip_auto_outro" -> current.value.copy(autoOutro = enabled)
            "smart_skip_prompts" -> current.value.copy(prompts = enabled)
            "smart_skip_tvmaze" -> current.value.copy(tvmaze = enabled)
            else -> return
        }
        if (KV.put(key, enabled)) current.value = updated
    }
}
