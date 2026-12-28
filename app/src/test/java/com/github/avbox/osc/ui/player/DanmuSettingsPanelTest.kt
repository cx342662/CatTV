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
import com.github.avbox.osc.player.state.DanmuMatchStatus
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
    private val lookup = mutableStateOf(DanmuMatchStatus.IDLE)
    private val loaded = mutableIntStateOf(137)
    private var searched = false
    private var rematched = false
    private val sheet = DanmuSettingSheetState(
        config = { cfg.value },
        loadedCount = { loaded.intValue },
        matchStatus = { lookup.value },
        sourceLabel = { R.string.dm_builtin },
        onOpenSearch = { searched = true },
        onVisibilityChanged = { cfg.value = cfg.value.copy(open = it) },
        onShowInPipChanged = { cfg.value = cfg.value.copy(showInPip = it) },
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

    private fun arm64() {
        org.robolectric.shadows.ShadowVMRuntime.setIs64Bit(true)
        org.robolectric.util.ReflectionHelpers.setStaticField(
            android.os.Build::class.java, "SUPPORTED_64_BIT_ABIS", arrayOf("arm64-v8a"),
        )
    }

    @Test fun installedRuntimeCanRetryLocalSearchAfterOnlineError() {
        val path = System.getenv("CATTV_NODE_TEST_FILE")
        org.junit.Assume.assumeTrue(!com.github.avbox.osc.BuildConfig.BUNDLED_NODE && path != null)
        arm64()
        val app = compose.activity.applicationContext
        File(requireNotNull(path)).inputStream().buffered().use {
            com.github.avbox.osc.runtime.node.NodePackage.install(app, it, null) {}
        }
        val calls = mutableListOf<String>()
        val sheet = com.github.avbox.osc.player.state.DanmuSearchSheetState(
            episode = "第1集", searchWord = "云初令",
            search = { name, _, _ -> calls += name; error("HTTP 502") },
            searchLocal = { name ->
                calls += "local $name"
                listOf(com.github.avbox.osc.bean.DanmuSearchResult("云初令 第1集", "1", true))
            },
        ) {}
        val colors = scheme(false)
        compose.setContent {
            MaterialTheme(colorScheme = colors, typography = AVBoxTypography) {
                Box(Modifier.size(800.dp, 360.dp)) {
                    Image(painterResource(R.drawable.card_sample_b2), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    DanmuSearchSheet(sheet) {}
                }
            }
        }
        compose.waitUntil(5000) {
            compose.onAllNodesWithText(compose.activity.getString(R.string.dm_logvar_search)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("HTTP 502").assertIsDisplayed()
        text(R.string.dm_node_download).assertDoesNotExist()
        text(R.string.dm_logvar_search).performScrollTo().assertIsDisplayed()
        screenshot("local")
        text(R.string.dm_logvar_search).performClick()
        compose.onNodeWithText("云初令 第1集").assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf("云初令", "local 云初令"), calls) }
    }

    @Test fun missingLocalRuntimeOffersAnOptionalDownloadOnlyOnSupportedDevices() {
        arm64()
        loaded.intValue = 0
        lookup.value = DanmuMatchStatus.UNAVAILABLE
        display(800, 360)
        val button = R.string.dm_node_download
        if (com.github.avbox.osc.BuildConfig.BUNDLED_NODE) {
            text(button).assertDoesNotExist()
            return
        }
        compose.waitUntil(4000) {
            compose.onAllNodesWithText(compose.activity.getString(button)).fetchSemanticsNodes().isNotEmpty()
        }
        text(button).assertIsDisplayed().assertIsEnabled()
        text(R.string.dm_online_unavailable).assertIsDisplayed()
        screenshot("recovery")
        assertNull(com.github.avbox.osc.runtime.node.NodeTasks.status.value.first)
        compose.runOnIdle { loaded.intValue = 54 }
        text(button).assertDoesNotExist()
        text(R.string.dm_online_unavailable).assertDoesNotExist()
    }

    @Test fun offlineIsDistinctFromSearchingAndNoMatch() {
        loaded.intValue = 0
        lookup.value = DanmuMatchStatus.SEARCHING
        display(800, 360)
        text(R.string.dm_busy).assertIsDisplayed()
        text(R.string.dm_empty).assertDoesNotExist()
        compose.runOnIdle { lookup.value = DanmuMatchStatus.UNAVAILABLE }
        text(R.string.dm_online_unavailable).assertIsDisplayed()
        text(R.string.dm_empty).assertDoesNotExist()
        text(R.string.dm_rematch).performScrollTo().performClick()
        text(R.string.toast_danmu_not_found).assertDoesNotExist()
        compose.runOnIdle { lookup.value = DanmuMatchStatus.IDLE }
        text(R.string.dm_empty).assertIsDisplayed()
    }

    @Test fun effectsAreSelectableAcrossGroupsAndResetWithoutChangingTheSource() {
        display(800, 400, dark = true)
        text(R.string.dm_fx_tab).performClick()
        text(R.string.dm_fx_off).assertIsSelected()
        text(R.string.dm_fx_energy).performClick()
        val meteor = compose.onNodeWithContentDescription(compose.activity.getString(R.string.dm_fx_meteor))
        meteor.performScrollTo().performClick().assertIsSelected()
        screenshot("fx-energy")
        text(R.string.dm_fx_nature).performScrollTo().performClick()
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.dm_fx_drop)).performScrollTo().performClick()
        text(R.string.dm_fx_fun).performScrollTo().performClick()
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.dm_fx_cat))
            .performScrollTo().performClick().assertIsSelected()
        compose.runOnIdle { assertEquals("CAT", cfg.value.style.effects.mode.name) }
        text(R.string.dm_fx_scene).performScrollTo().performClick()
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.dm_fx_firework))
            .performScrollTo().performClick().assertIsSelected()
        compose.runOnIdle { assertEquals("FIREWORK", cfg.value.style.effects.mode.name) }
        text(R.string.dm_fx_mix).performScrollTo().performClick().assertIsSelected()
        text(R.string.dm_fx_strength).performScrollTo()
        compose.runOnIdle { assertEquals("MIX", cfg.value.style.effects.mode.name) }
        text(R.string.theme_reset).performClick()
        compose.runOnIdle { assertEquals(DanmuStyle(), cfg.value.style); assertFalse(rematched) }
    }

    @Test fun pictureInPictureOptInIsIndependentOfTheMainSwitch() {
        display(800, 400)
        val switches = compose.onAllNodes(isToggleable())
        text(R.string.dm_later).performScrollTo()
        text(R.string.danmu_show_in_pip).performScrollTo().assertIsDisplayed()
        screenshot("pip")
        switches[1].assertIsOff().performClick().assertIsOn()
        switches[0].performScrollTo().assertIsOn().performClick().assertIsOff()
        switches[1].performScrollTo().assertIsOn()
        compose.runOnIdle {
            assertFalse(cfg.value.open)
            assertTrue(cfg.value.showInPip)
            assertFalse(rematched || searched)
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
