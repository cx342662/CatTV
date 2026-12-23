package com.github.avbox.osc.player

import org.junit.Assert.assertEquals
import org.junit.Test

class MpvSubtitleOutputTest {
    @Test fun textOnlyReplacesNativeOutputWhileAttachedAndActive() {
        val visibility = mutableListOf<Boolean>()
        val events = mutableListOf<String>()
        val screen = MpvSubtitleOutput { visibility += it }
        val old: (String) -> Unit = { events += it }
        screen.attach(old, "")
        screen.update("one")
        screen.update("two")
        screen.update("")
        screen.hide()
        screen.update("ignored")
        screen.attach({ events += it }, "new")
        screen.detach(old)
        screen.update("still attached")
        screen.reset()
        screen.update("stale")
        assertEquals(listOf("", "one", "two", "", "new", "still attached"), events)
        assertEquals(listOf(false, true, false, true), visibility)
    }
}
