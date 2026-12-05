package com.github.avbox.osc.util

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

object HeroPosterSettings {
    const val KEY = "detail_video_poster"
    private val current = MutableStateFlow(if (AppContextHolder.context() == null) false else KV.get(KEY, false))
    val enabled = current.asStateFlow()
    private val soundMuted = MutableStateFlow(true)
    val muted = soundMuted.asStateFlow()

    fun toggleMuted() { soundMuted.value = !soundMuted.value }

    fun setEnabled(value: Boolean) {
        KV.put(KEY, value)
        current.value = value
    }
}
