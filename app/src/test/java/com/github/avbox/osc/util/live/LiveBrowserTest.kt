package com.github.avbox.osc.util.live

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = com.github.avbox.osc.testing.TestApplication::class)
class LiveBrowserTest {
    @Test fun channels() {
        val url = "webview://https://example.org/#/tvshow"
        val result = TxtSubscribe.parseToJsonArray("TV,#genre#\nA," + url + "#https://example.org/test.ts").toString()
        assertFalse(result.contains("webview://"))
        assertTrue(result.contains("test.ts"))
    }
}
