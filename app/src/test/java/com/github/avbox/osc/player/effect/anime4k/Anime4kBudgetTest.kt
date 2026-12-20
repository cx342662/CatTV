package com.github.avbox.osc.player.effect.anime4k

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Anime4kBudgetTest {
    private fun pass(width: Int, height: Int, output: Boolean = false, reused: Boolean = false): Anime4kPassIo {
        val shader = Anime4kPass("test", emptyList(), "MAIN", emptyList(), emptyList(), 4, emptyList(), "")
        val frame = Anime4kPlannedPass(shader, width, height, output, emptyList())
        return Anime4kPassIo(frame, emptyList(), if (output) -1 else 0, !output && !reused)
    }

    @Test fun countsAllOutputTexturesAndOnlyNewIntermediates() {
        val budget = Anime4kBudget(512, lowRam = true, maxTextureSize = 4096)
        val plan = listOf(pass(2048, 1024), pass(2048, 1024, reused = true), pass(2048, 1024, output = true))
        assertTrue(budget.fits(plan))
        assertFalse(budget.fits(listOf(pass(1, 1)) + plan))
        assertTrue(Anime4kBudget(256, false, 4096).fits(listOf(pass(1, 1)) + plan))
    }

    @Test fun rejectsOversizeInvalidAndOverflowingTextures() {
        val budget = Anime4kBudget(512, false, 2048)
        assertFalse(budget.fits(emptyList()))
        assertFalse(budget.fits(listOf(pass(0, 160))))
        assertFalse(budget.fits(listOf(pass(400, 2049))))
        assertFalse(budget.fits(listOf(pass(2049, 400))))
        assertFalse(Anime4kBudget(512, false, Int.MAX_VALUE).fits(listOf(pass(Int.MAX_VALUE, Int.MAX_VALUE))))
    }

    @Test fun triesOneUpscaleBeforeBypassingAndDoesNotAddExtraPasses() {
        val budget = Anime4kBudget(128, false, 4096)
        fun plan(count: Int) = listOf(pass(640 shl count, 360 shl count, output = true))
        assertEquals(1, budget.select(2, ::plan)?.first)
        assertEquals(0, budget.select(0, ::plan)?.first)
        assertEquals(2, Anime4kBudget(512, false, 4096).select(2, ::plan)?.first)
        assertNull(budget.select(1) { listOf(pass(3840, 2160, output = true)) })
    }
}
