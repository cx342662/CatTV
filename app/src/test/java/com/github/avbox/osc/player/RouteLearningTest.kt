package com.github.avbox.osc.player

import com.github.avbox.osc.player.engine.AdaptiveBufferProfile
import com.github.avbox.osc.util.parser.ParserHealth
import org.junit.Assert.*
import org.junit.Test

class RouteLearningTest {
    @Test fun scoresRespectSuccessLatencyAndDeviceFailure() {
        val empty = LineRecord(0,0,0,0,false)
        val fast = empty.add(true,700,false,1)
        val slow = empty.add(true,4200,false,1)
        assertTrue(fast.score() > slow.score())
        assertTrue(slow.score() > empty.score())
        assertTrue(fast.add(false,0,true,2).score() < empty.score())
        assertTrue(fast.add(false,0,true,2).add(true,500,false,3).score() > 0)
        assertEquals(setOf("a"),RouteLearning.read("a,1,0,500,610000000,0\nb,1,0,500,1,0\nbroken",610000001).keys)
    }

    @Test fun memoryAndParserFallback() {
        assertTrue(AdaptiveBufferProfile.tightMemory(121000000,100000000))
        assertFalse(AdaptiveBufferProfile.tightMemory(900000000,100000000))
        val health = ParserHealth { 200L }
        assertEquals(320L,health.fallbackDelay(1,false))
        health.finish(1,1000,ParserHealth.Failure.HTTP)
        assertEquals(200L,health.fallbackDelay(1,false))
        health.finish(1,1000,ParserHealth.Failure.TIMEOUT)
        assertEquals(120L,health.fallbackDelay(1,false))
        assertTrue(health.fallbackDelay(1,true) >= 300L)
    }

    @Test fun reportIsBoundedAndOnlyIncludesAllowedFields() {
        repeat(16) { PlaybackReport.event(PlaybackReport.Stage.PLAYER,100,9999) }
        val rows=PlaybackReport.text().lines()
        assertEquals(12,rows.size)
        assertTrue(rows.all { it == "PLAYER  100 ms  HTTP -  自动" })
    }
}
