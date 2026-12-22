package com.github.avbox.osc.util

import com.github.avbox.osc.bean.SourceProbeResult
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SourceProbeTest {
    @Test fun recentlyLoadedChecksumCanReplaceAnOlderFailureWithoutOverridingRetests() {
        val url = "https://example.org/index.js.md5"
        val failure = SourceProbeResult(0, 0, false, 1000)
        SourceProbe.recordChecksumLoad(url, 527L, 2000L)
        val measured = requireNotNull(SourceProbe.recentChecksum(url, failure, 2500L))
        assertEquals(SourceProbeResult(527L, -1, true, 2000L, "CAT"), measured)
        assertNull(SourceProbe.recentChecksum(url, failure.copy(measuredAt = 2400), 2500L))
        assertNull(SourceProbe.recentChecksum(url + "?other", null, 2500L))
        assertNull(SourceProbe.recentChecksum(url, null, 302000L))
        assertNull(SourceProbe.recentChecksum(url, null, 1999L))
    }

    @Test fun sourceIconsPreferDeclaredFieldsAndResolveRelativeReferences() {
        val base = "https://example.org/catalog/config.json;pk;ignored"
        val logo = """{"logo":"../cover.png","sites":[{"icon":"https://other.example/first.png"}]}"""
        assertEquals(1 to "https://example.org/cover.png", SourceProbe.sourceInfo(logo, base))
        val avatar = """{"avatar":"//static.example/logo.jpg","sites":[]}"""
        assertEquals("https://static.example/logo.jpg", SourceIcon.cached(base, avatar))
        val site = """{"sites":[{"icon":"./show.png"}]}"""
        assertEquals("https://example.org/catalog/show.png", SourceIcon.cached(base, site))
        val mixed = """{"sites":[{"icon":"one.png"},{"icon":"two.png"}]}"""
        assertEquals("", SourceIcon.cached(base, mixed))
        assertEquals("https://example.org/a.png",
            SourceIcon.cached(base, """{"video":{"avatar":"/a.png","sites":[]}}"""))
    }

    @Test fun invalidImagesDoNotBreakRecognitionOrReadLocalFiles() {
        val base = "https://example.org/index.json"
        for (url in listOf("content://provider/a", "file:///a.png", "ftp://example.org/i.png",
            "https://user@example.org/a", "null", "data:image/png;base64,hello", "")) {
            assertEquals("", SourceIcon.resolve(base, url))
        }
        assertEquals(2 to "", SourceProbe.sourceInfo("""{"avatar":{},"logo":null,"lives":[{},{}]}""", base))
        assertEquals("", SourceIcon.resolve("clan://localhost/config", "a.png"))
    }

    @Test fun countsVodAndLiveConfigurations() {
        assertEquals(2, SourceProbe.countSites("{\"sites\":[{},{}]}"))
        assertEquals(1, SourceProbe.countSites("{\"lives\":[{}]}"))
    }
    @Test fun rejectsErrorPageAndUnrelatedJson() {
        for (text in listOf("<html>error</html>", "{\"error\":\"denied\"}")) {
            assertTrue(runCatching { SourceProbe.countSites(text) }.isFailure)
        }
    }
    @Test fun cacheExpiresAndRejectsClockRollback() {
        val success = SourceProbeResult(10, 2, true, 1000)
        val failure = success.copy(success = false)
        assertTrue(success.isFresh(1000 + 86399999))
        assertFalse(success.isFresh(1000 + 86400000))
        assertTrue(failure.isFresh(1000 + 599999))
        assertTrue(failure.isFresh(1000 + 29999, checksumSource = true))
        assertFalse(failure.isFresh(1000 + 30000, checksumSource = true))
        assertFalse(failure.isFresh(1000 + 600000))
        assertFalse(success.isFresh(999))
    }
}
