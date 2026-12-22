package com.github.avbox.osc.ui.theme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.kv.DEFAULT_CONTROL_SIZE

internal fun normalizeControlSize(value: Int): Int = ((value.coerceIn(60, 120) + 2) / 5 * 5).coerceIn(60, 120)

internal object ControlSizeState {
    private val keys = listOf("control_size_top", "control_size_clover", "control_size_nav_height", "control_size_nav_icon", "control_size_search", "control_size_search_icon")
    private var current by mutableStateOf(keys.map { if (com.github.avbox.osc.util.AppContextHolder.context() == null) DEFAULT_CONTROL_SIZE else normalize(KV.get(it, DEFAULT_CONTROL_SIZE)) })
    val values: List<Int> get() = current
    fun scale(index: Int): Float = current[index] / 100f
    fun normalize(value: Int): Int = normalizeControlSize(value)
    fun update(index: Int, value: Int) {
        val next = normalize(value)
        if (current[index] == next) return
        check(KV.put(keys[index], next))
        current = current.toMutableList().also { it[index] = next }
    }
    private const val gapKey = com.github.avbox.osc.util.KVKeys.HOME_ICON_GAP
    var iconGap by mutableStateOf(if (com.github.avbox.osc.util.AppContextHolder.context() == null) 12
        else KV.get(gapKey, 12).coerceIn(4, 24))
        private set

    fun updateGap(value: Int) {
        val next = value.coerceIn(4, 24)
        if (next != iconGap && KV.put(gapKey, next)) iconGap = next
    }

    fun reset() {
        keys.indices.forEach { update(it, DEFAULT_CONTROL_SIZE) }
        updateGap(12)
    }
}
