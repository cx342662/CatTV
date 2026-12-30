package com.github.avbox.osc.ui.page

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, manifest = Config.NONE, sdk = [35])
class BulletinTest {
    @Test fun refreshWhileVisibleAndOnResume() {
        assertTrue(shouldFetchEvents(100, 0, false, false))
        assertFalse(shouldFetchEvents(129, 100, false, false))
        assertTrue(shouldFetchEvents(130, 100, false, false))
        assertTrue(shouldFetchEvents(101, 100, false, true))
        assertFalse(shouldFetchEvents(101, 100, true, true))
    }

    @Test fun newNoticeDoesNotInheritMute() {
        val notice = decodeBulletins("""{"items":[{"id":"a","title":"A","end":9999999999}]}""", 257).single()
        val app = ApplicationProvider.getApplicationContext<Application>()
        val model = EventViewModel(app)
        model.options(true, true, today = true, item = notice)
        val next = EventViewModel(app)
        val updated = notice.copy(title = "B")
        val items = listOf(notice, updated)
        assertEquals(listOf(updated), next.visibleNotices(items))
        next.options(true, true)
        assertEquals(2, next.visibleNotices(items).size)
    }

    @Test fun sameSiteSurvivesBackgroundRefresh() {
        val old = com.github.avbox.osc.bean.SourceBean().apply { key = "a"; api = "x" }
        val next = com.github.avbox.osc.bean.SourceBean().apply { key = "a"; api = "x"; name = "New" }
        assertTrue(sameHomeSource(old, next))
        next.key = "b"
        assertFalse(sameHomeSource(old, next))
    }

    @Test fun schedulingAndTargeting() {
        val data = """{"items":[{"id":"a","title":"A","start":5,"end":9,"maxCode":253},
            {"id":"b","title":"B","priority":8,"end":9,"minCode":253,"seconds":1,"image":"file:///data"}]}"""
        val list = decodeBulletins(data, 253)
        assertEquals(listOf("b", "a"), list.map { it.id })
        assertNull(list.first().image)
        assertEquals(3, list.first().seconds)
        assertFalse(list.last().live(4))
        assertTrue(list.last().live(5))
        assertFalse(list.last().live(9))
        assertEquals("a", decodeBulletins(data, 252).single().id)
        assertEquals("b", decodeBulletins(data, 254).single().id)
        assertTrue(runCatching { decodeBulletins(data.replace(":9,", ":2,"), 253) }.isFailure)
    }

    @Test fun fireworksFollowPriorityAndReturnToPreviousEffectAtExpiry() {
        val notices = decodeBulletins("""{"items":[
            {"id":"normal","title":"A","end":70,"effect":"snow"},
            {"id":"show","title":"B","start":10,"end":50,"effect":"fireworks","priority":8},
            {"id":"future","title":"C","end":90,"effect":"unknown","priority":20}
        ]}""", 300)
        fun effect(at: Long) = notices.filter { it.live(at) }.holidayEffect()
        assertEquals("snow", effect(9))
        assertEquals("fireworks", effect(10))
        assertEquals("snow", effect(50))
        assertNull(effect(70))
    }

    @Test fun temporaryMuteAndEffectsPersistIndependently() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val model = EventViewModel(app)
        model.options(true, true, today = true)
        model.options(true, false, keepMute = true)
        val next = EventViewModel(app)
        assertFalse(next.display)
        assertFalse(next.enabled)
        next.options(true, false)
        assertTrue(next.display)
    }
}
