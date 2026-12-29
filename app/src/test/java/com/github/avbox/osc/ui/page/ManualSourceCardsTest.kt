package com.github.avbox.osc.ui.page

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.bean.MovieSort
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.ComposeTestActivity
import com.github.avbox.osc.ui.DetailDefaults
import com.github.avbox.osc.ui.components.HeroSpotlight
import com.github.avbox.osc.ui.components.LocalCardPreviewMode
import com.github.avbox.osc.ui.components.localCardPreviewVideos
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = TestApplication::class, qualifiers = "zh-rCN-w360dp-h800dp-port-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ManualSourceCardsTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()

    @Test
    @Config(shadows = [DetailDefaults::class], instrumentedPackages = ["com.github.avbox.osc.util"])
    fun fixedMenuCoverNeverPrefetchesOrOpensAnActionWhileWaitingOrSwiping() {
        val cards = localCardPreviewVideos(listOf("夸克注册", "夸克扫码登录"), "")
        cards.forEach { it.pic = it.id }
        val rows = homeHeroRows(true, cards, null, 7, fixedPoster = true)
        val events = mutableListOf<String>()
        compose.setContent {
            CompositionLocalProvider(LocalCardPreviewMode provides true) {
                HeroSpotlight(
                    session = null, pagerState = rememberPagerState { 1 }, videos = rows.posters,
                    backdropColor = Color.Black, onBackdropSeed = {}, onPosterPic = { _, _ -> },
                    onCardClick = { events.add(it.name.orEmpty()) },
                    modifier = Modifier.testTag("fixed-cover"), sitePosterOnly = true,
                    loadRatings = { _, _ -> events.add("ratings") },
                    loadLogo = { events.add("logo"); "" },
                    loadArtwork = { events.add("artwork"); "" },
                    loadDoubanRating = { events.add("douban"); null },
                    cachedOverview = { events.add("overview"); "" },
                    fadeToBackdrop = true,
                )
            }
        }
        compose.mainClock.advanceTimeBy(22_000L)
        compose.onNodeWithTag("fixed-cover").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        compose.onNodeWithText("夸克扫码登录").assertDoesNotExist()
        compose.runOnIdle { assertTrue(events.toString(), events.isEmpty()) }
        compose.onNodeWithText("夸克注册").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(listOf("夸克注册"), events) }
    }

    @Test fun phoneWaitsForTapAndOpensTheOriginalEntry() {
        val labels = listOf("综合设置", "夸克网盘", "UC网盘", "百度网盘", "移动网盘", "迅雷网盘",
            "光鸭网盘", "123网盘", "115网盘", "天翼网盘", "阿里云盘")
        val categories = labels.mapIndexed { index, label -> MovieSort.SortData("site-$index", label) }
        val opened = mutableListOf<MovieSort.SortData>()
        val maxHeight = mutableStateOf(800.dp)
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = maxHeight.value)
                    .background(Color(0xFF101216)).testTag("panel")) {
                    manualSourceCards(categories, 360.dp, 0.dp) { opened.add(it) }
                }
            }
        }
        compose.mainClock.advanceTimeBy(12_000)
        val panel = compose.onNodeWithTag("panel")
        System.getenv("CATTV_UI_SCREENSHOT_DIR")?.let { directory ->
            File(directory, "panel.png").outputStream().use {
                panel.captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        compose.runOnIdle { maxHeight.value = 270.dp }
        panel.performScrollToNode(hasText(labels.last()))
        compose.runOnIdle { assertTrue(opened.isEmpty()) }
        for (index in listOf(labels.lastIndex, 1, 0)) {
            panel.performScrollToNode(hasText(labels[index]))
            compose.onNodeWithText(labels[index]).assertIsDisplayed().performClick()
        }
        compose.runOnIdle { assertEquals(listOf(categories.last(), categories[1], categories.first()), opened) }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w1000dp-h700dp-land-mdpi")
    fun tabletKeepsCustomCategoriesAndDoesNotAddSettings() {
        val categories = List(7) { MovieSort.SortData(it.toString(), "自定义目录$it") }
        val opened = mutableListOf<MovieSort.SortData>()
        compose.setContent {
            MaterialTheme(colorScheme = lightColorScheme()) {
                LazyColumn(Modifier.fillMaxWidth()) {
                    manualSourceCards(categories, 920.dp, 80.dp) { opened.add(it) }
                }
            }
        }
        categories.forEach { compose.onNodeWithText(it.name.orEmpty()).assertIsDisplayed() }
        compose.onNodeWithText("综合设置").assertDoesNotExist()
        compose.onNodeWithText("自定义目录6").performClick()
        compose.runOnIdle { assertEquals(listOf(categories.last()), opened) }
    }
}
