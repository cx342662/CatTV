package com.github.avbox.osc.util.parser

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

internal class WebParserRace(
    private val scope: Int,
    private val health: ParserHealth,
    private val connected: () -> Boolean,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val staggerMs: Long = 650L,
    private val batchMs: Long = 4_500L,
    private val lastMs: Long = 15_000L,
) {
    class EndpointFailure(val reason: ParserHealth.Failure) : IOException()

    private fun key(endpoint: String) = 31 * scope + endpoint.hashCode()

    suspend fun <T : Any> first(
        targets: List<String>,
        lowMemory: Boolean,
        fetch: suspend (String) -> T,
    ): T? = coroutineScope {
        val pending = ConcurrentLinkedQueue(health.ranked(targets.distinct(), ::key))
        val slots = minOf(pending.size, if (lowMemory) 1 else 2)
        if (slots == 0) return@coroutineScope null
        val remaining = AtomicInteger(slots)
        val winner = CompletableDeferred<T?>()
        val workers = List(slots) { index ->
            launch {
                try {
                    if (index > 0) delay(staggerMs)
                    while (isActive && !winner.isCompleted) {
                        val endpoint = pending.poll() ?: break
                        val id = key(endpoint)
                        if (!health.acquire(id)) continue
                        val started = clock()
                        val budget = if (pending.isEmpty()) lastMs else batchMs
                        var failure: ParserHealth.Failure? = null
                        var success = false
                        try {
                            val result = withTimeoutOrNull(budget) { fetch(endpoint) }
                            if (result == null) failure = ParserHealth.Failure.TIMEOUT
                            else success = winner.complete(result)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: EndpointFailure) {
                            failure = e.reason
                        } catch (_: IOException) {
                            failure = ParserHealth.Failure.IO
                        } catch (_: RuntimeException) {
                            failure = ParserHealth.Failure.INVALID
                        } finally {
                            if (success || (failure != null && isActive && !winner.isCompleted && connected())) {
                                health.finish(id, (clock() - started).coerceAtLeast(0), failure)
                            } else {
                                health.cancel(id)
                            }
                        }
                    }
                } finally {
                    if (remaining.decrementAndGet() == 0) winner.complete(null)
                }
            }
        }
        try {
            winner.await()
        } finally {
            workers.forEach { it.cancel() }
        }
    }
}
