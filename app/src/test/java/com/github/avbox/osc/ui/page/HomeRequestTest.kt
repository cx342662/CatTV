package com.github.avbox.osc.ui.page

import com.github.avbox.osc.bean.SourceBean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class HomeRequestTest {
    @Test fun recommendationsGetTheirOwnBudget() = runBlocking {
        val site = SourceBean().apply { type = 3; api = "test.py" }
        assertEquals(40_000L, homeWatchdogMillis(site))
        assertEquals(20_000L, recommendationWatchdogMillis(site))
        val done = CompletableDeferred<String>()
        HomeRequest(this).start({ done.complete("timeout") }, { arm ->
            arm(800)
            delay(540)
            arm(800)
            delay(340)
            "cards"
        }) { done.complete(it) }
        assertEquals("cards", done.await())
    }

    @Test fun lateSuccessAndFailureCannotReplaceANewerRequest() = runBlocking {
        val events = mutableListOf<String>()
        val request = HomeRequest(this)
        val pending = CompletableDeferred<Unit>()
        val started = mutableListOf<String>()
        val old = listOf("A-old", "B-error", "A-retry")
        for (site in old) {
            request.start({ events.add("timeout") }, { arm ->
                arm(500)
                started.add(site)
                withContext(NonCancellable) { pending.await() }
                if (site == "B-error") null else site
            }) { events.add(it ?: "stale failure") }
            yield()
        }
        assertEquals(old, started)
        request.start({ events.add("timeout") }, { "A-new" }) { events.add(it) }
        pending.complete(Unit)
        delay(30)
        assertEquals(listOf("A-new"), events)
    }

    @Test fun timeoutDoesNotAcceptLateResultOrCancelOtherPartitions() = runBlocking {
        val events = mutableListOf<String>()
        HomeRequest(this).start({ events.add("timeout") }, { arm ->
            arm(20)
            withContext(NonCancellable) { delay(100) }
            "late"
        }) { events.add(it) }
        HomeRequest(this).start({ events.add("wrong") }, { arm ->
            arm(500)
            delay(60)
            "other"
        }) { events.add(it) }
        delay(160)
        assertEquals(listOf("timeout", "other"), events)
    }
}
