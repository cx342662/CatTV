package com.github.avbox.osc.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.ComposeTestActivity
import com.github.avbox.osc.ui.page.HomeViewModel
import com.github.avbox.osc.ui.page.PartitionSection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = TestApplication::class, qualifiers = "zh-rCN-w360dp-h800dp-port-mdpi")
class HomeShelfPostersTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun mixedTitleLengthsKeepTheNextShelfInPlaceWhenScrollingBothWays() {
        val longTitle = "我来自北京之我爸是警察"
        val titles = listOf(longTitle) + List(12) { "影片$it" }
        val videos = localCardPreviewVideos(titles, "")
        compose.setContent {
            CompositionLocalProvider(LocalCardPreviewMode provides true) {
                Column {
                    PartitionSection(
                        title = "玩偶电影",
                        state = HomeViewModel.PartitionState.Ready,
                        videos = videos,
                        onLoadMore = {},
                        onCardClick = {},
                        onCardLongClick = {},
                    )
                    Box(Modifier.width(100.dp).height(150.dp).testTag("nextShelf"))
                }
            }
        }
        fun nextTop() = compose.onNodeWithTag("nextShelf").fetchSemanticsNode().boundsInRoot.top
        val row = compose.onNode(hasScrollToIndexAction())
        compose.onNodeWithText(longTitle).assertIsDisplayed()
        assertTrue(compose.onNodeWithText(longTitle).fetchSemanticsNode().boundsInRoot.height > 25f)
        val initialTop = nextTop()
        for (index in listOf(5, 0)) {
            row.performScrollToIndex(index)
            compose.onNodeWithText(titles[index]).assertIsDisplayed()
            assertEquals(initialTop, nextTop(), .5f)
        }
    }

    @Test fun autoShowsThreePlusAPeekAndKeepsManualAndTabletSizing() {
        for (width in listOf(320, 360, 393, 480, 599)) {
            val poster = shelfPosterWidth(width.dp, 16.dp, 0, null).value
            val reveal = width - 16f - 3 * (poster + homeShelfGap.value)
            assertEquals(.35f, reveal / poster, .001f)
        }
        assertEquals(73.dp, shelfPosterWidth(360.dp, 16.dp, 4, null))
        assertEquals(148.dp, shelfPosterWidth(890.dp, 24.dp, 0, 148.dp))
        assertEquals(122.dp, shelfPosterWidth(840.dp, 24.dp, 6, 148.dp))
    }

    @Test fun slowDragWaitsUntilTheEnteringCardCanBeSeenAndSettlesAtRest() {
        val row = LazyListState()
        lateinit var scope: CoroutineScope
        compose.mainClock.autoAdvance = false
        compose.setContent {
            scope = rememberCoroutineScope()
            LazyRow(Modifier.width(300.dp), state = row) {
                items(9) { index ->
                    Box(Modifier.width(100.dp).height(150.dp).shelfPosterMotion(row, index).testTag("card$index"))
                }
            }
        }
        fun height(index: Int) = compose.onNodeWithTag("card$index")
            .fetchSemanticsNode().boundsInRoot.height
        fun advance(ms: Long) {
            compose.mainClock.advanceTimeBy(ms)
            compose.waitForIdle()
        }
        val reveal = CompletableDeferred<Unit>()
        val stop = CompletableDeferred<Unit>()
        advance(32)
        compose.runOnIdle {
            scope.launch {
                row.scroll {
                    scrollBy(39f)
                    reveal.await()
                    scrollBy(51f)
                    stop.await()
                }
            }
        }
        advance(600)
        assertEquals(150f, height(2), .5f)
        assertEquals(102f, height(3), 1f)
        reveal.complete(Unit)
        advance(80)
        assertTrue(height(3) in 105f..138f)
        advance(450)
        assertEquals(150f, height(3), .5f)
        stop.complete(Unit)
        advance(64)
        assertEquals(150f, height(3), .5f)
    }

    @Test fun onlyNewPostersSlideFromTheEnteringEdgeAndSettleWithoutSnapping() {
        lateinit var row: LazyListState
        lateinit var scope: CoroutineScope
        compose.mainClock.autoAdvance = false
        compose.setContent {
            scope = rememberCoroutineScope()
            row = rememberPosterRowState()
            val width = shelfPosterWidth(360.dp, 16.dp, 0, null)
            LazyRow(
                modifier = Modifier.width(360.dp),
                state = row,
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(homeShelfGap),
            ) {
                items(12) { index ->
                    Box(Modifier.width(width).height(138.dp).shelfPosterMotion(row, index).testTag("poster$index"))
                }
            }
        }
        fun bounds(index: Int) = compose.onNodeWithTag("poster$index").fetchSemanticsNode().boundsInRoot
        fun advance(ms: Long) {
            compose.mainClock.advanceTimeBy(ms)
            compose.waitForIdle()
        }
        fun drag(delta: Float): CompletableDeferred<Unit> {
            val release = CompletableDeferred<Unit>()
            compose.runOnIdle {
                scope.launch {
                    row.scroll {
                        scrollBy(delta)
                        release.await()
                    }
                }
            }
            advance(64)
            return release
        }

        advance(32)
        assertEquals(92f, bounds(0).width, .5f)
        assertEquals(32f, bounds(3).width, .5f)
        val forward = drag(220f)
        assertEquals(108f, bounds(3).left, .5f)
        assertTrue(bounds(4).left > 213f)
        assertTrue(bounds(4).height < 126f)
        forward.complete(Unit)
        advance(450)
        assertEquals(212f, bounds(4).left, .5f)
        assertEquals(138f, bounds(4).height, .5f)
        val backward = drag(-220f)
        assertTrue("reverse entry ${bounds(1)}", bounds(1).left < 119f)
        assertEquals(224f, bounds(2).left, .5f)
        backward.complete(Unit)
        advance(450)
        assertEquals(120f, bounds(1).left, .5f)
    }
}
