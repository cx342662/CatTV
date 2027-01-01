package com.github.avbox.osc.util.parser

internal class ParserHealth(private val clock: () -> Long = { System.nanoTime() / 1_000_000 }) {
    enum class Failure { INVALID, HTTP, TIMEOUT, IO }
    internal data class Record(
        val successRate: Double = .5,
        val latency: Long = 500,
        val lastSuccess: Long? = null,
        val failures: Int = 0,
        val timeouts: Int = 0,
        val reason: Failure? = null,
        val until: Long = 0,
        val probing: Boolean = false,
    )
    internal fun fallbackDelay(key: Int, constrained: Boolean): Long {
        val record = get(key)
        val normal = record.latency.coerceIn(300L,800L)
        // Stagger existing contenders, without adding endpoints or workers.
        return when {
            constrained -> normal
            record.failures >= 2 -> 120L
            record.failures == 1 -> 200L
            record.lastSuccess == null -> 320L
            else -> normal
        }
    }

    private val records = object : LinkedHashMap<Int, Record>(128, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Record>) = size > 256
    }

    @Synchronized fun get(key: Int): Record = records[key] ?: Record()
    @Synchronized fun acquire(key: Int): Boolean {
        val record = get(key)
        if (record.until > clock() || record.probing) return false
        if (record.failures >= 3) records[key] = record.copy(probing = true)
        return true
    }
    @Synchronized fun cancel(key: Int) {
        val record = records[key] ?: return
        if (record.probing) records[key] = record.copy(probing = false)
    }
    @Synchronized fun finish(key: Int, elapsed: Long, error: Failure?) {
        val prev = get(key)
        val now = clock()
        val failures = if (error == null) 0 else prev.failures + 1
        val cooldown = when (failures) {
            0, 1, 2 -> 0L
            3 -> 30_000L
            4 -> 120_000L
            else -> 300_000L
        }
        records[key] = Record(
            successRate = prev.successRate * .75 + if (error == null) .25 else .0,
            latency = if (prev.lastSuccess == null && prev.failures == 0) elapsed else (prev.latency * 3 + elapsed) / 4,
            lastSuccess = if (error == null) now else prev.lastSuccess,
            failures = failures, timeouts = prev.timeouts + if (error == Failure.TIMEOUT) 1 else 0,
            reason = error, until = if (cooldown > 0) now + cooldown else 0,
        )
    }

    @Synchronized fun <T> ranked(entries: List<T>, id: (T) -> Int): List<T> {
        val now = clock()
        return entries.filter { val r = get(id(it)); r.until <= now && !r.probing }.sortedBy {
            val r = get(id(it))
            r.latency.coerceAtMost(4000) + (1 - r.successRate) * 2400 + r.failures * 500
        }
    }
}
