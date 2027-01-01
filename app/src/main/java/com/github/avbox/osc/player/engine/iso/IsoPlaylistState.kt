package com.github.avbox.osc.player.engine.iso

import com.github.avbox.osc.util.AppLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

object IsoPlaylistState {
    private val activeDisc = MutableStateFlow<IsoDiscInfo?>(null)
    val disc = activeDisc.asStateFlow()

    @Volatile
    private var baseOffset = 0L

    @Volatile
    private var totalDuration = 0L

    @Volatile
    private var windowDurations: List<Long> = emptyList()

    @Volatile
    private var fullBytes = 0L

    @Volatile
    private var streamLanguages: Map<Int, String> = emptyMap()

    @Volatile
    private var primaryVideoPid = -1

    fun reset() {
        activeDisc.value = null
        baseOffset = 0L
        totalDuration = 0L
        windowDurations = emptyList()
        fullBytes = 0L
        streamLanguages = emptyMap()
        primaryVideoPid = -1
    }

    fun update(selection: IsoSelection) {
        baseOffset = selection.baseMs
        totalDuration = selection.durationMs
        windowDurations = selection.segments.map { it.durationMs }
        fullBytes = selection.segments.sumOf { it.m2tsLength }
        activeDisc.value = selection.disc
    }

    internal fun publishStreams(streams: List<IsoStream>) {
        val languages = HashMap<Int, String>()
        for (stream in streams) {
            val language = stream.language ?: continue
            if (language.isEmpty()) continue
            if (!languages.containsKey(stream.pid)) languages[stream.pid] = language
        }
        streamLanguages = languages
        AppLog.i("echo-iso-stream-lang:count=${languages.size}")
    }

    internal fun languageForPid(pid: Int): String? = streamLanguages[pid]

    internal fun publishVideoPid(pid: Int?) {
        primaryVideoPid = pid?.takeIf { it > 0 } ?: -1
    }

    internal fun videoPid(): Int? = primaryVideoPid.takeIf { it > 0 }

    fun totalBytes(): Long = fullBytes

    fun durationMs(): Long = totalDuration

    fun baseOffsetMs(): Long = baseOffset

    fun segments(): Int = windowDurations.size

    fun seekable(): Boolean {
        val durations = windowDurations
        if (durations.isEmpty()) return false
        for (duration in durations) {
            if (duration <= 0L) return false
        }
        return true
    }

    fun windowDurationMs(index: Int): Long? = windowDurations.getOrNull(index)

    // The active timeline can start at a RAP part way through a title after resume.
    internal fun windowAt(positionMs: Long): Pair<Int, Long>? {
        val durations = windowDurations
        val start = baseOffset
        if (positionMs < start) return null
        var local = positionMs - start
        for ((index, duration) in durations.withIndex()) {
            if (duration <= 0L) return null
            if (local < duration) return index to local
            local -= duration
        }
        return null
    }

    internal fun mountedWindow(positionMs: Long, count: Int): Pair<Int, Long>? =
        windowAt(positionMs)?.takeIf { it.first < count }

    fun windowStartMs(index: Int): Long? {
        val durations = windowDurations
        if (index < 0 || index >= durations.size) return null
        var start = baseOffset
        for (position in 0 until index) start += durations[position]
        return start
    }
}
