package com.github.avbox.osc.ui

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.R
import com.github.avbox.osc.player.state.OpeningStyle
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.page.OpeningPicker
import com.github.avbox.osc.ui.page.labelRes
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h760dp-xhdpi", application = TestApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OpeningPickerTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()

    private fun text(id: Int) = compose.onNodeWithText(compose.activity.getString(id))

    private fun capture(name: String) {
        val directory = System.getenv("CATTV_UI_SCREENSHOT_DIR") ?: return
        File(directory, name + ".png").outputStream().use {
            compose.onNode(isDialog()).captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test fun oldPreferencesKeepTheirOriginalMeaning() {
        assertEquals(listOf(OpeningStyle.Original, OpeningStyle.Curtain, OpeningStyle.Tiles, OpeningStyle.Iris,
            OpeningStyle.Blinds, OpeningStyle.Cinema, OpeningStyle.Focus, OpeningStyle.Leak,
            OpeningStyle.Cat, OpeningStyle.Aurora, OpeningStyle.Warp, OpeningStyle.Ink, OpeningStyle.Shutter),
            (0..12).map(OpeningStyle::stored))
        val posters = listOf(OpeningStyle.Disc, OpeningStyle.Card, OpeningStyle.Reel)
        assertEquals(posters, (13..15).map(OpeningStyle::stored))
        assertEquals(posters, OpeningStyle.entries.filter { it.posterMotion })
        assertEquals(OpeningStyle.entries.size, OpeningStyle.entries.map { it.id }.distinct().size)
        assertEquals(OpeningStyle.Ink, OpeningStyle.stored(128))
        assertEquals(OpeningStyle.Ink.id, com.github.avbox.osc.player.state.DEFAULT_POSTER_TRANSITION)
        assertEquals(900, com.github.avbox.osc.player.state.DEFAULT_OPENING_MS)
    }

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h560dp-xhdpi")
    fun newOpeningsKeepPreviewAndConfirmationAccessibleOnSmallScreens() {
        var saved: Pair<OpeningStyle, Int>? = null
        compose.setContent {
            MaterialTheme {
                OpeningPicker(OpeningStyle.Original, 680, {}) { style, ms -> saved = style to ms }
            }
        }
        text(R.string.film_poster_motion).assertIsDisplayed()
        val samples = listOf(R.string.film_cat to 8, R.string.film_aurora to 9,
            R.string.film_warp to 10, R.string.film_ink to 11, R.string.film_shutter to 12,
            R.string.film_disc to 13, R.string.film_card to 14, R.string.film_reel to 15)
        for ((label, id) in samples) {
            text(label).performScrollTo().assertIsDisplayed().performClick()
            text(label).assertIsSelected()
            text(R.string.film_preview).assertIsDisplayed().assertIsEnabled()
            text(R.string.common_confirm).assertIsDisplayed()
            assertEquals(label, OpeningStyle.stored(id).labelRes())
        }
        compose.onNodeWithText("1200").performScrollTo().performClick()
        capture("opening-duration")
        val layout = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("1200", useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
        val number = layout.single()
        assertEquals(4, number.getLineEnd(0, visibleEnd = true))
        assertTrue("Last digit must fit inside the chip", number.getBoundingBox(3).right <= number.size.width + 1)
        text(R.string.film_preview).performClick()
        assertNull(saved)
        text(R.string.common_confirm).performClick()
        assertEquals(OpeningStyle.Reel to 1200, saved)
    }

    @Test fun selectingAndReplayingOnlySavesOnConfirm() {
        var result: Pair<OpeningStyle, Int>? = null
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme {
                OpeningPicker(OpeningStyle.Curtain, 680, dismiss = {}) { style, ms -> result = style to ms }
            }
        }
        fun settle() {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(400)
        }
        settle()
        text(R.string.film_curtain).assertIsSelected()
        text(R.string.film_screen).performScrollTo().performClick()
        settle()
        compose.onNodeWithText("900").performScrollTo().performClick()
        settle()
        text(R.string.film_screen).assertIsSelected()
        capture("opening-picker")
        text(R.string.film_focus).performScrollTo().performClick()
        settle()
        text(R.string.film_leak).performScrollTo().performClick()
        settle()
        text(R.string.film_preview).performClick()
        settle()
        assertNull(result)
        text(R.string.common_confirm).performClick()
        settle()
        assertEquals(OpeningStyle.Leak to 900, result)
    }

    @Test
    @Config(qualifiers = "zh-rCN-w800dp-h360dp-land-xhdpi")
    fun landscapeCanDisableOrCancelWithoutChangingSettings() {
        val open = mutableStateOf(true)
        compose.setContent {
            MaterialTheme {
                if (open.value) OpeningPicker(OpeningStyle.Cinema, 900, { open.value = false }) { _, _ ->
                    fail("Cancel must not apply changes")
                }
            }
        }
        text(R.string.film_screen).assertIsSelected()
        capture("opening-wide")
        text(R.string.film_original).performScrollTo().performClick()
        text(R.string.film_preview).assertIsNotEnabled()
        text(R.string.film_duration).assertDoesNotExist()
        text(R.string.common_cancel).assertIsDisplayed().performClick()
        compose.onNode(isDialog()).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "zh-rCN-w440dp-h260dp-land-xhdpi")
    fun shortSplitScreenCanReachAllChoicesAndApplyDuration() {
        var saved: Pair<OpeningStyle, Int>? = null
        compose.setContent {
            MaterialTheme {
                OpeningPicker(OpeningStyle.Cinema, 900, {}) { style, ms -> saved = style to ms }
            }
        }
        capture("opening-split")
        for (style in OpeningStyle.entries) {
            text(style.labelRes()).performScrollTo().assertIsDisplayed()
        }
        text(R.string.film_ink).performScrollTo().assertIsDisplayed().performClick()
        val duration = compose.onNodeWithText("1200")
        duration.performScrollTo().assertIsDisplayed().performClick()
        capture("opening-split-duration")
        text(R.string.common_confirm).assertIsDisplayed().performClick()
        assertEquals(OpeningStyle.Ink to 1200, saved)
    }
}
