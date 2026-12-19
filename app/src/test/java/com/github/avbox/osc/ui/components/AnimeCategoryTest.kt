package com.github.avbox.osc.ui.components

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimeCategoryTest {
    @Test fun failedCoverUsesAnotherTitleFromTheSameList() = runBlocking {
        val inputs = listOf(listOf("a", "a2"), listOf("bad", "bad2")) +
            listOf("b", "c", "d", "e", "unused").map { listOf(it) }
        val requested = mutableListOf<String>()
        val updates = mutableListOf<List<String>>()
        loadAnimeCovers(inputs, { url ->
            requested.add(url)
            yield()
            url.takeUnless { it in listOf("a", "bad", "bad2") }
        }) { updates.add(it.keys.toList()) }
        assertEquals(listOf("a2", "b", "c", "d", "e"), updates.last())
        assertEquals(listOf(1, 2, 3, 4, 5), updates.map { it.size })
        assertTrue("unused" !in requested)
    }

    @Test fun noSuccessDoesNotPublishAnUnrelatedPoster() = runBlocking {
        loadAnimeCovers<String>(listOf(listOf("unavailable")), { null }) {
            error("no decoded anime cover")
        }
    }
}
