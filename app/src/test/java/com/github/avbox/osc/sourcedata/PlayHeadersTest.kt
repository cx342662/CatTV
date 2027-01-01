package com.github.avbox.osc.sourcedata

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PlayHeadersTest {
    @Test fun scriptBooleansAndHeaderPairs() {
        val result = normalizeScriptFlags(JSONObject().put("parse", false).put("jx"," True ")
            .put("url"," https://example.org/file?sig=a%2Bb ")
            .put("headers","""[["ua","mobile"],["Referer","https://example.org/"],["X-Bad","a\r\nb"],["x",{}]]"""))
        assertEquals(0,result.getInt("parse"))
        assertEquals(1,result.getInt("jx"))
        assertEquals("https://example.org/file?sig=a%2Bb",result.getString("url"))
        assertEquals(mapOf("User-Agent" to "mobile","Referer" to "https://example.org/"),
            SourceHelper.extractPlayHeaders(result))
        assertEquals(false,normalizeScriptFlags(JSONObject()).has("parse"))
    }

    @Test fun shorthandFieldsAreUsedButOtherMetadataIsNotSent() {
        val response = JSONObject().put("ua", " Player ")
            .put("referrer", "https://video.example/")
            .put("Origin", "https://video.example")
            .put("parse", 0).put("url", "https://video.example/test.m3u8")
        assertEquals(
            mapOf("User-Agent" to "Player", "Referer" to "https://video.example/", "Origin" to "https://video.example"),
            SourceHelper.extractPlayHeaders(response),
        )
    }

    @Test fun mediaHeadersOverrideSiteAndParserDefaultsWithoutCasingDuplicates() {
        val defaults = mapOf("USER-AGENT" to "site", "referer" to "https://site.example/", "X-Media" to "site")
        val response = JSONObject().put("ua", "top")
            .put("header", JSONObject().put("User-Agent", "parser").put("X-media", "parser").toString())
            .put("headers", JSONObject().put("user-agent", "media").put("Referer", "https://media.example/"))
        val headers = SourceHelper.resolvePlayHeaders(response, defaults)
        assertEquals(
            mapOf("User-Agent" to "media", "Referer" to "https://media.example/", "X-media" to "parser"),
            headers,
        )
    }

    @Test fun invalidHeadersDoNotOverrideValidDefaultsOrPropagateToThePlayer() {
        val response = JSONObject().put("header", JSONObject().put("User-Agent", JSONObject.NULL)
            .put("Referer", "a\r\nb").put("Bad:Key", "value").put("Cookie", ""))
        assertNull(SourceHelper.extractPlayHeaders(response))
        assertEquals(mapOf("User-Agent" to "site"), SourceHelper.resolvePlayHeaders(response, mapOf("ua" to "site")))
    }
}
