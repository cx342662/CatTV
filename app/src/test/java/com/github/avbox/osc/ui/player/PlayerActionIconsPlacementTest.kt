package com.github.avbox.osc.ui.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.ui.ComposeTestActivity
import com.github.avbox.osc.R
import com.github.avbox.osc.player.PlaybackSpeed
import com.github.avbox.osc.player.state.PlayerActions
import com.github.avbox.osc.player.state.PlayerUiState
import com.github.avbox.osc.testing.TestApplication
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.math.abs

private class NoopPlacementActions : PlayerActions {
    override fun toggleControls() = Unit
    override fun keepControlsAlive() = Unit
    override fun onNextClicked() = Unit
    override fun onPreClicked() = Unit
    override fun onPlayPauseClicked() = Unit
    override fun onScaleClicked() = Unit
    override fun onScaleLongClicked() = Unit
    override fun onSpeedClicked() = Unit
    override fun onSpeedLongClicked() = Unit
    override fun onPlayerClicked() = Unit
    override fun onPlayerLongClicked() = Unit
    override fun onTimeStartClicked() = Unit
    override fun onTimeStartLongClicked() = Unit
    override fun onTimeEndClicked() = Unit
    override fun onTimeEndLongClicked() = Unit
    override fun onTimeResetClicked() = Unit
    override fun onEpisodeClicked() = Unit
    override fun onCastClicked() = Unit
    override fun onSubtitleClicked() = Unit
    override fun onSubtitleLongClicked() = Unit
    override fun onAudioTrackClicked() = Unit
    override fun onVideoTrackClicked() = Unit
    override fun onDanmuSettingClicked() = Unit
    override fun onDanmuSettingLongClicked() = Unit
    override fun onDanmuSearchClicked() = Unit
    override fun onDanmuSearchLongClicked() = Unit
    override fun onRotateClicked() = Unit
    override fun onParamsClicked() = Unit
    override fun onInfoOsdClicked() = Unit
    override fun onBackClicked() = Unit
    override fun onLockClicked() = Unit
    override fun onParseSelected(position: Int) = Unit
    override fun onSeekStarted() = Unit
    override fun onSeekPreview(progress: Int) = Unit
    override fun onSeekFinished(progress: Int) = Unit
    override fun onSeekCancelled() = Unit
    override fun onSeekStep(dir: Int) = Unit
    override fun onSeekRelative(deltaMs: Long) = Unit
    override fun refreshSystemInfo() = Unit
    override fun hideSeekHint() = Unit
    override fun hideSlideHint() = Unit
}

private fun visibleChromeState(): PlayerUiState = PlayerUiState().apply {
    updateTopLeftVisible(true)
    updateTopRightVisible(true)
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = TestApplication::class)
class PlayerActionIconsPlacementTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComposeTestActivity>()

    @Test
    @Config(qualifiers = "w720dp-h360dp-land-xhdpi")
    fun speedLabelMatchesTheRestoredChoiceWithoutRoundingQuarterSteps() {
        val ui = PlayerUiState()
        rule.setContent { CinemaBottomActions(ui, NoopPlacementActions()) }
        for (rate in listOf(1.25, 1.75, .75, 1.0)) {
            rule.runOnIdle { PlaybackSpeed.sync(org.json.JSONObject().put("sp", rate), ui, null) }
            rule.onNodeWithText("${rate}x").assertIsDisplayed()
        }
    }

    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w800dp-h400dp-land-xxhdpi")
    fun cinemaActionsKeepRequiredOrderAndSinglePipEntry() {
        var pipClicked = false
        rule.setContent {
            Column(Modifier.size(640.dp, 160.dp).background(androidx.compose.ui.graphics.Color.Black).testTag("cinemaActions")) {
                CinemaTopActions(NoopPlacementActions(), { pipClicked = true })
                CinemaBottomActions(PlayerUiState(), NoopPlacementActions())
            }
        }
        rule.waitForIdle()
        val labels = listOf(R.string.common_cast, R.string.player_picture_in_picture, R.string.player_menu_danmu,
            R.string.player_menu_audio_track, R.string.player_menu_video_track).map { rule.activity.getString(it) }
        val positions = labels.map { rule.onNodeWithContentDescription(it, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center.x }
        assertTrue(positions.zipWithNext().all { (left, right) -> left < right })
        rule.onNodeWithContentDescription(labels[1], useUnmergedTree = true).performClick()
        assertTrue(pipClicked)
        val speed = rule.onNodeWithText("1.0x").fetchSemanticsNode().boundsInRoot.center.x
        val timer = rule.onNodeWithContentDescription(rule.activity.getString(R.string.detail_stop_timer), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center.x
        val episodes = rule.onNodeWithContentDescription(rule.activity.getString(R.string.detail_episodes), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center.x
        val settings = rule.onNodeWithContentDescription(rule.activity.getString(R.string.player_menu_more), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center.x
        assertTrue(speed < timer && timer < episodes && episodes < settings)
        System.getenv("CATTV_UI_SCREENSHOT_DIR")?.let { directory ->
            val file = java.io.File(java.io.File(directory).also { it.mkdirs() }, "cinema-action-rows.png")
            file.outputStream().use { rule.onNodeWithTag("cinemaActions").captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test
    @Config(qualifiers = "w840dp-h1280dp-port-xxhdpi")
    fun portraitLargeScreenSpreadsActionIconsAcrossBottomBar() {
        rule.setContent {
            Box(
                Modifier
                    .fillMaxSize()
                    .testTag("root"),
            ) {
                PlayerBottomBar(visibleChromeState(), NoopPlacementActions())
            }
        }
        rule.mainClock.advanceTimeBy(2000)
        rule.waitForIdle()
        val width = rule.onNodeWithTag("root").fetchSemanticsNode().size.width.toFloat()
        val castCenter = rule
            .onNodeWithContentDescription(castLabel(), useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.center.x
        val videoCenter = rule
            .onNodeWithContentDescription(videoLabel(), useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.center.x
        assertTrue(
            "投屏图标必须落在底部图标行左端, 实际 x=$castCenter / 屏宽=$width",
            castCenter < width * 0.35f,
        )
        assertTrue(
            "视频轨图标必须落在底部图标行右端, 实际 x=$videoCenter / 屏宽=$width",
            videoCenter > width * 0.65f,
        )
        val videoWidth = rule
            .onNodeWithContentDescription(videoLabel(), useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.width
        val moreWidth = rule
            .onNodeWithContentDescription(moreLabel(), useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.width
        assertTrue(
            "功能图标必须与底部动作行图标等大, 实际 $videoWidth vs $moreWidth",
            abs(videoWidth - moreWidth) <= moreWidth * 0.15f,
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1280dp-port-xxhdpi")
    fun portraitLargeScreenLeavesTopBarWithoutActionIcons() {
        rule.setContent {
            Box(
                Modifier
                    .fillMaxSize()
                    .testTag("root"),
            ) {
                PlayerTopBar(visibleChromeState(), NoopPlacementActions())
            }
        }
        rule.mainClock.advanceTimeBy(2000)
        rule.waitForIdle()
        rule.onNodeWithContentDescription(castLabel(), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1280dp-h840dp-land-xxhdpi")
    fun landscapeLargeScreenKeepsActionIconsInTopBar() {
        rule.setContent {
            Box(
                Modifier
                    .fillMaxSize()
                    .testTag("root"),
            ) {
                PlayerTopBar(visibleChromeState(), NoopPlacementActions())
            }
        }
        rule.mainClock.advanceTimeBy(2000)
        rule.waitForIdle()
        rule.onNodeWithContentDescription(castLabel(), useUnmergedTree = true).assertExists()
    }

    private fun castLabel(): String = rule.activity.getString(R.string.common_cast)

    private fun videoLabel(): String = rule.activity.getString(R.string.player_menu_video_track)

    private fun moreLabel(): String = rule.activity.getString(R.string.player_menu_more)
}
