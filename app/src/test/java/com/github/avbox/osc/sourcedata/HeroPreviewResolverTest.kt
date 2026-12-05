package com.github.avbox.osc.sourcedata

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class HeroPreviewResolverTest {
    private val resolver = HeroPreviewResolver()

    @Test fun rejectsWebParsingAndUnsafeUrls() {
        assertNull(resolver.decode(JSONObject().put("parse", 1).put("url", "https://example.com/watch")))
        assertNull(resolver.decode(JSONObject().put("parse", 0).put("url", "javascript:alert(1)")))
        assertNull(resolver.decode(JSONObject().put("parse", 0).put("url", "https://example.com/a\n.m3u8")))
        assertNull(resolver.decode(JSONObject().put("parse", 0).put("jx", 1).put("url", "https://example.com/watch")))
    }

    @Test fun preservesRequiredHeadersAndDropsInvalidValues() {
        val headers = JSONObject().put("Referer", "https://example.com/").put("User-Agent", "CatTV")
            .put("Bad:Name", "x").put("X-Test", "a\r\nb")
        val preview = resolver.decode(JSONObject().put("parse", 0).put("url", "https://example.com/video.m3u8").put("header", headers))
        assertNotNull(preview)
        assertEquals(mapOf("Referer" to "https://example.com/", "User-Agent" to "CatTV"), preview?.headers)
    }

    @Test fun acceptsDirectVideoDespiteParserFlag() {
        assertNotNull(resolver.decode(JSONObject().put("parse", 1).put("url", "https://example.com/a.m3u8?token=x")))
        assertNotNull(resolver.decode(JSONObject().put("parse", 1).put("url", "https://example.com/a.mp4")))
    }

    @Test fun acceptsStringEncodedHeaders() {
        val preview = resolver.decode(JSONObject().put("parse", 0).put("url", "https://example.com/a.mp4")
            .put("header", JSONObject().put("Referer", "https://example.com/").toString()))
        assertEquals("https://example.com/", preview?.headers?.get("Referer"))
    }
}
