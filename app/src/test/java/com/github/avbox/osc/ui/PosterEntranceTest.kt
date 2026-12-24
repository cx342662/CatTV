package com.github.avbox.osc.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.R
import com.github.avbox.osc.player.core.PlayState
import com.github.avbox.osc.player.state.DEFAULT_POSTER_TRANSITION
import com.github.avbox.osc.player.state.PlayerUiState
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.page.RecordsMode
import com.github.avbox.osc.ui.page.RecordsTabs
import com.github.avbox.osc.util.PosterMotion
import com.github.avbox.osc.util.PosterEffect
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h760dp-xhdpi", application = TestApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PosterEntranceTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()

    private val count = mutableIntStateOf(0)
    private val filter = mutableIntStateOf(0)
    private var active = false
    private fun grid(style: PosterMotion, columns: Int = 3) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val entrance = rememberPosterEntrance(PosterMotion.Orbit, PosterEffect(style))
            key(filter.intValue) {
                val grid = rememberLazyGridState()
                val transition = entrance.bind(grid, count.intValue)
                SideEffect { active = transition != null }
                LazyVerticalGrid(
                    GridCells.Fixed(columns), Modifier.fillMaxSize().background(Color.White)
                        .then(transition?.backdrop() ?: Modifier), state = grid,
                    contentPadding = PaddingValues(top = 8.dp),
                ) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.fillMaxWidth().height(60.dp).background(Color.Blue))
                    }
                    items(count.intValue) { i ->
                        Box((transition?.card(i) ?: Modifier).padding(4.dp).aspectRatio(2f / 3)
                            .background(Color.Red, RoundedCornerShape(12.dp)))
                    }
                }
            }
        }
    }

    private fun frame(millis: Long) = compose.run {
        mainClock.advanceTimeByFrame()
        waitForIdle()
        mainClock.advanceTimeBy(millis)
        onRoot().captureToImage().asAndroidBitmap()
    }

    private fun checkEntrance(style: PosterMotion) {
        grid(style)
        val empty = frame(1600)
        assertFalse(active)
        compose.runOnIdle { count.intValue = 16 }
        val cluster = frame(400)
        assertTrue("Entrance did not start with the new items", active)
        val final = frame(1100)
        assertFalse(active)
        assertFalse(empty.sameAs(cluster))
        assertFalse(cluster.sameAs(final))
        for (y in 0 until 132 step 5) for (x in 0 until final.width step 9) {
            assertEquals(final.getPixel(x, y), cluster.getPixel(x, y))
        }
        compose.runOnIdle { count.intValue = 28 }
        assertTrue(final.sameAs(frame(100)))
        compose.runOnIdle { filter.intValue++ }
        assertTrue(final.sameAs(frame(100)))
        assertFalse(active)
    }

    @Test fun orbitWaitsForDataAndDoesNotReplay() = checkEntrance(PosterMotion.Auto)
    @Test fun cascadeWaitsForDataAndDoesNotReplay() = checkEntrance(PosterMotion.Cascade)

    @Test fun fanWaitsForDataAndDoesNotReplay() = checkEntrance(PosterMotion.Fan)
    @Test fun flipWaitsForDataAndDoesNotReplay() = checkEntrance(PosterMotion.Flip)
    @Test fun slideWaitsForDataAndDoesNotReplay() = checkEntrance(PosterMotion.Slide)

    @Test fun motionSettingsRestoreOldStylesAndBoundDurations() {
        assertEquals(PosterEffect(PosterMotion.Cascade), PosterEffect.decode("Cascade"))
        assertEquals(PosterEffect(PosterMotion.Slide, 1600), PosterEffect.decode("Slide/99999"))
        assertEquals(PosterEffect(PosterMotion.Off, 400), PosterEffect.decode("Off/-300"))
        assertNull(PosterEffect.decode("unknown/800"))
        assertNull(PosterEffect.decode(""))
    }

    @Test fun slowHeroGetsTimeToDisplayBeforeAutomaticPaging() {
        val ready = mutableStateOf(false)
        var advanced = false
        compose.mainClock.autoAdvance = false
        compose.setContent {
            LaunchedEffect(Unit) {
                com.github.avbox.osc.ui.components.awaitHeroTurn { ready.value }
                advanced = true
            }
        }
        compose.mainClock.advanceTimeBy(6100)
        compose.runOnIdle {
            assertFalse(advanced)
            androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot { ready.value = true }
        }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(4500)
        compose.runOnIdle { assertFalse(advanced) }
        compose.mainClock.advanceTimeBy(800)
        compose.runOnIdle { assertTrue(advanced) }
    }

    @Test fun disabledShowsGridImmediately() {
        count.intValue = 18
        grid(PosterMotion.Off)
        assertTrue(frame(48).sameAs(frame(500)))
        assertFalse(active)
    }

    @Test
    @Config(qualifiers = "zh-rCN-w1024dp-h684dp-land-mdpi")
    fun tabletGridAlsoReleasesPostersBeyondTheFirstTwelve() {
        count.intValue = 40
        grid(PosterMotion.Cascade, columns = 8)
        val early = frame(48)
        val falling = frame(282)
        val settled = frame(950)
        assertFalse(active)
        assertFalse(falling.sameAs(settled))
        for (column in 0 until 8) {
            val x = (column * 2 + 1) * settled.width / 16
            assertEquals(android.graphics.Color.RED, settled.getPixel(x, 320))
            assertNotEquals("Card " + (9 + column) + " appeared before the cascade",
                settled.getPixel(x, 320), early.getPixel(x, 320))
        }
    }

    @Test fun fourthAndFifthPhoneRowsJoinTheOrbitWithoutStartingAnotherAnimation() {
        count.intValue = 12
        grid(PosterMotion.Orbit, columns = 4)
        frame(48)
        compose.runOnIdle { count.intValue = 32 }
        val gathering = frame(290)
        assertTrue(active)
        val settled = frame(1200)
        assertFalse(active)
        for (row in 3..4) for (column in 0..3) {
            val x = (column * 2 + 1) * settled.width / 8
            val y = with(compose.density) { (68 + row * 135 + 60).dp.roundToPx() }
            assertEquals(android.graphics.Color.RED, settled.getPixel(x, y))
            assertNotEquals("Row " + (row + 1) + " is static", settled.getPixel(x, y), gathering.getPixel(x, y))
        }
    }

    @Test fun scrollingFinishesMotion() {
        count.intValue = 30
        grid(PosterMotion.Orbit)
        frame(160)
        assertTrue(active)
        compose.onNode(hasScrollToIndexAction()).performTouchInput { swipeUp() }
        frame(128)
        assertFalse(active)
    }

    @Test fun playbackWithoutCachedPosterWaitsForVisiblePlayerAndRevealsVideo() {
        val visible = mutableStateOf(false)
        val state = PlayerUiState()
        val style = DEFAULT_POSTER_TRANSITION
        assertEquals(com.github.avbox.osc.player.state.OpeningStyle.Ink.id, style)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                FilmEntrance(remember { DetailEntryPreview(null) }, 1, state, visible.value,
                    settled = true, title = "Test", picture = "", style = style)
            }
        }
        val video = frame(100)
        compose.runOnIdle { visible.value = true }
        val loading = frame(250)
        compose.onNodeWithText("Test").assertIsDisplayed()
        compose.runOnIdle { state.updatePlayState(PlayState.PLAYING) }
        val reveal = frame(320)
        assertFalse(video.sameAs(reveal))
        assertFalse(loading.sameAs(reveal))
        assertTrue(video.sameAs(frame(800)))
        compose.onNodeWithText("Test").assertDoesNotExist()
    }

    @Test fun openingOverlayDismissesForPlaybackFailureAndCanBeTurnedOff() {
        val state = PlayerUiState()
        val option = mutableIntStateOf(0)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                FilmEntrance(remember { DetailEntryPreview(null) }, 1, state, visible = true,
                    settled = true, title = "Film", picture = "", style = option.intValue)
            }
        }
        frame(80)
        compose.onNodeWithText("Film").assertDoesNotExist()
        compose.runOnIdle { option.intValue = 2 }
        frame(80)
        compose.onNodeWithText("Film").assertIsDisplayed()
        compose.runOnIdle { state.updatePlayState(PlayState.ERROR) }
        frame(80)
        compose.onNodeWithText("Film").assertDoesNotExist()
    }

    @Test fun allThreeRecordTabsStayVisibleAndSelectable() {
        var selected by mutableStateOf(RecordsMode.History)
        compose.setContent { RecordsTabs(selected, { selected = it }, Modifier.fillMaxWidth().padding(16.dp)) }
        for ((label, mode) in listOf(
            R.string.tab_following to RecordsMode.Following,
            R.string.common_collect to RecordsMode.Collect,
            R.string.history_title to RecordsMode.History,
        )) {
            compose.onNodeWithText(compose.activity.getString(label)).assertIsDisplayed().performClick()
            compose.runOnIdle { assertEquals(mode, selected) }
            if (mode == RecordsMode.Following) System.getenv("CATTV_UI_SCREENSHOT_DIR")?.let { dir ->
                val tabs = compose.onNodeWithText(compose.activity.getString(label)).onParent()
                java.io.File(java.io.File(dir).apply { mkdirs() }, "records.png").outputStream().use {
                    tabs.captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                }
            }
        }
    }
}
