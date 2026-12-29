package com.github.avbox.osc.ui

import android.content.pm.ActivityInfo
import android.view.View
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.ui.PlayerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.*
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.page.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = TestApplication::class)
class DramaTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()

    @Test
    @Config(qualifiers = "zh-rCN-w360dp-h800dp-port-mdpi")
    fun fullWatchRotatesAndRestoresPhone() = checkFullWatch(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT)

    @Test
    @Config(qualifiers = "zh-rCN-w960dp-h600dp-land-mdpi")
    fun fullWatchRemainsReachableOnLandscapeTablet() = checkFullWatch(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)

    private fun checkFullWatch(previous: Int) {
        val activity = compose.activity
        val label = activity.getString(R.string.short_play_full_watch)
        lateinit var dispatcher: OnBackPressedDispatcher
        val view = compose.runOnUiThread {
            activity.requestedOrientation = previous
            activity.layoutInflater.inflate(R.layout.drama_video, null) as PlayerView
        }
        compose.setContent {
            var fullscreen by remember { mutableStateOf(false) }
            Dialog(onDismissRequest = { fullscreen = false },
                properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
                dispatcher = requireNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
                if (fullscreen) DramaFullscreen(view) { fullscreen = false }
                ShortPlayScreen(
                    container = view, state = ShortPlayUiState(playing = true, buffering = false, ready = true),
                    categories = emptyList(), category = null, categoryLoading = false,
                    onClose = { fail() }, onTogglePlay = { fail() }, onCategoryChange = {}, onNext = { fail() },
                    onRetry = {}, onPrevious = {}, onWarm = {}, onWatchFull = { fail() },
                    onOpenEpisodes = {}, onExitFullMode = {}, playSpeed = 1f, onSpeedClick = {},
                    clearScreen = false, onToggleClear = {}, onOpenDetail = { fail() }, fullMode = false,
                    picking = false, onOpenSourcePanel = {}, onCollect = {},
                    currentVideo = remember { Movie.Video() }, nextVideo = null, previousVideo = null, sourceKey = "test",
                    storageMissing = false, onGrantStorage = {}, fullPlayer = fullscreen,
                    landscapeVideo = true, videoAspect = 2f, onEnterLandscape = { fullscreen = true },
                    onSeek = {}, onCategoryBarHeight = {}
                )
            }
        }
        compose.onNodeWithText(label).assertIsDisplayed().performTouchInput { click() }
        compose.onNodeWithText(label).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, activity.requestedOrientation)
            assertTrue(view.useController)
            assertTrue(view.isAttachedToWindow)
            assertTrue(view.findViewById<View>(androidx.media3.ui.R.id.exo_fullscreen).performClick())
        }
        compose.onNodeWithText(label).assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(previous, activity.requestedOrientation)
            assertFalse(view.useController)
            assertTrue(view.isAttachedToWindow)
        }
        compose.onNodeWithText(label).performTouchInput { click() }
        compose.onNodeWithText(label).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, activity.requestedOrientation)
            dispatcher.onBackPressed()
        }
        compose.onNodeWithText(label).assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(previous, activity.requestedOrientation)
            assertFalse(view.useController)
        }
    }

    @Test fun onlyRightSwipeOpens() {
        var count = 0
        compose.setContent { Box(Modifier.size(260.dp).testTag("entry").dramaEntrySwipe { count++ }) }
        val entry = compose.onNodeWithTag("entry")
        entry.performTouchInput { swipeUp() }
        entry.performTouchInput { swipeLeft() }
        entry.performTouchInput { swipeRight() }
        compose.runOnIdle { assertEquals(1, count) }
        assertFalse(dramaSwipe(90f, 65f, 76f))
    }

    @Test fun catalogs() {
        val movie = MovieSort.SortData().apply { id = "1"; name = "电影" }
        val short = MovieSort.SortData().apply { id = "2"; name = "短劇" }
        val list = listOf(movie, short, short)
        assertEquals(listOf(short), dramaCatalog("普通", list, emptyList()).choices)
        assertEquals(2, dramaCatalog("七猫短剧", list, emptyList()).choices.size)
        assertTrue(dramaCatalog("普通", listOf(movie), emptyList()).choices.isEmpty())
    }

    @Test fun deduplicatePages() {
        val a = Movie.Video().apply { id = "1" }
        val b = Movie.Video().apply { id = "1" }
        assertEquals(listOf(a), mergeDramas(listOf(a), listOf(b, Movie.Video())))
    }

    @Test fun longestLine() {
        val one = VodInfo.VodSeries("1", "a")
        val two = VodInfo.VodSeries("2", "b")
        val track = dramaTrack(VodInfo(seriesMap = linkedMapOf("A" to mutableListOf(one), "B" to mutableListOf(one, two))))
        assertEquals("B", track?.info?.playFlag)
        assertSame(two, track?.episodes?.get(1))
        assertNull(dramaTrack(VodInfo()))
    }
    @Test fun emptySourceStillOffersSwitchAndRetry() {
        var opened = 0
        var retries = 0
        val res = compose.activity.resources
        compose.setContent {
            ShortPlayScreen(
                container = null, state = ShortPlayUiState(buffering = false, error = "empty"),
                categories = emptyList(), category = null, categoryLoading = false,
                onClose = {}, onTogglePlay = {}, onCategoryChange = {}, onNext = { fail() },
                onRetry = { retries++ }, onPrevious = {}, onWarm = {}, onWatchFull = {},
                onOpenEpisodes = {}, onExitFullMode = {}, playSpeed = 1f, onSpeedClick = {},
                clearScreen = false, onToggleClear = {}, onOpenDetail = {}, fullMode = false,
                picking = false, onOpenSourcePanel = { opened++ }, onCollect = {},
                currentVideo = null, nextVideo = null, previousVideo = null, sourceKey = "test",
                storageMissing = false, onGrantStorage = {}, fullPlayer = false,
                landscapeVideo = false, videoAspect = 0f, onEnterLandscape = {},
                onSeek = {}, onCategoryBarHeight = {}
            )
        }
        compose.onNodeWithText(res.getString(com.github.avbox.osc.R.string.short_play_next_drama)).assertDoesNotExist()
        compose.onNodeWithText(res.getString(com.github.avbox.osc.R.string.short_switch_site)).assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription(res.getString(com.github.avbox.osc.R.string.short_source_pick_title)).assertIsDisplayed().performClick()
        compose.onNodeWithText(res.getString(com.github.avbox.osc.R.string.short_play_retry)).performClick()
        compose.runOnIdle { assertEquals(2, opened); assertEquals(1, retries) }
    }

    @Test fun onlyMatchingFallbackEpisodes() {
        val first = VodInfo.VodSeries("第1集", "a")
        val second = VodInfo.VodSeries("第02集", "b")
        val track = dramaTrack(VodInfo(seriesMap = linkedMapOf(
            "main" to mutableListOf(first, second),
            "missing" to mutableListOf(first),
            "backup" to mutableListOf(VodInfo.VodSeries("2", "c"))
        )))!!
        assertEquals(listOf("main", "backup"), track.routes(1).map { it.playFlag })
        assertEquals(listOf("b", "c"), track.routes(1).map { it.seriesMap!!.values.single().single().url })
        assertTrue(track.routes(2).isEmpty())
    }

    @Test fun skipCreditsAndAccidentalStarts() {
        assertEquals(0L, resumeMs(500, 60000))
        assertEquals(0L, resumeMs(59000, 60000))
        assertEquals(15000L, resumeMs(15000, 60000))
    }
}
