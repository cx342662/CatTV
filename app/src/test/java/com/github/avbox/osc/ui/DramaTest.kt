package com.github.avbox.osc.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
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