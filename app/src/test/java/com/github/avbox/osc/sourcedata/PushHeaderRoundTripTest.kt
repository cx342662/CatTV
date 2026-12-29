package com.github.avbox.osc.sourcedata

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class PushHeaderRoundTripTest {
    private val url = "https://media.invalid/video.mp4?part=1%2B2"

    @Test fun directAddressDoesNotChangeWhenNoHeadersAreSupplied() {
        assertEquals(url, PushUrlParser.withHeaders(url, JSONObject()))
    }

    @Test fun externalHeaderValuesSurviveEncodingAndReachPlayResult() {
        val headers = JSONObject().put("User-Agent", "CatTV Test")
            .put("X-Test", "x@abc+a%=value").put("Referer", "https://test.invalid/a?q=x%40a")
            .put("X-Bad", "a\r\nb")
        val raw = PushUrlParser.withHeaders(url, headers)
        val pushed = PushUrlParser.parsePushUrl(raw)
        val result = requireNotNull(PushUrlParser.createPushPlayResult(raw, pushed, null, null, null))
        assertEquals(url, result.getString("url"))
        assertEquals(0, result.getInt("parse"))
        val sent = result.getJSONObject("header")
        for (key in listOf("User-Agent", "X-Test", "Referer")) assertEquals(headers.getString(key), sent.getString(key))
        assertFalse(sent.has("X-Bad"))
    }
}
