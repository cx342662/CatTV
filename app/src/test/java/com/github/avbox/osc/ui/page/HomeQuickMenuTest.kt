package com.github.avbox.osc.ui.page

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.R
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.ComposeTestActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h760dp-xhdpi", application = TestApplication::class)
class HomeQuickMenuTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()

    @Test fun compactRootExposesShortcutsAndThreeGroups() {
        var drama = 0
        var edit = 0
        val pages = mutableListOf<HomeMenuPage>()
        compose.setContent {
            MaterialTheme {
                Column(Modifier.width(252.dp)) {
                    HomeMenuRoot({ drama++ }, { edit++ }) { pages.add(it) }
                }
            }
        }
        compose.onAllNodes(hasClickAction()).assertCountEquals(5)
        compose.onAllNodesWithText(compose.activity.getString(R.string.quick_columns)).assertCountEquals(0)
        compose.onNodeWithText(compose.activity.getString(R.string.short_play_drawer_title)).performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.discovery_edit_layout)).performClick()
        val groups = listOf(HomeMenuPage.Display, HomeMenuPage.Posters, HomeMenuPage.Carousel)
        groups.forEach { group -> compose.onNodeWithText(compose.activity.getString(group.title)).performClick() }
        compose.runOnIdle {
            assertEquals(1, drama)
            assertEquals(1, edit)
            assertEquals(groups, pages)
        }
    }

    @Test fun layoutShortcutIsOptionalAndEachSelectionReturnsToItsGroup() {
        compose.setContent {
            MaterialTheme {
                Column(Modifier.width(252.dp)) { HomeMenuRoot({}, null) {} }
            }
        }
        compose.onAllNodes(hasClickAction()).assertCountEquals(4)
        compose.onAllNodesWithText(compose.activity.getString(R.string.discovery_edit_layout)).assertCountEquals(0)
        assertEquals(HomeMenuPage.Display, HomeMenuPage.Ratings.parent)
        assertEquals(HomeMenuPage.Posters, HomeMenuPage.Columns.parent)
        assertEquals(HomeMenuPage.Posters, HomeMenuPage.Style.parent)
        assertEquals(HomeMenuPage.Carousel, HomeMenuPage.List.parent)
        assertEquals(HomeMenuPage.Carousel, HomeMenuPage.Count.parent)
        assertNull(HomeMenuPage.Display.parent)
        assertNull(HomeMenuPage.Posters.parent)
        assertNull(HomeMenuPage.Carousel.parent)
    }
}
