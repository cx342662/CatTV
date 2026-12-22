package com.github.avbox.osc.api

import org.junit.Assert.*
import org.junit.Test

class AutomaticCommentsTest {
    @Test fun rejectedFeedsAreNeverSelectedTwice() {
        val attempted = mutableSetOf<CommentRoute>()
        repeat(6) {
            val remaining = commentRoutes(0, local = true, remote = true, custom = true, tried = attempted)
            assertTrue(attempted.add(remaining.first()))
        }
        assertTrue(commentRoutes(0, true, true, true, attempted).isEmpty())
    }

    @Test fun fallbackRespectsDisabledRemoteUnavailableLocalAndDuplicateEndpoint() {
        for (priority in 0..2) {
            assertEquals(listOf(CommentRoute.LOCAL_PAGE, CommentRoute.LOCAL_NAME),
                commentRoutes(priority, true, false, true, emptySet()))
            assertTrue(commentRoutes(priority, false, false, true, emptySet()).isEmpty())
            val onlyRemote = commentRoutes(priority, false, true, false, emptySet())
            assertEquals(setOf(CommentRoute.BUILTIN, CommentRoute.PLATFORM, CommentRoute.DIRECT), onlyRemote.toSet())
        }
        assertEquals(CommentRoute.CUSTOM, commentRoutes(1, true, true, true, emptySet()).first())
        assertEquals(CommentRoute.LOCAL_NAME, commentRoutes(2, true, true, true, setOf(CommentRoute.LOCAL_PAGE)).first())
    }

    @Test fun perEpisodeSummaryComesFromTheSameRecordAsTheThumbnail() {
        val data = TmdbApi.parseSeasonEpisodes("""{"season_number":3,"episodes":[
            {"episode_number":12,"name":"Twelve","overview":"Synopsis","still_path":"/12.png"},
            {"episode_number":11,"name":"Eleven","still_path":"/11.png"}]}""")
        assertEquals(2, data.size)
        assertNull(data.first().overview)
        assertEquals("Synopsis", data.last().overview)
        assertEquals("/12.png", data.last().stillPath)
    }

    @Test fun matchIsScopedPerSourceIdAndYear() {
        val key = TmdbPoster.bindingKey("one", "7", "Example", 2025)
        assertNotEquals(key, TmdbPoster.bindingKey("two", "7", "Example", 2025))
        assertNotEquals(key, TmdbPoster.bindingKey("one", "8", "Example", 2025))
        assertNotEquals(key, TmdbPoster.bindingKey("one", "7", "Example", 2024))
    }
}
