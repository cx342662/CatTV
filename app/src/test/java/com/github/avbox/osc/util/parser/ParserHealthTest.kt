package com.github.avbox.osc.util.parser

import com.github.avbox.osc.util.RedirectHeaders
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test

class ParserHealthTest {
    @Test fun halfOpenRetriesAreBoundedAndIsolated() {
        var time = 1L
        val health = ParserHealth { time }
        repeat(3) { health.finish(1, 500, ParserHealth.Failure.TIMEOUT) }
        assertEquals(3, health.get(1).timeouts)
        for (wait in listOf(30000L, 120000L, 300000L)) {
            time += wait - 1
            assertFalse(health.acquire(1))
            assertTrue(health.acquire(2))
            time++
            assertTrue(health.acquire(1))
            assertFalse(health.acquire(1))
            health.cancel(1)
            assertTrue(health.acquire(1))
            health.finish(1, 600, ParserHealth.Failure.HTTP)
        }
        time += 300000
        assertTrue(health.acquire(1))
        health.finish(1, 100, null)
        assertEquals(0, health.get(1).failures)
        assertEquals(time, health.get(1).lastSuccess)
        assertTrue(health.acquire(1))
    }

    @Test fun fasterSuccessfulEndpointsStartFirst() {
        val health = ParserHealth()
        health.finish(1, 900, null)
        health.finish(2, 120, null)
        health.finish(3, 120, ParserHealth.Failure.INVALID)
        assertEquals(listOf(2, 1, 3), health.ranked(listOf(1,3,2)) { it })
    }

    @Test fun classifyMediaAndRejectHtml() {
        for (ext in listOf("M3U8", "Mp4", "flv", "ts", "mpd", "mkv", "webm")) {
            assertTrue(MediaCandidate.known("https://media.invalid/show.$ext?sign=1"))
        }
        assertFalse(MediaCandidate.acceptable("https://media.invalid/banner.gif?name=x.mp4"))
        assertFalse(MediaCandidate.acceptable("https://media.invalid/ads/bad.mp4"))
        assertTrue(MediaCandidate.acceptable("https://media.invalid/stream?id=1"))
        assertEquals(false, MediaCandidate.evidence(200, "video/mp4", " <!DOCTYPE html>".toByteArray()))
        assertEquals(false, MediaCandidate.evidence(403, "video/mp4", byteArrayOf()))
        assertEquals(true, MediaCandidate.evidence(206, "text/plain", "#EXTM3U".toByteArray()))
        assertEquals(true, MediaCandidate.evidence(200, null, "0000ftyp".toByteArray()))
        assertEquals(true, MediaCandidate.evidence(200, null, "<?xml?><MPD ".toByteArray()))
        assertNull(MediaCandidate.evidence(200, null, byteArrayOf()))
    }

    @Test fun secretsStayAtTheOriginAcrossRedirects() {
        val request = Request.Builder().url("https://media.invalid/stream")
            .header("Cookie", "private").header("Authorization", "secret").header("X-Test", "value")
            .header("Range", "bytes=1-").header("User-Agent", "test").build()
        val same = request.newBuilder().url("https://media.invalid/cdn").build()
        assertSame(same, RedirectHeaders.sanitize(request, same))
        for (to in listOf("https://other.invalid", "https://media.invalid:8080", "http://media.invalid")) {
            val safe = RedirectHeaders.sanitize(request, request.newBuilder().url(to).build())
            assertEquals("bytes=1-", safe.header("Range"))
            assertEquals("test", safe.header("User-Agent"))
            assertNull(safe.header("Cookie"))
            assertNull(safe.header("Authorization"))
            assertNull(safe.header("X-Test"))
        }
    }
}
