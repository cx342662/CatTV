package com.github.avbox.osc.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.theme.AVBoxTypography
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(
    sdk = [35], application = TestApplication::class, qualifiers = "zh-rCN-w360dp-h800dp-port-mdpi",
    shadows = [DetailDefaults::class], instrumentedPackages = ["com.github.avbox.osc.util"],
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DetailInlineEntranceTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()
    private var inline by mutableStateOf(false)
    private var eligible by mutableStateOf(true)
    private var request by mutableIntStateOf(0)
    private val starts = mutableListOf<Int>()
    private var opening = false
    private val actions = DetailHeroActions({}, { inline = true; request++ }, {}, {}, {}, {}, {}, {})
    private val data = DetailHeroData(
        VodInfo(name = "时光代理人", year = 2021, type = "动画"), null, emptyMap(),
        "在一家照相馆里，两位搭档通过照片进入过去，完成顾客的委托。", false, false,
    )

    private fun render(art: Boolean = true) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val list = rememberLazyListState()
            val entrance = rememberInlineEntrance(inline, eligible, list)
            val signal = request
            SideEffect { opening = entrance != null }
            DetailPlayRequest(signal, entrance != null, inline) { starts.add(signal) }
            MaterialTheme(typography = AVBoxTypography) {
                val poster = if (art) painterResource(R.drawable.card_sample_p1) else null
                Column(Modifier.fillMaxSize().background(Color(0xFF252A39))) {
                    if (inline) InlinePlayerSpace(entrance)
                    DetailPosterList(list, sidePanel = false, whiteText = true) {
                        item(key = "hero") {
                            Box(Modifier.testTag("header")) {
                                DetailHeaderTransition(
                                    inline, entrance, detailImageHeight(), poster,
                                    expanded = {
                                        DetailHeroBody(data, actions, Color.White, adaptive(), false, null, null,
                                            title = { Text(data.info.name.orEmpty(), fontSize = 21.sp, color = Color.White) },
                                            artwork = {
                                                if (poster != null) Image(poster, null,
                                                    Modifier.matchParentSize()
                                                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                                                        .detailArtworkFade(false, false, true),
                                                    alignment = Alignment.TopCenter, contentScale = ContentScale.Crop)
                                            },
                                        )
                                    },
                                ) {
                                    DetailInlineSummary(data, actions, null, poster)
                                }
                            }
                        }
                        item { Text("选集", Modifier.padding(16.dp), color = Color.White) }
                    }
                }
            }
        }
        advance(32)
    }

    private fun advance(millis: Long) {
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(millis)
        compose.waitForIdle()
    }

    private fun frame(index: Int) {
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        val folder = System.getenv("CATTV_UI_SCREENSHOT_DIR") ?: return
        java.io.File(folder, "inline-frame-$index.png").outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun header() = compose.onNodeWithTag("header").fetchSemanticsNode().boundsInRoot

    @Test fun expandsPlayerAsPosterShrinksThenStartsOnlyOnce() {
        render()
        frame(0)
        val before = header()
        compose.onNodeWithText(compose.activity.getString(R.string.common_play)).performClick()
        (1..6).forEach(::frame)
        val early = header()
        assertTrue(opening && starts.isEmpty())
        (7..10).forEach(::frame)
        val middle = header()
        assertTrue(early.top > before.top && middle.top > early.top)
        assertTrue(early.bottom < before.bottom && middle.bottom < early.bottom)
        assertTrue(starts.isEmpty())
        (11..22).forEach(::frame)
        assertFalse(opening)
        assertEquals(listOf(1), starts)
        val after = header()
        assertTrue(after.top > middle.top && after.bottom < middle.bottom)
        assertTrue(after.top >= after.width / InlineVideoRatio - 1f)
        compose.runOnIdle { request++ }
        advance(48)
        assertEquals(listOf(1, 2), starts)
        assertFalse(opening)
        assertEquals(after, header())
    }

    @Test fun backCancelsPendingStartAndCanReopenWithoutArtwork() {
        render(art = false)
        compose.runOnIdle { actions.onPlay() }
        advance(112)
        assertTrue(opening)
        compose.runOnIdle { inline = false }
        advance(384)
        assertTrue(starts.isEmpty())
        assertEquals(0f, header().top, 1f)
        compose.runOnIdle { actions.onPlay() }
        advance(384)
        assertEquals(listOf(2), starts)
    }

    @Test fun rapidSelectionStartsOnlyTheLatestRequest() {
        render()
        compose.runOnIdle { actions.onPlay() }
        advance(64)
        assertTrue(opening)
        compose.runOnIdle { request++ }
        advance(64)
        assertTrue(starts.isEmpty())
        advance(288)
        assertEquals(listOf(2), starts)
    }

    @Test fun existingPlayerOrModeChangeDoesNotReplayTheEntrance() {
        inline = true
        render()
        assertFalse(opening)
        assertTrue(starts.isEmpty())
        compose.runOnIdle { eligible = false; request++ }
        advance(48)
        assertEquals(listOf(1), starts)
        compose.runOnIdle { eligible = true }
        advance(48)
        assertFalse(opening)
        assertEquals(listOf(1), starts)
    }
}
