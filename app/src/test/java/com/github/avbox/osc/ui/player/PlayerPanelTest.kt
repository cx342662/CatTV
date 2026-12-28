package com.github.avbox.osc.ui.player

import android.graphics.Bitmap
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.graphicsLayer
import androidx.media3.ui.SubtitleView
import com.github.avbox.osc.subtitle.widget.SimpleSubtitleView
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.semantics.SemanticsProperties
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

    @Test fun lockIndicatorFadesOnlyAfterLockAndDoesNotChangeSpeed() {
        val state = PlayerUiState()
        state.updateSpeedBoostValue(3f)
        state.updateSpeedBoostVisible(true)
        display { PlayerSpeedBoostHint(state) }
        val speed = compose.onNodeWithText("3.0x", substring = true)
        compose.mainClock.advanceTimeBy(3200)
        speed.assertIsDisplayed()
        compose.runOnIdle { state.boostLockReady = true }
        compose.mainClock.advanceTimeBy(300)
        speed.assertIsDisplayed().assertTextEquals("3.0x  " + compose.activity.getString(R.string.boost_lock_ready))
        compose.runOnIdle { state.boostLockReady = false; state.boostLocked = true }
        compose.waitForIdle()
        speed.assertIsDisplayed().assertTextEquals("3.0x  " + compose.activity.getString(R.string.boost_locked))
        compose.mainClock.advanceTimeBy(2200)
        speed.assertIsDisplayed()
        compose.mainClock.advanceTimeBy(800)
        speed.assertDoesNotExist()
        compose.runOnIdle {
            assertTrue(state.boostLocked)
            assertTrue(state.speedBoostVisible)
            assertEquals(3f, state.speedBoostValue, 0f)
            state.boostLocked = false
        }
        compose.mainClock.advanceTimeBy(400)
        speed.assertIsDisplayed()
        compose.runOnIdle { state.boostLocked = true }
        compose.mainClock.advanceTimeBy(700)
        speed.assertIsDisplayed().assertTextEquals("3.0x  " + compose.activity.getString(R.string.boost_locked))
        compose.runOnIdle { state.boostLocked = false; state.updateSpeedBoostVisible(false) }
        compose.mainClock.advanceTimeBy(400)
        speed.assertDoesNotExist()
    }

    @Test fun pictureOptionsFollowTheActiveDecoderAndBlockUnsupportedInput() {
        val mpv = mutableStateOf(true)
        val reason = mutableStateOf(PictureEffectUnavailableReason.None)
        val preset = mutableStateOf(PicturePreset.Original)
        display {
            Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                PictureParams(PictureParamsState(
                    preset.value, PictureProfile(), reason.value, "", false, false, 0f, false,
                    {}, {}, {}, { preset.value = it }, {}, { preset.value = PicturePreset.Original }, {}, mpv.value,
                ))
            }
        }
        text(R.string.player_picture_mpv).assertIsDisplayed()
        text(R.string.player_picture_preset_vivid).performClick().assertIsSelected()
        text(R.string.player_picture_preset_warm).assertDoesNotExist()
        text(R.string.player_picture_preset_custom).performClick()
        text(R.string.player_picture_saturation).assertExists()
        text(R.string.player_picture_temperature).assertDoesNotExist()
        text(R.string.player_picture_shadow).assertDoesNotExist()
        text(R.string.player_anime4k_title).assertDoesNotExist()
        compose.runOnIdle { mpv.value = false }
        text(R.string.player_picture_mpv).assertDoesNotExist()
        text(R.string.player_picture_temperature).assertExists()
        text(R.string.player_picture_shadow).assertExists()
        text(R.string.player_picture_preset_warm).performClick().assertIsSelected()
        compose.runOnIdle { reason.value = PictureEffectUnavailableReason.Hdr }
        text(R.string.player_picture_unavailable_hdr).assertIsDisplayed()
        text(R.string.player_picture_preset_vivid).assertDoesNotExist()
        text(R.string.player_picture_reset).performClick()
        compose.runOnIdle { assertEquals(PicturePreset.Original, preset.value) }
    }

    @Test fun morePanelHasSeparateActionsAndScrollablePlaybackAndPictureTabs() {
        val tab = mutableStateOf(ParamsTab.Playback)
        val corner = mutableStateOf(PlayerCorner())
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
                skipLookup = SkipLookup.NoData, corner = corner.value, updateCorner = { corner.value = it })
        }
        val header = text(R.string.player_menu_more).assertIsDisplayed()
        assertEquals(470.dp, header.getUnclippedBoundsInRoot().left)
        text(R.string.player_menu_subtitle).assertIsDisplayed()
        text(R.string.player_subtitle_search_entry).assertIsDisplayed()
        capture("more")
        text(R.string.player_corner_battery).performScrollTo().assertIsNotSelected().performClick().assertIsSelected()
        text(R.string.player_corner_progress).assertIsNotSelected().performClick().assertIsSelected()
        text(R.string.player_corner_clock).assertIsNotSelected().performClick()
        compose.runOnIdle { assertEquals(PlayerCorner(true, true, true), corner.value) }
        val pin = text(R.string.film_logo_pin)
        val labels = compose.activity.resources.getStringArray(R.array.film_logo_positions)
        pin.performScrollTo().assertIsOff().performClick().assertIsOn()
        compose.onNodeWithText(labels.first()).performScrollTo().assertIsSelected()
        for (position in PlayerLogoPosition.entries) {
            compose.onNodeWithText(labels[position.id]).performScrollTo().performClick().assertIsSelected()
            compose.runOnIdle {
                assertEquals(PlayerCorner(true, true, true, true, position), corner.value)
            }
        }
        capture("logo-position")
        pin.performScrollTo().performClick().assertIsOff()
        compose.onNodeWithText(labels.last()).assertDoesNotExist()
        pin.performClick().assertIsOn()
        compose.onNodeWithText(labels.last()).performScrollTo().assertIsSelected()
        text(R.string.player_info).performScrollTo().assertIsDisplayed()
        text(R.string.player_menu_picture).performClick()
        compose.runOnIdle { assertEquals(ParamsTab.Picture, tab.value) }
        text(R.string.player_menu_params).performClick()
        text(R.string.player_subtitle_search_entry).assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(listOf("closed", "search"), events)
    }

    @Test fun pinnedTitleUsesChosenCornerInLandscape() = checkLogoPosition()

    @Test
    @Config(qualifiers = "zh-rCN-w360dp-h800dp-port-xhdpi")
    fun pinnedTitleUsesChosenCornerInPortrait() = checkLogoPosition()

    @Test
    @Config(qualifiers = "zh-rCN-w1200dp-h800dp-land-mdpi")
    fun pinnedTitleUsesChosenCornerOnTablet() = checkLogoPosition()

    private fun checkLogoPosition() {
        val state = PlayerUiState().apply {
            featureTitle = "Test Film"
            featureLogoUrls = listOf("android.resource://" + compose.activity.packageName + "/" + R.drawable.card_sample_b2)
        }
        val corner = mutableStateOf(PlayerCorner())
        val badgeHeight = mutableStateOf(0)
        display {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                PlayerPinnedLogo(state, corner.value, badgesPx = badgeHeight.value)
            }
        }
        val logo = compose.onNodeWithContentDescription(state.featureTitle)
        fun bounds() = logo.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        logo.assertDoesNotExist()
        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertEquals(PlayerLogoPosition.TopLeft, PlayerLogoPosition.stored(-1))
        val margins = PlayerLogoPosition.entries.map { position ->
            assertEquals(position, PlayerLogoPosition.stored(position.id))
            compose.runOnIdle { corner.value = PlayerCorner(persistentLogo = true, logoPosition = position) }
            val bounds = bounds()
            val left = position == PlayerLogoPosition.TopLeft || position == PlayerLogoPosition.BottomLeft
            val top = position == PlayerLogoPosition.TopLeft || position == PlayerLogoPosition.TopRight
            assertTrue(if (left) bounds.right < screen.center.x else bounds.left > screen.center.x)
            assertTrue(if (top) bounds.bottom < screen.center.y else bounds.top > screen.center.y)
            val x = if (left) bounds.left - screen.left else screen.right - bounds.right
            val y = if (top) bounds.top - screen.top else screen.bottom - bounds.bottom
            assertTrue(x > 0 && y > 0 && bounds.width > 0 && bounds.height > 0)
            listOf(x, y, bounds.width, bounds.height)
        }
        for (values in margins.drop(1)) {
            values.zip(margins.first()).forEach { (actual, expected) -> assertEquals(expected, actual, 1f) }
        }
        compose.runOnIdle { corner.value = corner.value.copy(logoPosition = PlayerLogoPosition.TopRight) }
        val original = bounds()
        compose.runOnIdle { corner.value = corner.value.copy(clock = true, battery = true, progress = true) }
        assertEquals(original, bounds())
        compose.runOnIdle { state.updateSysTime("12:34") }
        val withClock = bounds()
        assertTrue(withClock.top > original.top)
        compose.runOnIdle { state.updateSysTime(""); state.updateBatteryPercent(65) }
        assertEquals(withClock, bounds())
        compose.runOnIdle { state.updateDuration(120_000) }
        val withProgress = bounds()
        assertTrue(withProgress.top > withClock.top)
        assertEquals(original.right, withProgress.right, 1f)
        assertEquals(original.size, withProgress.size)
        compose.runOnIdle { state.updateBatteryPercent(-1); state.updateDuration(0) }
        assertEquals(original, bounds())
        compose.runOnIdle {
            corner.value = corner.value.copy(logoPosition = PlayerLogoPosition.TopLeft)
            badgeHeight.value = original.top.toInt() + 20
        }
        assertTrue(bounds().top >= badgeHeight.value)
        compose.runOnIdle { badgeHeight.value = 0 }
        assertEquals(original.top, bounds().top, 1f)
        compose.runOnIdle { state.updatePreviewMode(true) }
        logo.assertDoesNotExist()
        compose.runOnIdle { state.updatePreviewMode(false); state.featureLogoUrls = emptyList() }
        logo.assertDoesNotExist()
    }

    @Test fun pinnedLogoHidesForControlsAndDrawersAndReturnsAfterDismissal() {
        val state = PlayerUiState().apply {
            featureTitle = "Pinned Film"
            featureLogoUrls = listOf("android.resource://${compose.activity.packageName}/${R.drawable.card_sample_b2}")
        }
        display {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                PlayerPinnedLogo(state, PlayerCorner(persistentLogo = true))
            }
        }
        val logo = compose.onNodeWithContentDescription(state.featureTitle)
        val original = logo.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { state.updateControlsVisible(true) }
        logo.assertDoesNotExist()
        compose.runOnIdle { state.updateControlsVisible(false); state.updateTopLeftVisible(true) }
        logo.assertDoesNotExist()
        compose.runOnIdle { state.updateTopLeftVisible(false); state.updateTopRightVisible(true) }
        logo.assertDoesNotExist()
        compose.runOnIdle { state.updateTopRightVisible(false); state.episodeSheetOpen = true }
        logo.assertDoesNotExist()
        compose.runOnIdle { state.episodeSheetOpen = false }
        compose.mainClock.advanceTimeBy((PLAYER_OUT_MS + PLAYER_IN_MS + 64).toLong())
        assertEquals(original, logo.assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
    }

    @Test fun controlBarTitleUsesFixedLogoSizeAndFallsBackToText() {
        val title = "Control bar film"
        val local = "android.resource://${compose.activity.packageName}/${R.drawable.card_sample_b2}"
        val candidates = mutableStateOf(listOf("android.resource://missing.example/0", local))
        display { PlaybackFeatureTitle(title, candidates.value) }
        compose.waitUntil(5000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            compose.onAllNodesWithContentDescription(title).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription(title).assertIsDisplayed()
            .assertWidthIsEqualTo(172.dp).assertHeightIsEqualTo(36.dp)
        compose.onNodeWithText(title).assertDoesNotExist()
        compose.runOnIdle { candidates.value = emptyList() }
        compose.onNodeWithContentDescription(title).assertDoesNotExist()
        compose.onNodeWithText(title).assertIsDisplayed()
    }

    @Test fun subtitlesRemainAnchoredOnWidePhone() = checkPlayerViewport("phone")

    @Test
    @Config(qualifiers = "zh-rCN-w360dp-h800dp-port-xhdpi")
    fun subtitlesRemainAnchoredInPortrait() = checkPlayerViewport("portrait")

    @Test
    @Config(qualifiers = "zh-rCN-w1200dp-h800dp-land-mdpi")
    fun subtitlesRemainAnchoredOnTablet() = checkPlayerViewport("tablet")

    private fun checkPlayerViewport(device: String) {
        val state = PlayerUiState().apply {
            updateSysTime("23:07:45")
            updateBatteryPercent(69)
            updateDuration(40000)
            updatePosition(12000)
            updateBufferedPercent(54)
        }
        val external = SimpleSubtitleView(compose.activity).apply {
            gravity = Gravity.CENTER
            setTextColor(android.graphics.Color.WHITE)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            text = "再出发的时候，天已经亮了。"
            layoutParams = ViewGroup.LayoutParams(-1, -2)
        }
        val exo = SubtitleView(compose.activity)
        val zoom = mutableStateOf(1f)
        val placement = mutableStateOf(SubtitleLayout(if (device == "tablet") 26 else 16))
        display {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                Image(painterResource(R.drawable.card_sample_b2), null,
                    Modifier.fillMaxSize().graphicsLayer { scaleX = zoom.value; scaleY = zoom.value },
                    contentScale = ContentScale.Crop)
                SubtitleViewport(external, exo, placement.value, false)
                PlayerStatusOverlay(state, PlayerCorner(clock = true))
            }
        }
        fun bounds(view: View): android.graphics.Rect {
            val xy = IntArray(2)
            view.getLocationInWindow(xy)
            return android.graphics.Rect(xy[0], xy[1], xy[0] + view.width, xy[1] + view.height)
        }
        val viewport = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val corner = compose.onNodeWithText("23:07:45").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(corner.right < viewport.right && corner.right > viewport.width * .85f)
        assertTrue(corner.top >= 0 && corner.bottom < viewport.height * .2f)
        val before = bounds(external)
        val internalBefore = bounds(exo)
        val assBefore = bounds(requireNotNull(external.assLayer))
        assertTrue(before.height() > 0 && before.top > viewport.height * .65f && before.bottom < viewport.bottom)
        assertEquals(internalBefore, assBefore)
        assertTrue(internalBefore.width() > viewport.width * .8f)
        capture("viewport-" + device)
        compose.runOnIdle {
            state.updateVideoRect(VideoRect(-700, -300, 3200, 1900))
            zoom.value = 1.8f
        }
        compose.waitForIdle()
        assertEquals(before, bounds(external))
        assertEquals(internalBefore, bounds(exo))
        assertEquals(assBefore, bounds(requireNotNull(external.assLayer)))
        assertEquals(corner, compose.onNodeWithText("23:07:45").fetchSemanticsNode().boundsInRoot)
        if (device == "phone") capture("viewport-zoom")
        compose.runOnIdle { placement.value = placement.value.copy(vertical = -.1f, horizontal = .05f) }
        compose.waitForIdle()
        assertTrue(bounds(external).bottom < before.bottom)
        assertTrue(bounds(external).centerX() > before.centerX())
    }

    @Test fun cornerTracksRealAndPreviewProgressAndHidesUnavailableValues() {
        val state = PlayerUiState().apply {
            updateSysTime("23:07:45")
            updateBatteryPercent(69)
            updateDuration(40000)
            updatePosition(12000)
            updateBufferedPercent(54)
        }
        val options = mutableStateOf(PlayerCorner(clock = true))
        display {
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
                PlayerStatusOverlay(state, options.value)
            }
        }
        val meter = compose.onNodeWithContentDescription(compose.activity.getString(R.string.player_corner_progress))
        fun value() = meter.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        compose.onNodeWithText("69%").assertDoesNotExist()
        compose.runOnIdle { options.value = options.value.copy(battery = true) }
        compose.onNodeWithText("69%").assertIsDisplayed()
        compose.onNodeWithText("23:07:45").assertIsDisplayed()
        meter.assertDoesNotExist()
        compose.runOnIdle { options.value = options.value.copy(progress = true) }
        assertTrue(meter.getUnclippedBoundsInRoot().left > 500.dp)
        assertTrue(meter.getUnclippedBoundsInRoot().top < 45.dp)
        assertEquals(.30f, value(), .001f)
        capture("corner")
        // Sample the original padding, safely outside the glyphs and the progress line.
        val batteryBounds = compose.onNodeWithText("69%").fetchSemanticsNode().boundsInRoot
        val sampleX = batteryBounds.left.toInt() - with(compose.density) { 6.dp.roundToPx() }
        val sampleY = batteryBounds.center.y.toInt()
        fun picturePixel() = compose.onRoot().captureToImage().asAndroidBitmap().getPixel(sampleX, sampleY)
        val visiblePixel = picturePixel()
        compose.runOnIdle {
            state.updateDragging(true)
            state.updateSeekPreviewPositionMs(35000L)
            options.value = options.value.copy(clock = false)
        }
        compose.onNodeWithText("23:07:45").assertDoesNotExist()
        assertEquals(.875f, value(), .001f)
        compose.runOnIdle { state.updateDuration(0); state.updateBatteryPercent(-1) }
        meter.assertDoesNotExist()
        compose.onNodeWithText("69%").assertDoesNotExist()
        compose.runOnIdle {
            state.updateDuration(40000)
            state.updateBatteryPercent(69)
            options.value = PlayerCorner(false, false, false)
        }
        meter.assertDoesNotExist()
        compose.onNodeWithText("69%").assertDoesNotExist()
        assertEquals("The corner must not dim the picture", picturePixel(), visiblePixel)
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
