package com.github.avbox.osc.ui.page

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.R
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.ComposeTestActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = TestApplication::class, qualifiers = "zh-rCN-w360dp-h800dp-port-mdpi")
class DockDestinationsTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()

    @Test fun allOneToFiveSlotOrdersRoundTripAndKeepTheirPageMapping() {
        assertEquals(6, DockItem.entries.size)
        assertEquals(901423, DockItem.defaults.encodeDock())
        assertEquals(DockItem.defaults.reversed(), DockItem.decode(932410))
        for (invalid in listOf(0, 9, 90202, 90475, 9123450, 12345, -912)) {
            assertEquals(DockItem.defaults, DockItem.decode(invalid))
        }
        var checked = 0
        fun verify(order: List<DockItem>) {
            checked++
            assertEquals(order, DockItem.decode(order.encodeDock()))
            for (page in AppTab.entries) {
                assertEquals(order.indexOfFirst { it.page == page }, order.activeSlot(page.ordinal))
            }
            val noLive = order.visibleDock(true)
            assertTrue(noLive.isNotEmpty() && DockItem.LIVE !in noLive)
            for (item in DockItem.entries) {
                val next = order.addDock(item)
                if (next != order) verify(next)
            }
        }
        DockItem.entries.forEach { verify(listOf(it)) }
        assertEquals(1236, checked)
    }

    @Test fun swapsExistingItemsReplacesMissingOnesAndKeepsLimits() {
        val original = DockItem.defaults
        assertEquals(original, original.addDock(DockItem.DRAMA))
        val swapped = original.assignDock(0, DockItem.MINE)
        assertEquals(DockItem.MINE, swapped.first())
        assertEquals(DockItem.HOME, swapped.last())
        val replaced = swapped.assignDock(2, DockItem.DRAMA)
        assertEquals(DockItem.DRAMA, replaced[2])
        assertTrue(DockItem.LIVE !in replaced)
        val reduced = replaced.removeDock(2)
        assertEquals(4, reduced.size)
        assertEquals(reduced, reduced.addDock(DockItem.HOME))
        assertEquals(DockItem.LIVE, reduced.addDock(DockItem.LIVE).last())
        val single = listOf(DockItem.DRAMA)
        assertEquals(single, single.removeDock(0))
    }

    @Test fun dramaAndLiveAreActionsAndSearchRecoversHiddenTabs() {
        val buttons = mutableStateOf(listOf(DockItem.DRAMA, DockItem.LIVE, DockItem.HOME, DockItem.RECORDS, DockItem.MINE))
        val calls = mutableListOf<String>()
        compose.setContent {
            HomeSurfaceNavigationBar(
                selectedPage = AppTab.BRANDS.ordinal,
                navLiveHidden = false,
                selectTab = { calls += "tab$it" },
                openLive = { calls += "live" },
                openSearch = { calls += "search" },
                openDrama = { calls += "drama" },
                openShortcuts = { calls += "shortcuts" },
                items = buttons.value,
            )
        }
        fun action(id: Int) = compose.onNodeWithContentDescription(compose.activity.getString(id))
            .assertIsDisplayed().assertHasClickAction()
        action(R.string.tab_mine).performTouchInput { click() }
        action(R.string.common_live).performTouchInput { click() }
        for (size in 5 downTo 1) {
            compose.runOnIdle { buttons.value = buttons.value.take(size) }
            action(R.string.short_play_title).performTouchInput { click() }
        }
        action(R.string.common_search).performTouchInput { longClick() }
        action(R.string.common_search).performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(listOf("tab3", "live") + List(5) { "drama" } + listOf("shortcuts", "search"), calls)
        }
    }

    @Test fun allShortcutsIncludeSettingsAndDrama() {
        val chosen = mutableListOf<DockItem>()
        compose.setContent { DockChoices(null) { chosen.add(it) } }
        for (item in DockItem.entries) {
            compose.onNodeWithText(compose.activity.getString(item.label)).assertHasClickAction().performClick()
        }
        compose.runOnIdle { assertEquals(DockItem.entries.toList(), chosen) }
    }
}
