package com.github.avbox.osc.player

import org.junit.Assert.*
import org.junit.Test

class QueuedEpisodeTest {
    private val next = QueuedEpisode("site/line/2", "https://example.org/2", mapOf("Referer" to "a"), 1000)

    @Test fun acceptsExactTarget() {
        assertTrue(next.matches(next.key, next.url, next.headers))
        assertTrue(next.copy(headers = emptyMap()).matches(next.key, next.url, null))
    }

    @Test fun rejectsWrongEpisodeOrLine() {
        assertFalse(next.matches("site/line/3", next.url, next.headers))
        assertFalse(next.matches("site/backup/2", next.url, next.headers))
        assertFalse(next.matches(null, next.url, next.headers))
    }

    @Test fun rejectsChangedStreamOrHeaders() {
        assertFalse(next.matches(next.key, next.url + "?new", next.headers))
        assertFalse(next.matches(next.key, next.url, null))
        assertFalse(next.matches(next.key, next.url, mapOf("Referer" to "b")))
    }
}