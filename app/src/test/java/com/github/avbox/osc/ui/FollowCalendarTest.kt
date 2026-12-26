package com.github.avbox.osc.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.R
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.bean.TmdbEpisode
import com.github.avbox.osc.data.VodFollow
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.page.*
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = TestApplication::class)
class FollowCalendarTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()
    private val day = LocalDate.of(2024, 2, 29)
    private val entry = FollowEntry(VodFollow().apply { id = 8; updateDays = "0,3,8"; updateHour = 9 }, null, setOf(3))
    private fun ep(n: Int, date: String?) = TmdbEpisode("", "", 2, n, airDate = date)

    @Test fun rejectConflictsAndMissingDates() {
        val rows = listOf(ep(1, null), ep(2,"2024-02-30"), ep(3,"2024-02-28"), ep(3,"2024-02-29"))
        assertTrue(datedEpisodes(entry, 90, rows).isEmpty())
    }

    @Test fun simultaneousEpisodesKeepSeparateMarks() {
        val rows = datedEpisodes(entry, 90, listOf(1,1,2).map { ep(it,day.toString()) })
        assertEquals(2, rows.size)
        assertNotEquals(rows.first().key, rows.last().key)
        assertTrue(rows.all { it.date == day && !it.watched })
    }

    @Test fun remindersStayInCurrentWeek() {
        val rows = weeklyReminders(listOf(entry), LocalDate.of(2025,1,1))
        assertEquals(listOf("2024-12-30","2025-01-02"), rows.map { it.date.toString() })
        assertEquals(listOf(false,true), rows.map { it.watched })
        assertTrue(rows.all { it.key == null && it.ref == "09:00" })
    }

    private fun selectDate() {
        var selected = day
        compose.setContent { DeskMonth(day, day, emptyList(), weeklyReminders(listOf(entry), day)) { selected = it } }
        compose.onNodeWithText("28").performClick()
        assertEquals(day.minusDays(1),selected)
        compose.onNodeWithText("›").performClick()
        assertEquals(day.plusMonths(1),selected)
    }

    private fun emptyCalendar() {
        var closed = false
        compose.setContent { FollowCalendar({}, emptyList(), 0.dp, 0.dp, { closed = true }, {}) }
        compose.onNodeWithText(compose.activity.getString(R.string.desk_list)).performClick()
        assertTrue(closed)
        compose.onNodeWithText(java.time.YearMonth.now().toString()).assertIsDisplayed()
    }

    @Test fun emptyPhone() = emptyCalendar()
    @Test @Config(qualifiers = "sw800dp-w1200dp-h800dp-land") fun emptyTablet() = emptyCalendar()

    @Test fun phoneMonth() = selectDate()
    @Test @Config(qualifiers = "sw800dp-w1200dp-h800dp-land") fun tabletMonth() = selectDate()
}