package com.github.avbox.osc.util.parser

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class WebParserRaceTest {
    private var now = 100L
    private val health = ParserHealth { now }
    private fun race(scope: Int = 31, online: Boolean = true) =
        WebParserRace(scope, health, { online }, { now }, 0, 100, 500)
    private fun record(name: String) = health.get(31 * 31 + name.hashCode())

    @Test fun firstSuccessReleasesLoserAndDoesNotPenalizeIt() = runBlocking {
        var closed = 0
        val started = mutableListOf<String>()
        val result = withTimeout(3000L) {
            race().first(listOf("slow", "fast", "unused"), false) {
                started += it
                try {
                    if (it == "slow") awaitCancellation()
                    now += 75L
                    it
                } finally {
                    closed++
                }
            }
        }
        assertEquals("fast", result)
        assertEquals(listOf("slow", "fast"), started)
        assertEquals(2, closed)
        assertEquals(0, record("slow").failures)
        assertEquals(75L, record("fast").latency)
        val next = race().first(listOf("slow", "fast"), true) { it }
        assertEquals("fast", next)
    }

    @Test fun cooldownAndNewConfigurationAreIndependent() = runBlocking {
        repeat(3) {
            assertNull(race().first<String>(listOf("bad", "bad"), false) {
                throw WebParserRace.EndpointFailure(ParserHealth.Failure.HTTP)
            })
        }
        assertEquals(3, record("bad").failures)
        assertEquals(ParserHealth.Failure.HTTP, record("bad").reason)
        assertNull(race().first(listOf("bad"), false) { it })
        assertEquals("bad", race(99).first(listOf("bad"), false) { it })
        now += 30_000
        val waiting = CompletableDeferred<Unit>()
        val first = launch {
            race().first<String>(listOf("bad"), false) {
                waiting.complete(Unit)
                awaitCancellation()
            }
        }
        withTimeout(2000) { waiting.await() }
        assertNull(race().first(listOf("bad"), false) { it })
        first.cancelAndJoin()
        assertFalse(record("bad").probing)
        assertEquals("bad", race().first(listOf("bad"), false) { it })
        assertEquals(0, record("bad").failures)
    }

    @Test fun timeoutReleasesSingleSlotAndOfflineDoesNotScore() = runBlocking {
        var active = 0
        val result = race().first(listOf("timeout", "next"), true) {
            try {
                assertEquals(1, ++active)
                if (it == "timeout") awaitCancellation()
                it
            } finally { active-- }
        }
        assertEquals("next", result)
        assertEquals(1, record("timeout").timeouts)
        assertEquals(0, active)
        assertNull(race(online = false).first<String>(listOf("offline"), true) { throw java.io.IOException() })
        assertEquals(0, record("offline").failures)
    }

    @Test fun requestContextRecognizesExtensionlessMediaWithoutTrustingRanges() {
        assertTrue(MediaCandidate.indicatesMedia(mapOf("Sec-Fetch-Dest" to "video")))
        assertTrue(MediaCandidate.indicatesMedia(mapOf("accept" to "application/dash+xml, */*")))
        assertFalse(MediaCandidate.indicatesMedia(mapOf("Range" to "bytes=0-", "Accept" to "*/*")))
        assertFalse(MediaCandidate.indicatesMedia(mapOf("Accept" to "text/html,video/webm")))
        assertFalse(MediaCandidate.acceptable("https://site.invalid/src.js"))
    }
}
