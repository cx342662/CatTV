package com.github.avbox.osc.util

import org.junit.Assert.*
import org.junit.Test

class PlaybackLogSanitizerTest {
    @Test fun hidesEncodedPushHeaders() {
        val safe = PlaybackLogSanitizer.redact("https://test.invalid/video.mp4@Headers=%7B%22Cookie%22%3A%22private%22%7D@ done")
        assertFalse(safe.contains("private"))
        assertTrue(safe.contains("video.mp4"))
        assertTrue(safe.contains("done"))
    }

    @Test fun hidesQueryValuesAndUserInfo() {
        val text = PlaybackLogSanitizer.redact("https://user:pass@live.example/live/room.flv?wsSecret=abc&expires=123")
        assertFalse(text.contains("abc"))
        assertFalse(text.contains("pass"))
        assertFalse(text.contains("123"))
        assertTrue(text.contains("/live/room.flv"))
    }
    @Test fun hidesSignedPathsAndNonHttpUrls() {
        val safe = PlaybackLogSanitizer.redact("rtsp://one:two@test/token/private/live?foo " +
            "https://example.org/abc123abc123abc123abc123/file?bare-secret")
        listOf("one", "two", "private", "foo", "abc123", "bare-secret").forEach { assertFalse(safe.contains(it)) }
    }
    @Test fun hidesHeadersJsonAndStackMessages() {
        val text = PlaybackLogSanitizer.redact("Cookie: session=private; uid=hidden\nAuthorization: Bearer secret\n{\"token\":\"private-token\",\"parse\":0}")
        assertFalse(text.contains("private"))
        assertFalse(text.contains("hidden"))
        assertFalse(text.contains("Bearer"))
        assertTrue(text.contains("parse"))
    }
}
