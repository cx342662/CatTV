package com.github.avbox.osc.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.TmdbEpisode
import com.github.avbox.osc.bean.TmdbSearchHit
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.testing.TestApplication
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = TestApplication::class, qualifiers = "w1200dp-h800dp-land-mdpi")
class TabletDetailTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()

    private val movie = TmdbSearchHit(82, "movie", "Film", "Film", 2023, "")
    private val tv = TmdbSearchHit(82, "tv", "Series", "Series", 2025, "")
    private fun label(id: Int) = compose.activity.getString(id)

    @Test fun tabletAndPhoneUseTheSameMatchingDialogAndChooseByTypeAsWellAsId() {
        val queries = mutableListOf<String>()
        var choice: TmdbSearchHit? = null
        var closed = false
        compose.setContent {
            MaterialTheme {
                TitleMatchDialogContent("ref", "wrong", 2025, null, true,
                    { q -> queries.add(q); if (q == "right") listOf(movie, tv) else emptyList() },
                    { choice = it }, { closed = true })
            }
        }
        compose.onNodeWithText(label(R.string.tablet_match_no_result)).assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextReplacement("right")
        compose.onNodeWithText(label(R.string.tablet_match_find)).performClick()
        compose.onNodeWithText("Film").assertIsDisplayed()
        compose.onNodeWithText(label(R.string.tablet_match_confirm)).assertIsNotEnabled()
        compose.onNodeWithText("Series").assertIsDisplayed().performClick().assertIsSelected()
        compose.onNodeWithText("Film").assertIsNotSelected()
        assertNull(choice)
        assertFalse(closed)
        compose.onNodeWithText(label(R.string.tablet_match_confirm)).assertIsEnabled().performClick()
        compose.mainClock.advanceTimeBy(800)
        compose.runOnIdle {
            assertEquals(listOf("wrong", "right"), queries)
            assertEquals(tv, choice)
            assertTrue(closed)
        }
    }

    @Test @Config(qualifiers = "w360dp-h740dp-port-mdpi")
    fun phoneCanResetAnOldMatchEvenWhenTmdbIsDisabled() {
        var cleared = false
        compose.setContent {
            MaterialTheme {
                TitleMatchDialogContent("ref", "Film", 2025, movie, false,
                    { error("disabled") }, { cleared = it == null }, {})
            }
        }
        compose.onNodeWithText(label(R.string.tablet_match_no_key)).assertIsDisplayed()
        compose.onNodeWithText(label(R.string.tablet_match_auto)).assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(800)
        assertTrue(cleared)
    }

    @Test fun afterConfigurationTheSameTitleIsResubmittedAndErrorsCanBeRetried() {
        var attempts = 0
        val enabled = androidx.compose.runtime.mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                TitleMatchDialogContent("ref", "Film", 2023, null, enabled.value,
                    { if (++attempts == 1) throw java.io.IOException("offline") else listOf(movie) }, {}, {})
            }
        }
        compose.onNodeWithText(label(R.string.tablet_match_setup)).assertIsDisplayed()
        compose.runOnIdle { enabled.value = true }
        compose.onNodeWithText(label(R.string.tablet_match_failed)).assertIsDisplayed()
        compose.onNodeWithText(label(R.string.common_retry)).performClick()
        compose.onNodeWithText("TMDB #82", substring = true).assertIsDisplayed()
        assertEquals(2, attempts)
    }

    @Test fun landscapeTabletsKeepTheFirstEpisodeRowVisible() {
        for ((width, height) in listOf(800 to 534, 1024 to 640, 1200 to 800, 1366 to 768, 1600 to 1068)) {
            val hero = tabletDetailHeight(width, height)
            assertTrue(hero >= height * .53f)
            assertTrue(hero + 128f + tabletCardWidth(width.toFloat()) * 9f / 16f <= height)
        }
    }

    @Test fun rangesUseActualEpisodeNumbersAndHandleDescendingLists() {
        val numbers = (8..53).toList()
        assertEquals(listOf("8–17", "18–27", "28–37", "38–47", "48–53"), episodeRanges(numbers))
        assertEquals("53–44", episodeRanges(numbers.reversed()).first())
        assertEquals(listOf(3, 2, 1), episodeLabels(listOf(-1, 0, -1), true))
    }

    @Test fun sidePanelJumpsSortsAndSwitchesTheEpisodeOnlyWhenTapped() {
        val episodes = (1..40).map { VodInfo.VodSeries("E" + it.toString().padStart(2, '0')) }.toMutableList()
        val info = VodInfo(playFlag = "First", playIndex = 0,
            seriesFlags = arrayListOf(VodInfo.VodSeriesFlag("First"), VodInfo.VodSeriesFlag("Second")),
            seriesMap = linkedMapOf("First" to episodes, "Second" to episodes.toMutableList()))
        val meta = (1..40).map { TmdbEpisode("Title $it", "", 1, it, "Overview $it") }
        var chosen: Pair<String?, Int>? = null
        var closed = false
        compose.setContent {
            MaterialTheme {
                EpisodeDrawer(info, emptyList(), 0, meta, null, { closed = true }, {}, { 1 }) { flag, index ->
                    chosen = flag to index
                }
            }
        }
        compose.mainClock.advanceTimeBy(1000)
        val first = compose.onNodeWithText("First").assertIsDisplayed()
        assertTrue(first.fetchSemanticsNode().boundsInRoot.left > 600f)
        compose.onNodeWithText("Second").performClick()
        compose.onNodeWithContentDescription(label(R.string.detail_order_desc)).performClick()
        compose.onNode(hasSetTextAction()).performTextInput("23")
        compose.onNode(hasSetTextAction()).performImeAction()
        compose.onNodeWithText("Overview 23").assertIsDisplayed()
        assertNull(chosen)
        compose.onNodeWithText("Title 23").performClick()
        compose.mainClock.advanceTimeBy(1000)
        compose.runOnIdle {
            assertEquals("Second" to 22, chosen)
            assertTrue(closed)
        }
    }
}
