package com.github.avbox.osc.bean

import com.github.avbox.osc.ui.page.homeWatchdogMillis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SourcePlayTimeoutTest {
    private fun site(endpoint: String?, kind: Int = 3) = SourceBean().apply {
        api = endpoint
        type = kind
    }

    @Test
    fun pythonExtendsMetadataAndPlayUrlDeadlinesButKeepsFallbackShort() {
        for (endpoint in listOf("sample.py", "https://example.test/source.py?v=2")) {
            val source = site(endpoint)
            assertEquals(45, source.playUrlTimeoutSeconds())
            assertEquals(35, source.metadataTimeoutSeconds())
            assertEquals(35_000L, source.detailTimeoutMillis(false))
            assertEquals(6_000L, source.detailTimeoutMillis(true))
            assertEquals(15, source.playTimeoutSeconds())
        }
    }

    @Test
    fun explicitTimeoutTakesPrecedenceAndKeepsBounds() {
        val source = site("sample.py")
        for ((requested, effective) in listOf(1 to 5, 12 to 12, 55 to 55, 90 to 60)) {
            source.timeout = requested
            assertEquals(effective, source.playUrlTimeoutSeconds())
            assertEquals(effective, source.metadataTimeoutSeconds())
            assertEquals(effective * 1000L, source.detailTimeoutMillis(false))
            assertEquals(6_000L, source.detailTimeoutMillis(true))
            assertEquals(effective, source.playTimeoutSeconds())
        }
    }

    @Test
    fun pythonHomeWatchdogWaitsForResultWithinConfiguredLimit() {
        val source = site("test.py")
        assertEquals(40_000L, homeWatchdogMillis(source))
        source.timeout = 80
        assertEquals(65_000L, homeWatchdogMillis(source))
        source.timeout = 8
        assertEquals(20_000L, homeWatchdogMillis(source))
        assertEquals(20_000L, homeWatchdogMillis(null))
        assertEquals(20_000L, homeWatchdogMillis(site("test.js")))
    }

    @Test
    fun otherRuntimesKeepTheirExistingDeadline() {
        val sources = listOf(
            site(null), site("csp_Sample"), site("cattv-node://sample.py"),
            site("sample.js?ext=other.py"), site("sample.py.js"), site("sample.py", 4),
        )
        for (source in sources) {
            assertFalse(source.isPythonSpider())
            assertEquals(15, source.metadataTimeoutSeconds())
            assertEquals(15_000L, source.detailTimeoutMillis(false))
            assertEquals(15, source.playUrlTimeoutSeconds())
        }
    }
}
