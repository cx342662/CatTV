package com.github.avbox.osc.ui.components

import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.runtime.mutableStateOf
import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.ComposeTestActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w420dp-h933dp-xxhdpi", application = TestApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CardPickerPresentationTest {
    @Test fun bundledBadgeRulesRecognizeMediaFormatsAcrossGroups() {
        val json = compose.activity.assets.open("media_badges_reference.json").bufferedReader().use { it.readText() }
        val rules = MediaBadgePackParser.parse(json)
        org.junit.Assert.assertEquals(792, org.json.JSONObject(json).getJSONArray("filters").length())
        assertTrue(rules.size >= 750)
        val genres = rules.filter { it.group == "genre" && it.groupName == "影视类型" }
        org.junit.Assert.assertEquals(27, genres.size)
        assertTrue(genres.any { it.label == "动画" && "Animation" in it.aliases })
        val matched = rules.filter { it.pattern.matcher("Movie.2160p.WEB-DL.Dolby.Vision.HDR10+.HEVC.10bit.Atmos.5.1.MKV").find() }
        assertTrue(matched.any { it.group == "resolution" })
        assertTrue(matched.any { it.group == "video-codec" })
        assertTrue(matched.any { it.group == "audio-tech" })
    }

    @Test fun launcherIconChoicesRenderWithoutAdaptiveDrawableFailure() {
        compose.setContent {
            MaterialTheme { com.github.avbox.osc.ui.page.LauncherIconSettings() }
        }
        compose.waitForIdle()
        compose.onNodeWithText("手绘猫").assertExists()
        compose.onNodeWithText("闪光猫").assertExists()
        compose.onNodeWithText("蓝色").assertExists()
    }

    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()

    @Test fun wholeViewSelectsLayoutAndUsesReferencePresentation() {
        var chosen = -1
        val samples = localCardPreviewVideos(listOf("时光代理人", "火柴盒大电影", "人性本兽", "魔女嘉莉"), "在照相馆中开启一段时光之旅。")
        compose.setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = androidx.compose.ui.graphics.Color(0xffff2d63))) {
                CompositionLocalProvider(LocalCardPreviewMode provides true) {
                    CardLayoutPreview(samples, { 36 }, {}, {}, { chosen = it }, selected = 0)
                }
            }
        }
        compose.waitForIdle()
        System.getenv("CATTV_UI_SCREENSHOT_DIR")?.let { directory ->
            val output = File(directory).also { it.mkdirs() }
            File(output, "card-picker-reference.png").outputStream().use {
                compose.onNode(isDialog()).captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        compose.onNodeWithText("横向卡片").performClick()
        compose.runOnIdle { assertEquals(1, chosen) }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w1200dp-h800dp-xhdpi")
    fun tabletShowcase() = renderCards(true)

    @Test fun allLayoutsRenderIncludingBothStackedCarousels() = renderCards(false)

    private fun renderCards(tablet: Boolean) {
        val selected = mutableIntStateOf(0)
        val samples = localCardPreviewVideos(listOf("时光代理人", "火柴盒大电影", "人性本兽", "魔女嘉莉"), "照片中的时光与故事。")
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalCardPreviewMode provides true) {
                    Box(Modifier.size(if (tablet) 1100.dp else 420.dp, 800.dp).testTag("layout").verticalScroll(rememberScrollState())) {
                        HomeCardCollection(selected.intValue, samples, { 36 }, {})
                    }
                }
            }
        }
        for (layout in com.github.avbox.osc.util.referenceHomeCardLayouts + com.github.avbox.osc.util.navigationCardLayouts) {
            if (tablet && layout !in 20..41 && layout != 5) continue
            compose.runOnIdle { selected.intValue = layout }
            compose.waitForIdle()
            assertTrue(compose.onNodeWithTag("layout").fetchSemanticsNode().boundsInRoot.height > 0f)
            if (layout in com.github.avbox.osc.util.referenceHomeCardLayouts) System.getenv("CATTV_UI_SCREENSHOT_DIR")?.let { directory ->
                File(File(directory).also { it.mkdirs() }, if (tablet) "tablet-layout-$layout.png" else "card-layout-$layout.png").outputStream().use {
                    compose.onNodeWithTag("layout").captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
                }
            }
        }
    }

    @Test fun showcaseSwipesAndLoops() {
        val samples = localCardPreviewVideos(listOf("时光代理人", "火柴盒大电影", "人性本兽", "魔女嘉莉"), "")
        val layout = mutableIntStateOf(23)
        var current: String? = null
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalCardPreviewMode provides true) {
                    Box(Modifier.size(420.dp, 300.dp).testTag("gallery")) {
                        HomeCardCollection(layout.intValue, samples, { null }, {}, onActiveVideo = { current = it.name })
                    }
                }
            }
        }
        for (id in 23..27) {
            compose.runOnIdle { layout.intValue = id }
            compose.waitForIdle()
            compose.runOnIdle { assertEquals(samples.first().name, current) }
            compose.onNodeWithTag("gallery").performTouchInput {
                val travel = when (id) {
                    23, 25 -> .36f
                    26 -> .44f
                    else -> .57f
                }
                swipe(androidx.compose.ui.geometry.Offset(width*.36f, height*.28f),
                    androidx.compose.ui.geometry.Offset(width*(.36f + travel), height*.28f), durationMillis=500)
            }
            compose.mainClock.advanceTimeBy(1200)
            compose.waitForIdle()
            compose.runOnIdle { assertEquals("layout $id", samples.last().name, current) }
        }
    }

    @Test fun sideInfoSwipesAndShrinkingSourceKeepsAValidSelection() {
        val samples = localCardPreviewVideos(listOf("时光代理人", "火柴盒大电影", "人性本兽", "魔女嘉莉"), "照片中的时光与故事。")
        val videos = mutableStateOf(samples)
        var active: String? = null
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalCardPreviewMode provides true) {
                    Box(Modifier.size(420.dp, 240.dp).testTag("swipe-card")) {
                        HomeCardCollection(5, videos.value, { null }, {}, onActiveVideo = { active = it.name })
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("swipe-card").performTouchInput { swipe(start = androidx.compose.ui.geometry.Offset(width * .8f, height * .2f), end = androidx.compose.ui.geometry.Offset(width * .25f, height * .2f), durationMillis = 600) }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(samples[1].name, active) }
        compose.runOnIdle { videos.value = samples.take(1) }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(samples[0].name, active) }
    }

    @Test fun cloverControlHasCircularButtonDimensions() {
        compose.setContent { MaterialTheme { CloverRoundControl({}, Modifier.testTag("clover"), Modifier.testTag("clover-face").background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape)) } }
        compose.onNodeWithTag("clover").assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)
        compose.onNodeWithTag("clover-face", useUnmergedTree = true).assertWidthIsEqualTo(42.dp).assertHeightIsEqualTo(42.dp)
        System.getenv("CATTV_UI_SCREENSHOT_DIR")?.let { directory ->
            File(File(directory).also { it.mkdirs() }, "clover-round-button.png").outputStream().use {
                compose.onNodeWithTag("clover").captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
    }
}
