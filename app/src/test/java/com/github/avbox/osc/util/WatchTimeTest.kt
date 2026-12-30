package com.github.avbox.osc.util

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class WatchTimeTest {
    @Test fun rollingWindowCountsElapsedPlaybackWhenPositionRepeatsOrMovesBack() {
        val clock = PlaybackClock()
        var recorded = 0L
        for (second in 0..1820) {
            recorded += clock.tick(1000L * second, 8000L + (second % 2) * 1000L, 1f, 1, liveWindow = true)
        }
        assertEquals(1820000L, recorded + clock.stop())
    }

    @Test fun rollingWindowExcludesStopsGapsAndContentTransitions() {
        val clock = PlaybackClock()
        clock.tick(0, 8000, 1f, 1, true)
        clock.tick(1000, 8000, 1f, 1, true)
        assertEquals(1000L, clock.stop())
        clock.tick(5000, 8000, 1f, 1, true)
        clock.tick(6000, 8000, 1f, 2, true)
        clock.tick(12000, 7000, 1f, 2, true)
        clock.tick(13000, 8000, 1f, 2, false)
        clock.tick(14000, 8000, 1f, 2, false)
        assertEquals(0L, clock.stop())
    }

    @Test fun clockCountsElapsedTimeExcludingBufferingSeeksAndEpisodeChanges() {
        val clock = PlaybackClock()
        for (second in 0..15) {
            assertEquals(if (second == 15) 15000L else 0L, clock.tick(second * 1000L, second * 2000L, 2f, 1))
        }
        clock.tick(16000, 30000, 2f, 1)
        clock.tick(17000, 100000, 2f, 1)
        clock.tick(18000, 101000, 1f, 1)
        clock.tick(19000, 102000, 1f, 2)
        clock.tick(40000, 103000, 1f, 2)
        assertEquals(1000, clock.stop())
        clock.tick(41000, 104000, 1f, 2)
        assertEquals(0, clock.stop())
    }

    @Test fun localMondayAndMonthBoundariesAndRetentionAreIndependent() {
        val day = LocalDate.of(2026, 3, 1)
        val d = day.toEpochDay()
        val raw = listOf(0, -1, -6, -7, -31, 1).joinToString(",") { (d + it).toString() + "=250" }
        val data = WatchTime.days(raw + ",ignored,bad=-100", day)
        assertEquals(4, data.size)
        assertEquals(WatchTotals(250, 750, 250), WatchTime.totals(data, day))
        assertEquals(WatchTotals(0, 0, 250), WatchTime.totals(data, day.plusDays(1)))
    }
}
