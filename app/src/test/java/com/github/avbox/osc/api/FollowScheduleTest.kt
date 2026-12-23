package com.github.avbox.osc.api

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class FollowScheduleTest {
    @Test fun weekdaysFromStationNotes() {
        assertEquals(setOf(0, 2, 4), FollowSchedule.fromText("每周一、三、五更新"))
        assertEquals(setOf(4, 5, 6, 0), FollowSchedule.fromText("周五至周一播出"))
        assertEquals((0..6).toSet(), FollowSchedule.fromText("每天更新两集"))
        assertEquals(emptySet<Int>(), FollowSchedule.fromText("更新至第24集"))
    }

    @Test fun datesPreferUpcomingAndIgnoreStaleSeasons() {
        val today = LocalDate.of(2026, 12, 23)
        fun days(vararg offsets: Long) = FollowSchedule.fromDates(offsets.map { today.plusDays(it).toString() }, today)
        assertEquals(setOf(2, 5), days(0, 3, 7, 8))
        assertEquals(setOf(1), days(-8, -1))
        assertEquals(emptySet<Int>(), days(-21, -14))
        assertEquals(emptySet<Int>(), days(-1, -1))
    }
}
