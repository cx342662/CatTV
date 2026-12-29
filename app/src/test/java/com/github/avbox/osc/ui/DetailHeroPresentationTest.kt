package com.github.avbox.osc.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.TmdbDetail
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.theme.AVBoxTypography
import com.github.avbox.osc.ui.components.LocalCardPreviewArtwork
import com.github.avbox.osc.util.KV
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

@Implements(value = KV::class, isInAndroidSdk = false)
class DetailDefaults {
    companion object {
        @JvmStatic @Implementation fun get(key: String, defaultValue: Any?): Any? = defaultValue
        @JvmStatic @Implementation fun put(key: String, value: Any?) = true
    }
}

@RunWith(AndroidJUnit4::class)
@Config(
    sdk = [35], application = TestApplication::class, qualifiers = "zh-rCN-w360dp-h800dp-xhdpi",
    shadows = [DetailDefaults::class], instrumentedPackages = ["com.github.avbox.osc.util"],
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DetailHeroPresentationTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()

    private val clicks = mutableListOf<String>()
    private val actions = DetailHeroActions(
        onBack = { clicks.add("back") }, onPlay = { clicks.add("play") },
        onMusic = { clicks.add("music") }, onCast = { clicks.add("cast") },
        onCollect = { clicks.add("collect") }, onFollow = { clicks.add("follow") },
        onMatch = { clicks.add("match") }, onShare = { clicks.add("share") },
    )

    private fun render(fontScale: Float = 1f, resumeMs: Long = 2254000L, synopsisCopies: Int = 1) {
        val info = VodInfo(name = "以他人之名", area = "西班牙", playFlag = "1080P SDR HEVC")
        val detail = TmdbDetail(
            certifications = mapOf("TW" to "18+", "US" to "R"), releaseDate = "2026-12-11",
            runtimeMinutes = 112, overview = "一名男子走进警局自首，却很快揭露一场更大的阴谋，将众人卷入一场与离奇谋杀案有关的诡谲游戏。".repeat(synopsisCopies),
            rating = 7.8, genres = listOf("悬疑", "惊悚"), cast = emptyList(), seasons = emptyList(),
        )
        val ratings = mapOf("imdb" to 7.5, "tmdb" to 7.8, "douban" to 8.4, "trakt" to 82.0, "tomatoes" to 80.0, "popcorn" to 86.0)
        val data = DetailHeroData(info, detail, ratings, "", collected = false, followed = false)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                MaterialTheme(typography = AVBoxTypography) {
                    Column(Modifier.fillMaxSize().background(Color(0xFF32181B)).verticalScroll(rememberScrollState())) {
                        DetailHeroBody(data, actions, Color.White, adaptive(), flat = false,
                            caption = resumeCaption(info, resumeMs), progress = .33f,
                            title = { Text(info.name.orEmpty(), color = Color.White, fontSize = 21.sp) },
                            artwork = {
                                Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                                    listOf(Color(0xFF8D2229), Color(0xFF32181B)),
                                )))
                            },
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun label(id: Int) = compose.activity.getString(id)
    private fun bounds(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot
    private fun button(id: Int) = compose.onNodeWithContentDescription(label(id))
    private fun assertOriginalHeaderAndShortcuts(tablet: Boolean) {
        val center = compose.onRoot().fetchSemanticsNode().boundsInRoot.center.x
        val poster = bounds(label(R.string.poster_mode_image))
        val video = bounds(label(R.string.poster_mode_video))
        assertTrue(poster.left > center && poster.right <= video.left)
        if (tablet) {
            val back = button(R.string.common_back).assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)
                .fetchSemanticsNode().boundsInRoot
            assertTrue(back.right < center)
            assertEquals(back.center.y, poster.center.y, 3f)
        } else {
            button(R.string.common_back).assertDoesNotExist()
        }
        button(R.string.player_menu_more).assertDoesNotExist()
        button(R.string.detail_share).assertDoesNotExist()
        val icons = listOf(R.string.tablet_match_search, R.string.detail_short_music,
            R.string.detail_collect, R.string.tab_following).map { button(it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot }
        assertTrue(icons.first().top > poster.bottom)
        assertTrue(icons.zipWithNext().all { (a, b) -> a.right <= b.left && a.center.y == b.center.y })
    }

    private fun capture(name: String) {
        val path = System.getenv("CATTV_UI_SCREENSHOT_DIR") ?: return
        java.io.File(path, "detail-$name.png").outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test @Config(qualifiers = "zh-rCN-w800dp-h1200dp-mdpi")
    fun backSurfaceIsCircularInsideTheLargerTouchTarget() {
        compose.setContent {
            MaterialTheme {
                Column(Modifier.fillMaxSize().background(Color.White)) {
                    DetailBackButton(actions.onBack)
                }
            }
        }
        val button = button(R.string.common_back)
        val pixels = button.captureToImage().asAndroidBitmap()
        assertEquals(pixels.width, pixels.height)
        val center = pixels.width / 2f
        val dp = pixels.width / 48f
        for (angle in 0 until 360 step 5) {
            val radians = Math.toRadians(angle.toDouble())
            fun red(radius: Float) = android.graphics.Color.red(pixels.getPixel(
                (center + radius * dp * kotlin.math.cos(radians)).toInt(),
                (center + radius * dp * kotlin.math.sin(radians)).toInt(),
            ))
            assertTrue("missing inner edge at $angle", red(18f) < 220)
            assertTrue("outside circle at $angle", red(21.5f) > 245)
        }
        button.performClick()
        assertEquals(listOf("back"), clicks)
    }

    @Test fun phoneKeepsOriginalCertificationAndRoutesControls() {
        render()
        compose.onNodeWithText("18+").assertIsDisplayed()
        compose.onNodeWithText("限制級").assertIsDisplayed()
        compose.onNodeWithText("上次播放到 37:34").assertIsDisplayed()
        compose.onNodeWithText("1小时52分钟", substring = true).assertIsDisplayed()
        assertTrue(bounds("2026/12/11").bottom < bounds(label(R.string.tablet_resume)).top)
        assertTrue(bounds("IMDb").top > bounds(label(R.string.tablet_resume)).bottom)
        assertTrue(kotlin.math.abs(bounds("IMDb").center.y - bounds("86%").center.y) < 6)
        assertOriginalHeaderAndShortcuts(tablet = false)
        capture("phone")
        val play = compose.onNodeWithText(label(R.string.tablet_resume))
        play.performClick()
        button(R.string.tablet_match_search).performClick()
        button(R.string.detail_short_music).performClick()
        button(R.string.detail_collect).performClick()
        button(R.string.tab_following).performClick()
        assertEquals(listOf("play", "match", "music", "collect", "follow"), clicks)
        play.performTouchInput { longClick() }
        compose.onNodeWithText(label(R.string.common_cast)).performClick()
        play.performTouchInput { longClick() }
        compose.onNodeWithText(label(R.string.detail_share)).performClick()
        button(R.string.common_back).assertDoesNotExist()
        assertEquals(listOf("play", "match", "music", "collect", "follow", "cast", "share"), clicks)
    }

    @Test @Config(qualifiers = "zh-rCN-w1200dp-h800dp-land-mdpi")
    fun landscapeKeepsDetailsOnLeftAndControlsOnRight() {
        render()
        val title = bounds("以他人之名")
        val rating = bounds("IMDb")
        assertEquals(rating.center.y, bounds("86%").center.y, 1f)
        val date = bounds("2026/12/11")
        val details = compose.onNodeWithText("1小时52分钟", substring = true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val synopsis = compose.onNodeWithText("一名男子", substring = true).fetchSemanticsNode().boundsInRoot
        assertTrue(title.bottom < date.top && date.bottom < details.top && details.bottom < rating.top && rating.bottom < synopsis.top)
        assertTrue(date.right < bounds("西班牙").left && bounds("西班牙").right < bounds("悬疑,惊悚").left)
        assertTrue(bounds("悬疑,惊悚").right < bounds("限制級").left)
        assertTrue(rating.left in title.left..(title.left + 4f))
        assertEquals(title.left, synopsis.left, 1f)
        assertEquals(580f, synopsis.width, 1f)
        assertTrue(synopsis.height in 36f..42f)
        compose.onNodeWithText("1080P", substring = true).assertIsDisplayed()
        assertOriginalHeaderAndShortcuts(tablet = true)
        val search = button(R.string.tablet_match_search).fetchSemanticsNode().boundsInRoot
        val follow = button(R.string.tab_following).fetchSemanticsNode().boundsInRoot
        val playButton = compose.onNodeWithText(label(R.string.tablet_resume))
        val play = playButton.assertWidthIsEqualTo(154.dp).assertHeightIsAtLeast(48.dp).fetchSemanticsNode().boundsInRoot
        compose.onNodeWithText("上次播放到 37:34").assertIsDisplayed()
        assertTrue(synopsis.right < play.left)
        assertEquals(20f, search.left - play.right, 1f)
        assertEquals(194f, follow.right - search.left, 1f)
        assertEquals(play.height, search.height, 1f)
        assertEquals(play.center.y, search.center.y, 1f)
        assertEquals(synopsis.bottom, play.bottom, 1f)
        capture("tablet")
        playButton.performClick()
        button(R.string.tablet_match_search).performClick()
        button(R.string.detail_short_music).performClick()
        button(R.string.detail_collect).performClick()
        button(R.string.tab_following).performClick()
        playButton.performTouchInput { longClick() }
        compose.onNodeWithText(label(R.string.common_cast)).performClick()
        playButton.performTouchInput { longClick() }
        compose.onNodeWithText(label(R.string.detail_share)).performClick()
        button(R.string.common_back).performClick()
        assertEquals(listOf("play", "match", "music", "collect", "follow", "cast", "share", "back"), clicks)
    }

    @Test @Config(qualifiers = "zh-rCN-w1200dp-h800dp-land-mdpi")
    fun landscapeWithArtworkAndNoResumeKeepsButtonsBesideShortMetadata() {
        val title = "时光代理人"
        val info = VodInfo(name = title, year = 2021, type = "动画,悬疑")
        val data = DetailHeroData(info, null, mapOf("tmdb" to 8.5, "douban" to 8.1),
            "小巷深处有一家时光照相馆。程小时与陆光接受委托，借助一张张照片，走进拍摄时的世界，寻找藏在过去的线索。", false, false)
        compose.setContent {
            MaterialTheme(typography = AVBoxTypography) {
                DetailHeroBody(data, actions, Color.White, adaptive(), flat = false, caption = null, progress = null,
                    modifier = Modifier.background(Color(0xFF101219)),
                    title = { DetailHeroTitleText(title, Color.White, startAligned = true) }) {
                    Box(Modifier.matchParentSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .detailArtworkFade(tablet = true, split = true, whiteText = true)) {
                        LocalCardPreviewArtwork(title)
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(2_000L)
        val play = bounds(label(R.string.common_play))
        val description = bounds(data.description)
        assertTrue(bounds("2021").right < bounds("动画,悬疑").left)
        assertTrue(bounds("动画,悬疑").bottom < bounds("TMDB").top && bounds("TMDB").bottom < description.top)
        assertEquals(580f, description.width, 1f)
        assertTrue(description.height in 36f..42f)
        assertTrue(description.right < play.left)
        assertEquals(description.bottom, play.bottom, 1f)
        assertOriginalHeaderAndShortcuts(tablet = true)
        capture("tablet-artwork")
    }

    @Test @Config(qualifiers = "zh-rCN-w1200dp-h800dp-land-mdpi")
    fun landscapeLargeFontsGrowPlayAndShortcutCapsulesTogether() {
        render(fontScale = 1.6f)
        val play = bounds(label(R.string.tablet_resume))
        assertTrue(play.height > 48f)
        compose.onNodeWithText("上次播放到 37:34").assertIsDisplayed()
        listOf(R.string.tablet_match_search, R.string.detail_short_music,
            R.string.detail_collect, R.string.tab_following).forEach { id ->
            val target = button(id).assertWidthIsAtLeast(48.dp).fetchSemanticsNode().boundsInRoot
            assertEquals(play.top, target.top, 1f)
            assertEquals(play.bottom, target.bottom, 1f)
        }
    }

    @Test @Config(qualifiers = "zh-rCN-w800dp-h540dp-land-mdpi")
    fun landscapeLongSynopsisStaysBesideTheControlsAndExpands() {
        render(resumeMs = 0L, synopsisCopies = 4)
        val text = compose.onNodeWithText("一名男子", substring = true)
        val collapsed = text.fetchSemanticsNode().boundsInRoot
        val play = label(R.string.common_play)
        val search = button(R.string.tablet_match_search).fetchSemanticsNode().boundsInRoot
        assertTrue(collapsed.height in 36f..42f && collapsed.right < bounds(play).left)
        assertEquals(collapsed.bottom, search.bottom, 1f)
        assertEquals(bounds(play).center.y, search.center.y, 1f)
        capture("tablet-long")
        text.performClick()
        val expanded = text.fetchSemanticsNode().boundsInRoot
        assertTrue(expanded.height > collapsed.height && expanded.right < bounds(play).left)
        assertEquals(collapsed.width, expanded.width, 1f)
        assertEquals(expanded.bottom, bounds(play).bottom, 1f)
        text.performClick()
        assertEquals(collapsed, text.fetchSemanticsNode().boundsInRoot)
    }

    @Test @Config(qualifiers = "zh-rCN-w800dp-h1200dp-mdpi")
    fun portraitTabletKeepsCenteredPlayAndMetadataBeforeTheSynopsis() {
        render(resumeMs = 0L)
        val play = bounds(label(R.string.common_play))
        val synopsis = compose.onNodeWithText("一名男子", substring = true).fetchSemanticsNode().boundsInRoot
        assertTrue(play.top > bounds("限制級").bottom)
        assertTrue(kotlin.math.abs(play.center.x - compose.onRoot().fetchSemanticsNode().boundsInRoot.center.x) < 24)
        assertTrue(synopsis.top > play.bottom && synopsis.bottom < bounds("IMDb").top)
        button(R.string.common_back).assertIsDisplayed()
        capture("tablet-portrait")
    }

    @Test fun absentMetadataDoesNotLeaveAnEmptyLineOfDividers() {
        compose.setContent {
            Column {
                Text("Before")
                DetailMetadata(VodInfo(), null, emptyMap(), Color.Black, startAligned = false)
                Text("After")
            }
        }
        assertEquals(bounds("Before").bottom, bounds("After").top, 1f)
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h720dp-xhdpi")
    fun narrowScreenAndLargeFontsWrapWithoutHidingTheBadge() {
        render(fontScale = 1.5f, resumeMs = 0L)
        compose.onNodeWithText(label(R.string.common_play)).assertIsDisplayed()
        compose.onNodeWithText(label(R.string.tablet_resume)).assertDoesNotExist()
        assertTrue(bounds("限制級").top > bounds("2026/12/11").bottom)
        assertTrue(bounds("限制級").right <= compose.onRoot().fetchSemanticsNode().boundsInRoot.right)
        assertTrue(bounds("8.4").bottom < bounds("8.2").top)
        assertTrue(kotlin.math.abs(bounds("8.2").center.y - bounds("86%").center.y) < 6)
        button(R.string.common_back).assertDoesNotExist()
        capture("narrow")
        try {
            compose.runOnIdle { AgeBadgeSettings.select("US") }
            compose.onNodeWithText("R").assertIsDisplayed()
            compose.onNodeWithText("限制級").assertDoesNotExist()
            compose.runOnIdle { AgeBadgeSettings.select("OFF") }
            compose.onNodeWithText("R").assertDoesNotExist()
            compose.onNodeWithText("2026/12/11").assertIsDisplayed()
        } finally {
            compose.runOnIdle { AgeBadgeSettings.select("TW") }
        }
    }
}
