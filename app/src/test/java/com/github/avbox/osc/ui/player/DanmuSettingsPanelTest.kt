package com.github.avbox.osc.ui.player

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.R
import com.github.avbox.osc.player.state.DanmuSettingSheetState
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.ComposeTestActivity
import com.github.avbox.osc.ui.theme.AVBoxTypography
import com.github.avbox.osc.ui.theme.DefaultPaletteStyle
import com.github.avbox.osc.util.DanmuColor
import com.github.avbox.osc.util.DanmuSettingsConfig
import com.github.avbox.osc.util.DanmuStyle
import com.materialkolor.dynamicColorScheme
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w800dp-h400dp-land-xhdpi", application = TestApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DanmuSettingsPanelTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()
    private val cfg = mutableStateOf(DanmuSettingsConfig(true, DanmuStyle(), ""))
    private val offset = mutableIntStateOf(0)
    private var searched = false
    private var rematched = false
    private val sheet = DanmuSettingSheetState(
        config = { cfg.value },
        loadedCount = { 137 },
        sourceLabel = { R.string.dm_builtin },
        onOpenSearch = { searched = true },
        onStyleChanged = { cfg.value = cfg.value.copy(style = it) },
        onReset = { cfg.value = cfg.value.copy(style = DanmuStyle()); offset.intValue = 0 },
        onOrderChanged = { cfg.value = cfg.value.copy(autoOrder = it) },
        onOffsetChanged = { offset.intValue = it },
        offsetMs = { offset.intValue },
        onRematch = { rematched = true; it(false) },
    )

    private fun scheme(dark: Boolean) = dynamicColorScheme(
        seedColor = Color(0xFF515E8E), isDark = dark, style = DefaultPaletteStyle,
    )

    private fun display(width: Int, height: Int, fontScale: Float = 1f, dark: Boolean = false) {
        val colors = scheme(dark)
        compose.setContent {
            MaterialTheme(colorScheme = colors, typography = AVBoxTypography) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    Box(Modifier.size(width.dp, height.dp)) {
                        Image(painterResource(R.drawable.card_sample_b2), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        DanmuSettingSheet(sheet) {}
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
    }

    private fun text(id: Int) = compose.onNodeWithText(compose.activity.getString(id))
    private fun screenshot(name: String) {
        val dir = System.getenv("CATTV_UI_SCREENSHOT_DIR") ?: return
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File(File(dir).apply { mkdirs() }, "danmu-$name.png").outputStream().use {
            image.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test fun landscapePanelStaysAtEndAndControlsAreIndependent() {
        display(800, 400)
        compose.onNodeWithText(compose.activity.getString(R.string.dm_source_count,
            compose.activity.getString(R.string.dm_builtin), 137)).assertIsDisplayed()
        assertTrue(text(R.string.danmu_settings).getUnclippedBoundsInRoot().left > 390.dp)
        screenshot("display")
        text(R.string.dm_bottom).assertIsDisplayed().performClick()
        text(R.string.dm_scrolling).performClick()
        compose.runOnIdle {
            assertTrue(cfg.value.style.bottom && cfg.value.style.top)
            assertFalse(cfg.value.style.scrolling)
        }
        text(R.string.dm_later).performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(500, offset.intValue) }
        text(R.string.dm_earlier).performClick()
        compose.runOnIdle { assertEquals(0, offset.intValue) }
        text(R.string.dm_rematch).performScrollTo().performClick()
        text(R.string.toast_danmu_not_found).assertExists()
        compose.runOnIdle { assertTrue(rematched) }
        text(R.string.player_menu_search_danmu).performScrollTo().assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(600)
        compose.runOnIdle { assertTrue(searched) }
    }

    @Test fun bothThemesUseOnSurfaceInkAndRevealSomeOfTheVideo() {
        val light = scheme(false)
        val dark = scheme(true)
        val background = mutableStateOf(Color.Black)
        val palette = mutableStateOf(light)
        compose.setContent {
            MaterialTheme(colorScheme = palette.value) {
                Box(Modifier.size(100.dp).background(background.value)) {
                    PlayerPanelSurface(Modifier.fillMaxSize()) {
                        assertEquals(palette.value.onSurface, LocalContentColor.current)
                    }
                }
            }
        }
        fun sample(): Int {
            val b = compose.onRoot().captureToImage().asAndroidBitmap()
            return android.graphics.Color.green(b.getPixel(b.width / 2, b.height / 2))
        }
        for (theme in listOf(light, dark)) {
            compose.runOnIdle { palette.value = theme; background.value = Color.Black }
            val overBlack = sample()
            compose.runOnIdle { background.value = Color.White }
            assertTrue(sample() - overBlack in 12..60)
        }
    }

    @Test fun darkLandscapeHasBothSearchActionsOnTheFirstScreen() {
        display(800, 360, dark = true)
        screenshot("dark")
        for (label in listOf(R.string.player_menu_search_danmu, R.string.dm_rematch)) {
            val action = text(label).assertIsDisplayed()
            assertTrue(action.getUnclippedBoundsInRoot().bottom <= 352.dp)
        }
    }

    @Test fun smallLandscapeLargeFontCanReachLastStyleAndSourceSettings() {
        display(568, 280, 1.4f)
        text(R.string.dm_style).assertIsDisplayed().performClick()
        text(R.string.dm_gradient).performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(DanmuColor.GRADIENT, cfg.value.style.color) }
        screenshot("large")
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.dm_horizontal))
            .performScrollTo().assertIsDisplayed().performSemanticsAction(SemanticsActions.SetProgress) { it(32f) }
        compose.runOnIdle { assertEquals(32, cfg.value.style.horizontalGap) }
        text(R.string.theme_reset).performClick()
        compose.runOnIdle { assertEquals(DanmuStyle(), cfg.value.style) }
        text(R.string.dm_sources).performClick()
        text(R.string.danmu_auto_custom).performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, cfg.value.autoOrder) }
        text(R.string.dm_choose).performScrollTo().assertIsDisplayed()
        text(R.string.danmu_match_entry).performScrollTo().assertIsDisplayed()
    }

    @Test fun inlinePlayerCanScrollToTimingButtons() {
        display(320, 180, 1.2f)
        text(R.string.dm_earlier).performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(-500, offset.intValue) }
        text(R.string.dm_style).performScrollTo().assertIsDisplayed().performClick()
        text(R.string.dm_horizontal).performScrollTo().assertIsDisplayed()
        text(R.string.common_done).performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "zh-rCN-w360dp-h800dp-port-xhdpi")
    fun portraitPanelOpensAtBottomAndKeepsTabsAccessible() {
        display(360, 800)
        assertTrue(text(R.string.danmu_settings).getUnclippedBoundsInRoot().top > 140.dp)
        text(R.string.dm_sources).performClick()
        text(R.string.dm_choose).assertIsDisplayed()
        screenshot("sources")
        text(R.string.dm_style).performClick()
        text(R.string.dm_sample).assertIsDisplayed()
        text(R.string.dm_gradient).performClick()
        screenshot("style")
        text(R.string.dm_display).performClick()
        text(R.string.common_done).assertIsDisplayed()
        text(R.string.player_menu_search_danmu).assertIsDisplayed()
    }
}
