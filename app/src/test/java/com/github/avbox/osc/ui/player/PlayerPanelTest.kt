package com.github.avbox.osc.ui.player

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.R
import com.github.avbox.osc.player.SkipLookup
import com.github.avbox.osc.player.effect.*
import com.github.avbox.osc.player.state.*
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.ComposeTestActivity
import com.github.avbox.osc.ui.theme.AVBoxTypography
import com.github.avbox.osc.ui.theme.DefaultPaletteStyle
import com.materialkolor.dynamicColorScheme
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w800dp-h360dp-land-xhdpi", application = TestApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlayerPanelTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()

    private fun display(dark: Boolean = false, content: @Composable () -> Unit) {
        val colors = dynamicColorScheme(seedColor = Color(0xFF515E8E), isDark = dark, style = DefaultPaletteStyle)
        compose.setContent {
            MaterialTheme(typography = AVBoxTypography, colorScheme = colors) {
                Box(Modifier.fillMaxSize()) {
                    Image(painterResource(R.drawable.card_sample_b2), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    content()
                }
            }
        }
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
    }

    private fun text(id: Int) = compose.onNodeWithText(compose.activity.getString(id))

    private fun capture(name: String) {
        val dir = System.getenv("CATTV_UI_SCREENSHOT_DIR") ?: return
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(File(dir).apply { mkdirs() }, "$name.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test fun morePanelHasSeparateActionsAndScrollablePlaybackAndPictureTabs() {
        val tab = mutableStateOf(ParamsTab.Playback)
        val events = mutableListOf<String>()
        val sheet = ParamsSheetState(
            speed = ParamsChoice(listOf("0.5", "1.0", "1.5", "2.0"), 1) {},
            player = ParamsChoice(listOf("Media3", "MPV", "自动（Media3 优先）"), 0) {},
            scale = ParamsChoice(listOf("自动", "16:9"), 0) {},
            picture = PictureParamsState(PicturePreset.Original, PictureProfile(), PictureEffectUnavailableReason.None,
                "", false, false, 0f, false, {}, {}, {}, {}, {}, {}, {}),
            timeStartText = "", timeEndText = "", onSetTimeStart = {}, onSetTimeEnd = {}, onResetTime = {}, onSearchDanmu = null,
        )
        val decode = ParamsChoice(listOf("硬解码", "软解码"), 0) {}
        display {
            PlayerParamsSheet(sheet, decode, tab.value, { tab.value = it }, false, {}, { events.add("closed") },
                onSubtitle = { events.add("subtitles") }, onSubtitleSearch = { events.add("search") },
                skipLookup = SkipLookup.NoData)
        }
        val header = text(R.string.player_menu_more).assertIsDisplayed()
        assertEquals(470.dp, header.getUnclippedBoundsInRoot().left)
        text(R.string.player_menu_subtitle).assertIsDisplayed()
        text(R.string.player_subtitle_search_entry).assertIsDisplayed()
        capture("more")
        text(R.string.player_info).performScrollTo().assertIsDisplayed()
        text(R.string.player_menu_picture).performClick()
        compose.runOnIdle { assertEquals(ParamsTab.Picture, tab.value) }
        text(R.string.player_menu_params).performClick()
        text(R.string.player_subtitle_search_entry).assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(listOf("closed", "search"), events)
    }

    @Test fun darkSpeedPickerKeepsSelectionVisibleAndDismissesOnChoice() {
        var picked = -1
        var dismissed = 0
        val options = SelectDialogState("倍速", listOf("0.5x", "1.0x", "1.25x", "1.5x", "2.0x"), 1) { picked = it }
        display(dark = true) { PlayerSelectDialog(options) { dismissed++ } }
        text(R.string.common_done).assertIsDisplayed()
        compose.onNodeWithText("1.0x").assertIsSelected().assertIsDisplayed()
        capture("speed-dark")
        compose.onNodeWithText("1.5x").performClick()
        compose.waitForIdle()
        assertEquals(3, picked)
        assertEquals(1, dismissed)
    }
}
