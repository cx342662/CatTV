package com.github.avbox.osc.ui.music

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.R
import com.github.avbox.osc.player.PlaybackStopTimerState
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.ComposeTestActivity
import com.github.avbox.osc.ui.DetailDefaults
import com.github.avbox.osc.ui.theme.AVBoxTypography
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(
    sdk = [35], application = TestApplication::class, qualifiers = "zh-rCN-w360dp-h800dp-port-xhdpi",
    shadows = [DetailDefaults::class], instrumentedPackages = ["com.github.avbox.osc.util"],
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MusicPlayerScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()

    private val state = MusicPlayerState()
    private val tracks = listOf("晨雾邮局", "纸上潮汐", "港口的猫", "半格月光", "借一盏渔火", "南岸来信")
    private val lines = listOf(
        LyricLine(64_000L, "我把小小的海装进信封"),
        LyricLine(71_500L, "等你拆开时正好涨潮"),
    )

    private fun select(index: Int) {
        state.applyMeta(
            title = "林序", subtitle = tracks[index], sourceName = "海边手记",
            artwork = "", queue = tracks, queueIndex = index, seedKey = tracks[index],
        )
    }

    private fun render(onImport: () -> Unit = {}, onRemove: () -> Unit = {}, onPaste: (String) -> Unit = {},
                       useCover: Boolean = false, onTimer: (Long?) -> Unit = {}) {
        select(1)
        state.beginLyric("sample")
        state.applyLyric("sample", lines)
        state.applyTick(68_000L, 223_000L, buffering = false, playing = true)
        compose.setContent {
            MaterialTheme(typography = AVBoxTypography) {
                MusicPlayerScreen(
                    state = state,
                    onBack = {},
                    onTogglePlay = { state.updatePlaying(!state.playing) },
                    onPrevious = { select(state.queueIndex - 1) },
                    onNext = { select(state.queueIndex + 1) },
                    onSeek = state::updatePosition,
                    onSelectQueue = ::select,
                    onCyclePlayMode = { state.updatePlayMode(state.playMode.toggled()) },
                    onToggleCoverStyle = { state.updateImmersive(!state.immersive) },
                    onToggleCollect = { state.updateCollected(!state.collected) },
                    onCast = {},
                    onTimer = onTimer,
                    onImportLyrics = onImport, onRemoveLyrics = onRemove,
                    onPasteLyrics = onPaste,
                    artworkPreview = if (useCover) null else painterResource(R.drawable.card_sample_p1),
                )
            }
        }
        compose.waitForIdle()
    }

    private fun button(id: Int) = compose.onNodeWithContentDescription(compose.activity.getString(id))

    private fun checkControls() {
        val controls = listOf(state.playMode.labelRes, R.string.music_previous, R.string.common_pause,
            R.string.music_next, R.string.music_queue).map {
            button(it).assertIsDisplayed().assertHasClickAction().fetchSemanticsNode().boundsInRoot
        }
        assertTrue(controls.zipWithNext().all { (left, right) -> left.right <= right.left })
        assertEquals((controls.first().center.x + controls.last().center.x) / 2, controls[2].center.x, 1.1f)
        val timer = button(R.string.music_sleep_timer).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val star = button(R.string.common_collect).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(timer.right <= star.left)
    }

    @Test fun sleepTimerAppliesOnceSurvivesTrackChangeAndCanBeCancelled() {
        val changes = mutableListOf<Long?>()
        try {
            render(onTimer = { minutes ->
                changes.add(minutes)
                PlaybackStopTimerState.update(minutes?.let { android.os.SystemClock.elapsedRealtime() + it * 60_000L } ?: 0L)
            })
            checkControls()
            val star = button(R.string.common_collect).fetchSemanticsNode().boundsInRoot
            button(R.string.music_sleep_timer).performClick()
            compose.onNodeWithText(compose.activity.getString(R.string.music_sleep_minutes, 15L))
                .assertIsDisplayed().performClick()
            compose.waitForIdle()
            assertEquals(listOf(15L), changes)
            assertEquals(star, button(R.string.common_collect).fetchSemanticsNode().boundsInRoot)
            button(R.string.music_next).performClick()
            button(R.string.stop_timer_active).assertIsDisplayed().performClick()
            compose.onNodeWithText(compose.activity.getString(R.string.stop_timer_cancel))
                .assertIsDisplayed().performClick()
            compose.waitForIdle()
            assertEquals(listOf(15L, null), changes)
            checkControls()
        } finally {
            PlaybackStopTimerState.update(0L)
        }
    }

    @Test fun customTimerValidatesMinutesAndCloseLeavesPlaybackAlone() {
        val changes = mutableListOf<Long?>()
        render(onTimer = { changes.add(it) })
        button(R.string.music_sleep_timer).performClick()
        button(R.string.player_panel_close).performClick()
        compose.waitForIdle()
        assertTrue(changes.isEmpty())
        button(R.string.music_sleep_timer).performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.player_picture_preset_custom)).performClick()
        val confirm = compose.onNodeWithText(compose.activity.getString(R.string.common_confirm))
        val field = compose.onNode(hasSetTextAction())
        confirm.assertIsNotEnabled()
        for (invalid in listOf("0", "1441")) {
            field.performTextReplacement(invalid)
            confirm.assertIsNotEnabled()
        }
        field.performTextReplacement("1440")
        confirm.assertIsEnabled()
        field.performTextReplacement("1")
        confirm.assertIsEnabled().performClick()
        compose.waitForIdle()
        assertEquals(listOf(1L), changes)
    }

    @Test fun coverStyleSwitchAndExpandedLyricsKeepTheSameTrackAndClock() {
        render(useCover = true)
        compose.runOnIdle {
            state.updateArtwork("android.resource://"+compose.activity.packageName+"/"+R.drawable.card_sample_p4)
            state.beginLyric("test-timed")
            state.applyLyric("test-timed", MusicLrc.parse(
                "[00:08]第一段预览\n[00:21]薄雾漫过堤岸\n[00:44]沿着潮水的方向\n[00:56]听风从远处来\n" +
                "[01:04]<01:04>我把<01:06>小小的海<01:10>装进信封\n[01:12]等你拆开时正好涨潮\n" +
                "[01:24]南方的晚风\n[01:36]吹过渡口\n[01:50]第二段预览"
            ))
        }
        button(R.string.player_menu_more).performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.music_style_cover)).performClick()
        compose.waitUntil(timeoutMillis = 8_000) {
            val image = compose.onRoot().captureToImage().asAndroidBitmap()
            val shade = Color(image.getPixel(5, image.height * 9 / 10))
            shade.blue > shade.red + .07f
        }
        compose.mainClock.advanceTimeBy(600)
        capture("immersive")
        button(R.string.music_show_lyrics).assertIsDisplayed().performClick()
        compose.onNodeWithText("我把小小的海装进信封").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(700)
        capture("synced")
        button(R.string.music_hide_lyrics).performClick()
        button(R.string.player_menu_more).performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.music_style_disc)).performClick()
        compose.runOnIdle {
            assertTrue(!state.immersive)
            assertEquals(68_000L, state.positionMs)
            assertEquals(1, state.queueIndex)
        }
        capture("disc")
    }

    @Test fun switchingDecodedArtworkRetintsTheBottomOfThePlayer() {
        render(useCover = true)
        fun change(index: Int, resource: Int, name: String, matches: (Color) -> Boolean) {
            compose.runOnIdle {
                select(index)
                state.clearLyric()
                state.updateArtwork("android.resource://${compose.activity.packageName}/$resource")
            }
            compose.waitUntil(timeoutMillis = 8_000) {
                val image = compose.onRoot().captureToImage().asAndroidBitmap()
                matches(Color(image.getPixel(5, image.height * 9 / 10)))
            }
            compose.mainClock.advanceTimeBy(600)
            compose.waitForIdle()
            val image = compose.onRoot().captureToImage().asAndroidBitmap()
            for (percent in listOf(70, 80, 90, 98)) {
                val shade = Color(image.getPixel(5, image.height * percent / 100))
                assertTrue("$name at $percent%: $shade", matches(shade) && shade.luminance() < .18f)
            }
            capture(name)
        }
        change(1, R.drawable.card_sample_p7, "warm") { it.red > it.blue + .10f }
        change(2, R.drawable.card_sample_p4, "cool") { it.blue > it.red + .07f }
    }

    @Test fun neutralAndBrightArtworkKeepWhiteLabelsLegible() {
        val neutral = musicBackdropTint(null)
        assertTrue(kotlin.math.abs(neutral.blue - neutral.red) < .05f)
        listOf(0xFFFFFF00, 0xFF00FF00, 0xFF00FFFF, 0xFFF4D9CF, 0xFF000000).forEach {
            assertTrue(musicBackdropTint(it.toInt()).luminance() <= .15f)
        }
    }

    @Test fun pasteIsOnlyInMoreAndPlainTextNeverSeeks() {
        var saved = ""
        render(onPaste = { saved = it })
        compose.runOnIdle { state.clearLyric() }
        val paste = compose.activity.getString(R.string.music_lyrics_paste)
        compose.onNodeWithText(paste).assertDoesNotExist()
        button(R.string.player_menu_more).performClick()
        compose.onNodeWithText(paste).assertIsDisplayed()
        compose.onNodeWithText(paste).performClick()
        val save = compose.onNodeWithText(compose.activity.getString(R.string.common_save))
        save.assertIsNotEnabled()
        capture("paste")
        compose.onNode(hasSetTextAction()).performTextInput("A plain line")
        save.performClick()
        compose.runOnIdle {
            assertEquals("A plain line", saved)
            state.beginLyric("plain")
            state.applyLyric("plain", listOf(LyricLine(-1L, saved)), local = true)
            assertEquals(-1, lyricIndex(state.lyrics, state.positionMs))
        }
        compose.onNodeWithText(paste).assertDoesNotExist()
        compose.onNodeWithText(saved).assertIsDisplayed().assertIsNotEnabled()
        button(R.string.music_show_lyrics).performClick()
        compose.onNodeWithText(saved).assertIsDisplayed().assertIsNotEnabled()
    }

    @Test fun missingLyricsOfferImportAndExpandedLyricsCanBeRemoved() {
        var removed = false
        render(onImport = {
            state.beginLyric("local")
            state.applyLyric("local", lines, local = true)
        }, onRemove = { removed = true; state.clearLyric() })
        compose.runOnIdle { state.clearLyric() }
        val importText = compose.activity.getString(R.string.music_lyrics_import)
        compose.onNodeWithText(importText).assertDoesNotExist()
        capture("no-lyrics")
        button(R.string.player_menu_more).performClick()
        compose.onNodeWithText(importText).assertIsDisplayed()
        capture("import")
        compose.onNodeWithText(importText).performClick()
        button(R.string.music_show_lyrics).performClick()
        compose.onNodeWithText(lines.first().text).assertIsDisplayed()
        capture("lyrics")
        button(R.string.player_menu_more).performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.music_lyrics_remove)).performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.common_confirm)).performClick()
        compose.runOnIdle { assertTrue(removed) }
        compose.onNodeWithText(importText).assertDoesNotExist()
    }

    private fun capture(name: String) {
        val directory = System.getenv("CATTV_UI_SCREENSHOT_DIR") ?: return
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File(directory, "music-$name.png").apply { parentFile?.mkdirs() }.outputStream().use {
            assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    @Test fun portraitPreviewAndFullLyricsSeekToTheSelectedLine() {
        render()
        compose.onNodeWithText(state.subtitle).assertIsDisplayed()
        compose.onNodeWithText(lines.first().text).assertIsDisplayed()
        val nextLine = compose.onNodeWithText(lines.last().text)
        nextLine.assertIsDisplayed()
        capture("portrait")
        nextLine.performClick()
        compose.runOnIdle { assertEquals(lines.last().timeMs, state.positionMs) }
        button(R.string.music_show_lyrics).assertIsDisplayed().performClick()
        button(R.string.music_hide_lyrics).assertIsDisplayed()
        compose.onNodeWithText(lines.first().text).assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(lines.first().timeMs, state.positionMs) }
        button(R.string.music_hide_lyrics).performClick()
        button(R.string.music_show_lyrics).assertIsDisplayed()
    }

    @Test fun sliderSeeksInTheCurrentTrackAndKeepsTotalTimeVisible() {
        render()
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
            .performSemanticsAction(SemanticsActions.SetProgress) { it(.5f) }
        compose.runOnIdle { assertEquals(111_500L, state.positionMs) }
        compose.onNodeWithText("1:51").assertIsDisplayed()
        compose.onNodeWithText("3:43").assertIsDisplayed()
    }

    @Test fun singleTrackWithGenericEpisodeNameShowsSongAndArtistWithoutLyrics() {
        render()
        compose.runOnIdle {
            state.applyMeta("曲目原名", compose.activity.getString(R.string.episode_main_label),
                "音乐站", "", listOf("1"), 0, "new#0", artist = "歌手名")
        }
        compose.onNodeWithText("曲目原名").assertIsDisplayed()
        compose.onNodeWithText("歌手名").assertIsDisplayed()
        button(R.string.music_show_lyrics).assertDoesNotExist()
        button(R.string.music_queue).assertIsDisplayed()
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h640dp-port-xhdpi")
    fun compactPhoneKeepsPlaybackAndModeControlsReachable() {
        render()
        checkControls()
        button(R.string.common_pause).assertIsDisplayed().performClick()
        button(R.string.common_play).assertIsDisplayed().performClick()
        button(R.string.common_pause).assertIsDisplayed()
        button(R.string.music_next).assertIsDisplayed().performClick()
        compose.onNodeWithText(tracks[2]).assertIsDisplayed()
        button(R.string.music_previous).assertIsDisplayed().performClick()
        compose.onNodeWithText(tracks[1]).assertIsDisplayed()
        button(MusicPlayMode.ORDER.labelRes).assertIsDisplayed().performClick()
        button(MusicPlayMode.SINGLE.labelRes).assertIsDisplayed()
        button(R.string.common_collect).assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(state.collected) }
        button(R.string.music_queue).assertIsDisplayed()
    }

    @Test @Config(qualifiers = "zh-rCN-w800dp-h360dp-land-xhdpi")
    fun landscapeShowsTheCurrentTrackAndPlaybackControls() {
        render()
        checkControls()
        compose.onNodeWithText(state.subtitle).assertIsDisplayed()
        capture("landscape")
    }

    @Test fun queueSelectionUpdatesTheCurrentTrack() {
        render()
        button(R.string.music_queue).performClick()
        val next = compose.onNodeWithText(tracks[2])
        next.assertIsDisplayed()
        capture("queue")
        next.performClick()
        compose.runOnIdle { assertEquals(2, state.queueIndex) }
        button(R.string.music_queue).assertIsDisplayed()
        compose.onNodeWithText(tracks[2]).assertIsDisplayed()
    }

    @Test fun searchingTheQueueSelectsTheOriginalTrackIndex() {
        render()
        compose.onNodeWithText(compose.activity.getString(R.string.common_search)).performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("南岸")
        compose.onNodeWithText(tracks[2]).assertDoesNotExist()
        compose.onNodeWithText(tracks.last()).assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(tracks.lastIndex, state.queueIndex) }
    }
}
