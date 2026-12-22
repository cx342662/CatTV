package com.github.avbox.osc.api

import com.github.avbox.osc.player.SkipLookup
import com.github.avbox.osc.player.SkipSegmentKind
import com.github.avbox.osc.util.net.HttpException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class IntroDbApiTest {
    @Test fun nullIntroStartAndNullCreditsEndUseMediaBoundaries() {
        val body = """{"type":"tv","intro":[{"start_ms":null,"end_ms":60000}],"credits":[{"start_ms":1740000,"end_ms":null}]}"""
        val segments = IntroDbApi.parse(body, "tv", 1800000)
        assertEquals(2, segments.size)
        assertEquals(0L, segments.first().startMs)
        assertEquals(1800000L, segments.last().endMs)
        assertEquals(SkipSegmentKind.OUTRO, segments.last().kind)
    }
    @Test fun rejectsMovieTvMismatch() {
        assertTrue(IntroDbApi.parse("""{"type":"movie","intro":[{"start_ms":0,"end_ms":5000}]}""", "tv", 100000).isEmpty())
    }
    @Test fun invalidEntriesDoNotBecomeValidSkipTargets() {
        val body = """{"type":"tv","intro":[{}, {"start_ms":10,"end_ms":9}, {"start_ms":-1,"end_ms":100}],"credits":[{"start_ms":null,"end_ms":null}]}"""
        assertTrue(IntroDbApi.parse(body, "tv", 100000).isEmpty())
    }
    @Test fun overlappingCreditsAreNotAutomaticallyMergedAcrossScenes() {
        val body = """{"type":"movie","credits":[{"start_ms":80000,"end_ms":95000},{"start_ms":90000,"end_ms":100000}]}"""
        assertTrue(IntroDbApi.parse(body, "movie", 100000).isEmpty())
    }

    @Test fun fetchedEpisodeIncludesNumberAndBothSegments() = runBlocking {
        val response = IntroDbApi.lookup(1396, "tv", 3_481_000, 1, 1) { url ->
            assertTrue(url.contains("tmdb_id=1396&duration_ms=3481000&season=1&episode=1"))
            """{"type":"tv","season":1,"episode":1,"intro":[{"start_ms":228643,"end_ms":246648}],"credits":[{"start_ms":3433060,"end_ms":null}]}"""
        }
        val segments = (response as SkipLookup.Found).segments
        assertEquals(listOf(228643L, 3433060L), segments.map { it.startMs })
        assertEquals(3_481_000L, segments.last().endMs)
    }

    @Test fun distinguishesUnmatchedUnavailableAndUnlisted() = runBlocking {
        assertEquals(SkipLookup.Unmatched, IntroDbApi.lookup(1, "tv", 10000) { error("Missing season") })
        assertEquals(SkipLookup.NoData, IntroDbApi.lookup(1, "movie", 10000) { throw HttpException(404) })
        assertEquals(SkipLookup.NoData, IntroDbApi.lookup(1, "movie", 10000) { """{"type":"movie"}""" })
        assertEquals(SkipLookup.Failed, IntroDbApi.lookup(1, "movie", 10000) { "Not JSON" })
        assertEquals(SkipLookup.Failed, IntroDbApi.lookup(1, "movie", 10000) { throw HttpException(429) })
    }

    @Test fun transientFailureRetriesOnceAndCancellationDoesNotRetry() = runBlocking {
        var attempts = 0
        val result = IntroDbApi.lookup(1, "movie", 100_000) {
            if (++attempts == 1) throw java.io.EOFException()
            """{"type":"movie","intro":[{"end_ms":5000}]}"""
        }
        assertTrue(result is SkipLookup.Found)
        assertEquals(2, attempts)
        try {
            IntroDbApi.lookup(1, "movie", 100_000) { attempts++; throw CancellationException() }
            fail("Expected cancellation")
        } catch (_: CancellationException) {
            assertEquals(3, attempts)
        }
    }
}
