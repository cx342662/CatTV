package com.github.avbox.osc.util

import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class PlaybackClock {
    private var last = -1L
    private var previous = 0L
    private var generation = -1
    private var previousLive = false
    private var pending = 0L

    fun tick(now: Long, position: Long, speed: Float, content: Int, liveWindow: Boolean = false): Long {
        val elapsed = now - last
        val delta = position - previous
        val progressed = liveWindow || (delta > 0 && delta <= elapsed * speed.coerceIn(.25f, 8f) + 1000)
        if (last >= 0 && generation == content && previousLive == liveWindow && elapsed in 1..4000 && progressed) {
            pending += elapsed
        }
        previousLive = liveWindow
        last = now
        previous = position
        generation = content
        return if (pending >= 15_000L) takePending() else 0L
    }

    fun stop(): Long {
        last = -1L
        return takePending()
    }

    private fun takePending(): Long = pending.also { pending = 0L }
}

internal data class WatchTotals(val today: Long = 0, val week: Long = 0, val month: Long = 0)

internal object WatchTime {
    private val writer = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + writer)

    internal fun days(raw: String, today: LocalDate): MutableMap<Long, Long> {
        val now = today.toEpochDay()
        return raw.split(',').mapNotNull { piece ->
            val day = piece.substringBefore('=').toLongOrNull() ?: return@mapNotNull null
            val value = piece.substringAfter('=', "").toLongOrNull() ?: return@mapNotNull null
            if (day in (now - 30)..now && value in 1L..90_000_000L) day to value else null
        }.toMap().toMutableMap()
    }

    internal fun totals(values: Map<Long, Long>, today: LocalDate): WatchTotals {
        val current = today.toEpochDay()
        val monday = current - today.dayOfWeek.value + 1
        val first = today.withDayOfMonth(1).toEpochDay()
        return WatchTotals(values[current] ?: 0, values.filterKeys { it in monday..current }.values.sum(),
            values.filterKeys { it in first..current }.values.sum())
    }

    fun record(ms: Long) {
        if (ms <= 0) return
        scope.launch {
            val today = LocalDate.now()
            val data = days(KV.get(KVKeys.WATCH_DAYS, ""), today)
            val key = today.toEpochDay()
            data[key] = (data.getOrDefault(key, 0L) + ms).coerceAtMost(90_000_000L)
            KV.put(KVKeys.WATCH_DAYS, data.entries.joinToString(",") { it.key.toString() + "=" + it.value })
        }
    }

    suspend fun snapshot() = withContext(writer) {
        val today = LocalDate.now()
        totals(days(KV.get(KVKeys.WATCH_DAYS, ""), today), today)
    }

    suspend fun clear() = withContext(writer) { KV.delete(KVKeys.WATCH_DAYS) }
}
