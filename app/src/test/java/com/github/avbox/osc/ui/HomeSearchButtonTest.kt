package com.github.avbox.osc.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.R
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.components.SearchFieldContent
import com.github.avbox.osc.ui.page.HomeSearchButton
import com.github.avbox.osc.ui.page.HomeSurfaceNavigationBar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = TestApplication::class)
class HomeSearchButtonTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()

    @Test fun posterCountsFitInsideMargins() {
        for (count in 2..6) {
            val width = homePosterWidth(360f, 16f, 12f, count)
            assertEquals(328f, width * count + 12f * (count - 1), .001f)
        }
    }

    @Test fun nonGlassPhoneKeepsSearchTouchableWithLargeTextAndEitherLiveSetting() {
        val hidden = mutableStateOf(false)
        var clicks = 0
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                Box(Modifier.width(320.dp)) {
                    HomeSurfaceNavigationBar(
                        selectedPage = 0,
                        navLiveHidden = hidden.value,
                        selectTab = { error("Search changed page") },
                        openLive = { error("Search opened live TV") },
                        openSearch = { clicks++ },
                    )
                }
            }
        }
        for (liveHidden in listOf(false, true)) {
            compose.runOnIdle { hidden.value = liveHidden }
            val lastTab = compose.onNodeWithContentDescription(compose.activity.getString(R.string.tab_mine))
                .assertIsDisplayed().assertHasClickAction()
            val search = compose.onNodeWithContentDescription(compose.activity.getString(R.string.common_search))
                .assertIsDisplayed().assertHasClickAction().assertWidthIsEqualTo(48.dp)
            assertTrue(lastTab.fetchSemanticsNode().boundsInRoot.right <= search.fetchSemanticsNode().boundsInRoot.left)
            search.performTouchInput { click() }
        }
        compose.runOnIdle { assertEquals(2, clicks) }
    }

    @Test
    @Config(sdk = [28], qualifiers = "w355dp-h768dp-400dpi")
    fun classicFiveItemBarHasSeparateSearchAtRightOnOlderAndroid() {
        val taps = mutableListOf<String>()
        compose.setContent {
            HomeSurfaceNavigationBar(
                selectedPage = 0,
                navLiveHidden = false,
                selectTab = { taps.add("tab$it") },
                openLive = { taps.add("live") },
                openSearch = { taps.add("search") },
            )
        }
        fun action(id: Int) = compose.onNodeWithContentDescription(compose.activity.getString(id))
            .assertIsDisplayed().assertHasClickAction()
        val search = action(R.string.common_search)
        val bounds = search.fetchSemanticsNode().boundsInRoot
        assertTrue(bounds.right <= compose.onRoot().fetchSemanticsNode().boundsInRoot.right)
        for (id in listOf(R.string.tab_home, R.string.tab_brands, R.string.common_live,
                R.string.tab_records, R.string.tab_mine)) {
            assertTrue(action(id).fetchSemanticsNode().boundsInRoot.right <= bounds.left)
        }
        search.performTouchInput { click() }
        action(R.string.tab_mine).performTouchInput { click() }
        action(R.string.common_live).performTouchInput { click() }
        compose.runOnIdle { assertEquals(listOf("search", "tab3", "live"), taps) }
    }

    @Test fun narrowSearchFieldMagnifierFocusesThenSubmitsOnce() {
        val query = mutableStateOf("")
        var clicks = 0
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.6f)) {
                SearchFieldContent(
                    query = query.value,
                    onQueryChange = { query.value = it },
                    onSearch = { clicks++ },
                    modifier = Modifier.width(140.dp),
                    hint = androidx.compose.ui.res.stringResource(R.string.search_field_hint),
                    surface = Modifier,
                ) {
                    Box(Modifier.width(30.dp))
                }
            }
        }
        val search = compose.onNodeWithContentDescription(compose.activity.getString(R.string.common_search))
        search.assertIsDisplayed().performTouchInput { click() }
        compose.onNode(hasSetTextAction()).assertIsFocused().performTextInput("Movie")
        search.performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, clicks) }
    }

    @Test fun largeIconKeepsSquareButtonAndSingleClick() {
        var clicks = 0
        compose.setContent { HomeSearchButton(48.dp, 2f) { clicks++ } }
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.common_search))
            .assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)
            .performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, clicks) }
    }
}
