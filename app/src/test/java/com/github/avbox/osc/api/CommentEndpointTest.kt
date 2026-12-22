package com.github.avbox.osc.api

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class CommentEndpointTest {
    @Test fun skipsUnusedRoutesAndResolvesOnlyOncePerLookup() = runBlocking {
        var starts = 0
        val endpoint = CommentEndpoint { starts++; "local" }
        for (route in listOf(CommentRoute.DIRECT, CommentRoute.BUILTIN, CommentRoute.CUSTOM, CommentRoute.PLATFORM)) {
            assertNull(endpoint.forRoute(route, true, true))
        }
        assertNull(endpoint.forRoute(CommentRoute.LOCAL_PAGE, false, true))
        assertNull(endpoint.forRoute(CommentRoute.LOCAL_NAME, true, false))
        assertEquals(0, starts)
        assertEquals("local", endpoint.forRoute(CommentRoute.LOCAL_PAGE, true, true))
        assertEquals("local", endpoint.forRoute(CommentRoute.LOCAL_NAME, true, true))
        assertEquals(1, starts)
    }

    @Test fun aFailedLocalStartIsNotRepeatedByTheNextRoute() = runBlocking {
        var starts = 0
        val endpoint = CommentEndpoint { starts++; null }
        assertNull(endpoint.forRoute(CommentRoute.LOCAL_PAGE, true, true))
        assertNull(endpoint.forRoute(CommentRoute.LOCAL_NAME, true, true))
        assertEquals(1, starts)
    }
}
