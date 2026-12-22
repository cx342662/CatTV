package com.github.avbox.osc.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import com.github.avbox.osc.ui.theme.DefaultPaletteStyle
import com.materialkolor.dynamicColorScheme
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.intercept.Interceptor
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.TmdbEpisode
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.components.SheetHostScaffold
import com.github.avbox.osc.ui.theme.AVBoxTypography
import java.io.File
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w800dp-h360dp-land-xhdpi", application = TestApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(DelicateCoilApi::class)
class EpisodeDrawerTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()
    private val episodes = (1..24).map { VodInfo.VodSeries("第" + it + "集") }.toMutableList()
    private val info = VodInfo(playFlag = "Line", playIndex = 1,
        seriesFlags = arrayListOf(VodInfo.VodSeriesFlag("Line")),
        seriesMap = linkedMapOf("Line" to episodes))
    private val meta = (1..24).map {
        val (title, summary) = when (it) {
            2 -> "最后一次集结" to "旧友从远方带回一张照片，照片上的车牌，正是三年前失踪的那辆车。众人决定在天亮前动身。"
            3 -> "消失的车队" to "一行人追踪车队来到山谷，忽然失去了无线电信号。"
            4 -> "日落之前" to "天色渐暗，队长终于在湖边找到了失踪的渔船。"
            else -> "故事 $it" to ""
        }
        TmdbEpisode(title, if (it in 2..4) "/sample-$it.jpg" else "", 1, it, summary)
    }
    private val open = mutableStateOf(true)
    private var played: Pair<String?, Int>? = null
    private var quality = -1
    private var loader: ImageLoader? = null

    @After fun releaseImages() {
        loader?.let { SingletonImageLoader.reset(); it.shutdown() }
    }

    private fun display(side: Boolean = true, showMeta: Boolean = true, options: List<String> = emptyList()) {
        val backdrop = "android.resource://" + compose.activity.packageName + "/" + R.drawable.card_sample_b2
        if (showMeta) {
            // Exercise individual stills and the shared fallback without reaching an image server.
            loader = ImageLoader.Builder(compose.activity.applicationContext).components {
                add(Interceptor { chain ->
                    val resource = when (chain.request.data.toString().substringAfterLast('/')) {
                        "sample-2.jpg" -> "android.resource://missing.example/0"
                        "sample-3.jpg" -> R.drawable.card_sample_b3
                        "sample-4.jpg" -> R.drawable.card_sample_b6
                        else -> chain.request.data
                    }
                    chain.withRequest(chain.request.newBuilder().data(resource).build()).proceed()
                })
            }.build().also { SingletonImageLoader.setUnsafe(it) }
        }
        val scheme = dynamicColorScheme(seedColor = Color(0xFF515E8E), isDark = false, style = DefaultPaletteStyle)
        compose.setContent {
            MaterialTheme(typography = AVBoxTypography, colorScheme = scheme) {
                SheetHostScaffold {
                    Image(painterResource(R.drawable.card_sample_b2), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    if (open.value) EpisodeDrawer(info, options, 0, if (showMeta) meta else null,
                        if (showMeta) backdrop else null, { open.value = false }, { quality = it }, { 1 }, side,
                    ) { flag, index -> played = flag to index }
                }
            }
        }
        compose.mainClock.advanceTimeBy(1000)
        compose.waitForIdle()
    }

    private fun text(id: Int) = compose.onNodeWithText(compose.activity.getString(id))
    private fun tool(id: Int) = compose.onNodeWithContentDescription(compose.activity.getString(id))
    private fun screenshot(name: String) {
        val dir = System.getenv("CATTV_UI_SCREENSHOT_DIR") ?: return
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File(File(dir).apply { mkdirs() }, "episodes-$name.png").outputStream().use {
            image.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test fun episodePanelFollowsAppThemeIndependentlyOfPosterColors() {
        val day = dynamicColorScheme(seedColor = Color(0xFF515E8E), isDark = false, style = DefaultPaletteStyle)
        val night = dynamicColorScheme(seedColor = Color(0xFF185B4C), isDark = true, style = DefaultPaletteStyle)
        val poster = dynamicColorScheme(seedColor = Color(0xFF90401B), isDark = false, style = DefaultPaletteStyle)
        val app = mutableStateOf(day)
        val entry = DetailEntryPreview(null)
        compose.setContent {
            MaterialTheme(typography = AVBoxTypography, colorScheme = app.value) {
                SheetHostScaffold {
                    DetailLayers(entry, poster, playerSheets = {
                        assertEquals(app.value.primary, MaterialTheme.colorScheme.primary)
                        assertEquals(app.value.surfaceContainer, MaterialTheme.colorScheme.surfaceContainer)
                        EpisodeDrawer(info, emptyList(), 0, meta.map { it.copy(stillPath = "") }, null, {}, {}, { 1 }) { _, _ -> }
                    }) {
                        assertEquals(poster.primary, MaterialTheme.colorScheme.primary)
                        Image(painterResource(R.drawable.card_sample_b2), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithText(meta[1].name).assertIsDisplayed().assertIsSelected()
        screenshot("theme-day")
        compose.runOnIdle { app.value = night }
        compose.mainClock.advanceTimeBy(700)
        compose.onNodeWithText(meta[1].name).assertIsDisplayed().assertIsSelected()
        screenshot("theme-night")
    }

    @Test fun phoneOpensOnCurrentEpisodeWithSummaryAndJumpsWithoutPlaying() {
        display()
        val heading = compose.onNodeWithText(compose.activity.getString(R.string.detail_all_episodes_count, 24))
        assertEquals(470.dp, heading.getUnclippedBoundsInRoot().left)
        val current = compose.onNodeWithText(meta[1].name).assertIsDisplayed().assertIsSelected()
        screenshot("phone")
        current.performTouchInput { longClick() }
        compose.onNodeWithText("第2集").assertIsDisplayed()
        text(android.R.string.copy).performClick()
        compose.waitForIdle()
        text(android.R.string.copy).assertDoesNotExist()
        assertNull(played)
        val collapsed = current.fetchSemanticsNode().boundsInRoot.height
        text(R.string.tablet_show_summary).performClick()
        assertTrue(current.fetchSemanticsNode().boundsInRoot.height > collapsed)
        text(R.string.tablet_hide_summary).performClick()
        compose.onNode(hasSetTextAction()).performTextInput("17")
        compose.onNode(hasSetTextAction()).performImeAction()
        compose.onNodeWithText(meta[16].name).assertIsDisplayed()
        tool(R.string.tablet_current).performClick()
        current.assertIsDisplayed().assertIsSelected()
        tool(R.string.detail_order_desc).performClick()
        tool(R.string.tablet_compact).performClick()
        compose.onNodeWithText("第2集").assertIsDisplayed().assertIsSelected()
        assertNull(played)
        compose.onNodeWithText("第1集").assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(800)
        compose.runOnIdle {
            assertEquals("Line" to 0, played)
            assertFalse(open.value)
        }
    }

    @Test @Config(qualifiers = "zh-rCN-w568dp-h280dp-land-xhdpi")
    fun shortScreenKeepsReversedSourceAndAlternateLineIndicesDistinct() {
        val source = info.copy(reverseSort = true, playIndex = 22, seriesMap = linkedMapOf(
            "Line" to episodes.asReversed().toMutableList(),
            "备用" to mutableListOf(VodInfo.VodSeries("第9集"), VodInfo.VodSeries("第2集")),
            "第二季" to mutableListOf(VodInfo.VodSeries("第2集")),
        ))
        val metadata = meta.asReversed().map { it.copy(stillPath = "") }
        compose.setContent {
            MaterialTheme {
                EpisodeDrawer(source, listOf("原画", "高清"), 0, metadata, null, {}, { quality = it },
                    { if (it == "第二季") 2 else 1 }) { line, i -> played = line to i }
            }
        }
        compose.mainClock.advanceTimeBy(800)
        compose.onNodeWithText(meta[1].name).assertIsSelected().assertIsDisplayed()
        tool(R.string.detail_order_asc).performClick()
        compose.onNodeWithText("第二季").performClick()
        compose.onNodeWithText("第2集").assertIsDisplayed()
        text(R.string.tablet_show_summary).assertDoesNotExist()
        tool(R.string.tablet_current).performClick()
        compose.onNodeWithText(meta[1].name).assertIsSelected().assertIsDisplayed()
        compose.onNodeWithText("备用").performClick()
        assertNull(played)
        compose.onNodeWithText(meta[1].name).assertIsDisplayed().assertIsNotSelected().performClick()
        compose.runOnIdle { assertEquals("备用" to 1, played) }
    }

    @Test @Config(qualifiers = "zh-rCN-w360dp-h800dp-port-xhdpi")
    fun noArtworkOrMetadataKeepsTitlesAndQualityControlsAvailable() {
        display(side = false, showMeta = false, options = listOf("1080P", "720P"))
        text(R.string.tablet_show_summary).assertDoesNotExist()
        compose.onNodeWithText("第2集").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithText("720P").performClick()
        compose.runOnIdle { assertEquals(1, quality) }
        compose.onNode(hasSetTextAction()).performTextInput("99")
        compose.onNode(hasSetTextAction()).performImeAction()
        text(R.string.tablet_jump_missing).assertIsDisplayed()
        text(R.string.common_done).performClick()
        compose.mainClock.advanceTimeBy(800)
        compose.runOnIdle {
            assertNull(played)
            assertFalse(open.value)
        }
    }
}
