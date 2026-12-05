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
        assertFalse(failure.isFresh(1000 + 600000))
        assertFalse(success.isFresh(999))
    }
}
