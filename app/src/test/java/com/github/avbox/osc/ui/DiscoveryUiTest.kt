package com.github.avbox.osc.ui

import android.graphics.Bitmap
import com.github.avbox.osc.util.*
import java.time.LocalDate
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.github.avbox.osc.ui.components.HomeCardCollection
import com.github.avbox.osc.ui.components.localCardPreviewVideos
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.R
import com.github.avbox.osc.api.TmdbCharts
import java.util.concurrent.atomic.AtomicInteger
import com.github.avbox.osc.bean.*
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.components.LocalCardPreviewMode
import com.github.avbox.osc.ui.page.*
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
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h760dp-xhdpi", application = TestApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(coil3.annotation.DelicateCoilApi::class)
class DiscoveryUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()

    private fun label(id: Int, vararg args: Any) = compose.activity.getString(id, *args)
    private fun text(id: Int) = compose.onNodeWithText(label(id))

    private fun capture(name: String, node: SemanticsNodeInteraction = compose.onRoot()) {
        val dest = System.getenv("CATTV_UI_SCREENSHOT_DIR") ?: return
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        File(dest, "$name.png").outputStream().use {
            node.captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Composable
    private fun TestSurface(dark: Boolean = false, content: @Composable () -> Unit) {
        val colors = dynamicColorScheme(seedColor = Color(0xFF515E8E), isDark = dark, style = DefaultPaletteStyle)
        MaterialTheme(colorScheme = colors, typography = AVBoxTypography) {
            Surface(Modifier.fillMaxSize(), color = colors.surfaceContainerLow) {
                CompositionLocalProvider(LocalCardPreviewMode provides true) { content() }
            }
        }
    }

    private val opened = mutableListOf<String>()
    private val names = listOf("火柴盒大电影", "人性本兽", "魔女嘉莉", "蜘蛛侠：崭新之日", "暗潮之下", "剧场版 Doctor-X", "星际探索")
    private val picks by lazy {
        compose.activity.resources.openRawResource(R.raw.platform_picks).bufferedReader().use {
            parsePlatformPicks(it.readText())
        }
    }
    private val assets = System.getenv("CATTV_UI_SCREENSHOT_DIR")?.let { File(it).parentFile }
    private val useArtwork = assets?.resolve("posters")?.isDirectory == true
    private var loader: coil3.ImageLoader? = null
    @org.junit.Before fun preparePreviews() {
        if (assets == null) return
        loader = coil3.ImageLoader.Builder(compose.activity.applicationContext).components {
            add(coil3.intercept.Interceptor { chain ->
                val key = chain.request.data.toString().substringAfterLast('/')
                val dir = if (key.endsWith(".png")) "logos" else "posters"
                val data = assets.resolve(dir).resolve(key).takeIf { it.isFile }?.readBytes() ?: R.drawable.card_sample_p3
                chain.withRequest(chain.request.newBuilder().data(data).build()).proceed()
            })
        }.build().also { coil3.SingletonImageLoader.setUnsafe(it) }
    }
    @org.junit.After fun finishPreviews() {
        loader?.let { coil3.SingletonImageLoader.reset(); it.shutdown() }
    }
    private fun logo(feed: ChartFeed?) = platformMarks[feed]?.path?.takeIf { assets?.resolve("logos")?.isDirectory == true }
    private fun card(title: String, index: Int, feed: ChartFeed? = null, service: Boolean = false): DiscoveryCard {
        val count = if (service) 4 else 3
        val sample = when (feed) {
            ChartFeed.MOVIES -> ChartFeed.CN_MOVIE
            ChartFeed.TODAY -> ChartFeed.SCIFI
            ChartFeed.SERIES -> ChartFeed.KR_DRAMA
            ChartFeed.VARIETY -> ChartFeed.HUNAN
            ChartFeed.WEEK -> ChartFeed.JP_ANIME
            ChartFeed.TOP_MOVIES -> ChartFeed.ANIMATED
            ChartFeed.TOP_SERIES -> ChartFeed.US_DRAMA
            else -> feed
        }
        val covers = if (sample != null && useArtwork) {
            picks.getValue(sample).take(count).map { Cover(it.name, it.poster, still = it.still) }
        } else List(count) { Cover(names[(it + index) % names.size]) }
        return DiscoveryCard(title, covers, mark = platformMarks[feed], logo = if (service) logo(feed) else null) {
            opened.add(title)
        }
    }

    @Composable private fun previewRows(brands: Boolean, inheritBackground: Boolean = false) {
        val paint = if (inheritBackground) Modifier else Modifier.background(Brush.linearGradient(if (brands)
            listOf(Color(0xFFDADDF4), Color(0xFFF4F1F8)) else
            listOf(Color(0xFF53222A), Color(0xFF251D23), Color(0xFF10121D))))
        Column(Modifier.fillMaxWidth().then(paint)
            .verticalScroll(rememberScrollState()).padding(vertical = 14.dp, horizontal = if (brands) 14.dp else 0.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (brands) {
                DiscoveryRow(label(R.string.discovery_charts), ChartFeed.allCharts, true, 12.dp,
                    platformStart = ChartFeed.charts.size) { feed ->
                    val title = when {
                        feed.network > 0 -> label(R.string.discovery_hot_by, feed.title())
                        feed == ChartFeed.TODAY -> label(R.string.discovery_trending)
                        else -> feed.title()
                    }
                    card(title, (3 + ChartFeed.allCharts.indexOf(feed) * 4) % names.size, feed.takeIf { it.network > 0 })
                }
            } else {
                CompositionLocalProvider(LocalCardPreviewMode provides !useArtwork) {
                    DiscoveryRow(label(R.string.discovery_platforms), ChartFeed.platforms, false, 12.dp, edge = 16.dp) { feed ->
                        card(feed.title(), (ChartFeed.platforms.indexOf(feed) * 5) % names.size, feed, service = true)
                    }
                    DiscoveryRow(label(R.string.discovery_charts), ChartFeed.charts, true, 12.dp, edge = 16.dp) { feed ->
                        val title = if (feed == ChartFeed.TODAY) label(R.string.discovery_trending) else feed.title()
                        card(title, 3 + ChartFeed.charts.indexOf(feed) * 3, feed)
                    }
                    DiscoveryRow(label(R.string.discovery_streaming), ChartFeed.platforms, true, 12.dp, edge = 16.dp) { feed ->
                        card(label(R.string.discovery_hot_by, feed.title()), 1 + 2 * ChartFeed.platforms.indexOf(feed), feed)
                    }
                }
            }
        }
    }

    @Test fun homeRowsAreIndependentlyScrollableAndClickable() {
        compose.setContent { TestSurface(true) { previewRows(false) } }
        compose.onAllNodesWithText(label(R.string.discovery_platforms)).assertCountEquals(1)
        compose.onNodeWithContentDescription("Netflix").performClick()
        capture("home206")
        val platforms = compose.onAllNodes(hasScrollToIndexAction())[0]
        platforms.performTouchInput { swipeLeft() }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Netflix").assertIsNotDisplayed()
        compose.onNodeWithText("Netflix · 热门").assertIsDisplayed()
        platforms.performScrollToIndex(1)
        compose.onNodeWithContentDescription(label(R.string.discovery_tencent)).assertIsDisplayed().performClick()
        capture("swipe206")
        platforms.performScrollToIndex(ChartFeed.platforms.indexOf(ChartFeed.PRIME))
        compose.onNodeWithContentDescription("Prime Video").assertIsDisplayed()
        capture("prime")
        platforms.performScrollToIndex(ChartFeed.platforms.indexOf(ChartFeed.HULU))
        compose.onNodeWithContentDescription("Hulu").assertIsDisplayed().performClick()
        platforms.performScrollToIndex(ChartFeed.platforms.indexOf(ChartFeed.TVB))
        compose.onNodeWithContentDescription(label(R.string.discovery_tvb)).assertIsDisplayed().performClick()
        capture("added")
        val charts = compose.onAllNodes(hasScrollToIndexAction())[1]
        charts.performScrollToIndex(ChartFeed.charts.indexOf(ChartFeed.CN_DRAMA))
        text(R.string.discovery_cn_drama).assertIsDisplayed().performClick()
        capture("topics")
        platforms.performScrollToIndex(ChartFeed.platforms.lastIndex)
        compose.onNodeWithContentDescription("Peacock").assertIsDisplayed().performClick()
        compose.onNodeWithText("Netflix · 热门").assertIsDisplayed().performClick()
        platforms.performScrollToIndex(0)
        compose.onNodeWithContentDescription("Netflix").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(listOf("Netflix", label(R.string.discovery_tencent), "Hulu", label(R.string.discovery_tvb), label(R.string.discovery_cn_drama), "Peacock", "Netflix · 热门"), opened)
        }
    }

    @Test fun brandRankingsInLightTheme() {
        compose.setContent { TestSurface { Box { previewRows(true) } } }
        compose.onAllNodes(hasScrollToIndexAction()).assertCountEquals(1)
        capture("brands2", compose.onNode(hasScrollToIndexAction()).onParent())
        val movies = text(R.string.discovery_movies)
        val bounds = movies.getUnclippedBoundsInRoot()
        assertTrue(bounds.bottom - bounds.top < 196.dp)
        movies.assertIsDisplayed().performClick()
        text(R.string.discovery_streaming).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Netflix · 热门").assertIsDisplayed().performClick()
        text(R.string.discovery_charts).performClick()
        movies.assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf(label(R.string.discovery_movies), "Netflix · 热门"), opened) }
    }

    @Test fun narrowLargerTextDoesNotHideRankingRows() {
        compose.setContent {
            TestSurface(true) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.45f)) {
                    Box { DiscoveryRow(null, listOf(card("Netflix", 0)), true, 24.dp, Modifier.width(312.dp)) { it } }
                }
            }
        }
        compose.onNodeWithText("3").assertIsDisplayed()
        compose.onNodeWithText("Netflix").assertHasClickAction()
    }

    @Test
    @Config(qualifiers = "zh-rCN-sw800dp-w1120dp-h800dp-mdpi")
    fun tabletCanDisplayMultipleCardsAndEachRowScrollsIndependently() {
        compose.setContent { TestSurface(true) { previewRows(false) } }
        compose.onNodeWithContentDescription("Disney+").assertIsDisplayed()
        compose.onNodeWithContentDescription(label(R.string.discovery_tencent)).assertIsDisplayed()
        capture("tablet")
        compose.onNodeWithText("Disney+ · 热门").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(listOf("Disney+ · 热门"), opened) }
    }

    private val defaults = defaultHomeRows(listOf(HomeRow("cat1","1","电影"), HomeRow("cat2","2","电视剧"),
        HomeRow("cat3","3","综艺"), HomeRow("cat4","4","动漫"), HomeRow("anime","5","动漫筛选", HomeShelf.ANIME)))

    @Test fun subscriptionOrderStaysInItsGroupAndDoesNotDropNewEntries() {
        val entries = listOf("one","two","three","four")
        assertEquals(listOf("three","two","one","four"), orderedSubscriptions(entries, listOf("three","one")))
        assertEquals(entries, orderedSubscriptions(entries, listOf("two","deleted")))
        assertEquals(entries, orderedSubscriptions(entries, listOf("one","one")))
        assertEquals(entries, orderedSubscriptions(entries, emptyList()))
    }

    @Test fun subscriptionHandlesDragWithoutSwitchingUntilSave() {
        val entries = listOf("晨光", "星河", "山海", "晚风").mapIndexed { i, name ->
            name + SUBSCRIBE_SPLIT + "https://example.org/$i"
        }
        var saved = emptyList<String>()
        compose.setContent { TestSurface {
            SubscriptionOrderDraft(entries, "https://example.org/1", { "" }, {}) { saved = it }
        } }
        compose.onNodeWithContentDescription(label(R.string.discovery_drag, "晨光")).performTouchInput {
            swipe(center, center.copy(y = center.y + 215f), 600)
        }
        compose.waitForIdle()
        assertTrue(saved.isEmpty())
        capture("source-order")
        text(R.string.common_save).performClick()
        assertEquals(listOf("星河", "山海", "晨光", "晚风"), saved.map { parseSubscribe(it).name })
    }

    @Test fun editingSectionNamesRequiresSaveAndSupportsReset() {
        var saved = ""
        compose.setContent { TestSurface {
            HomeLayoutDraft("site", defaults, defaults) { rows, reset -> saved = saveHomeRows("{}", "site", rows, reset) }
        } }
        val original = label(R.string.home_all_categories)
        compose.onNodeWithText(original).performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("  选片 🍿  ")
        capture("rename-field")
        text(R.string.common_confirm).performClick()
        compose.onNodeWithText("选片 🍿").assertIsDisplayed()
        assertTrue(saved.isEmpty())
        capture("renamed")
        text(R.string.common_save).performClick()
        assertEquals("选片 🍿", orderedHomeRows(saved, "site", defaults).first().customTitle)
        assertEquals(defaults, orderedHomeRows(saved, "other", defaults))
        compose.onNodeWithText("选片 🍿").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("discard")
        text(R.string.common_cancel).performClick()
        compose.onNodeWithText("选片 🍿").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("   ")
        text(R.string.common_confirm).performClick()
        text(R.string.common_save).performClick()
        assertEquals(defaults, orderedHomeRows(saved, "site", defaults))
    }

    @Test fun sectionMotionIsPreviewedThenCommittedOnlyForItsOwnSource() {
        var saved = ""
        compose.setContent {
            TestSurface {
                Box(Modifier.fillMaxSize().padding(14.dp), contentAlignment = androidx.compose.ui.Alignment.BottomCenter) {
                    HomeLayoutDraft("site", defaults, defaults) { rows, reset ->
                        saved = saveHomeRows("{}", "site", rows, reset)
                    }
                }
            }
        }
        fun edit(title: String) = compose.onNodeWithContentDescription(label(R.string.list_motion_row, title)).performClick()
        fun chip(id: Int) = compose.onNode(hasText(label(id)) and hasAnyAncestor(isDialog()))
        edit("电影")
        chip(R.string.list_motion_inherit).assertIsSelected()
        chip(R.string.list_motion_fan).performClick().assertIsSelected()
        compose.onNode(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.SetProgress))
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(1300f) }
        compose.onNodeWithText("1300 ms").assertIsDisplayed()
        chip(R.string.list_motion_replay).performClick()
        capture("motion-picker", compose.onNode(isDialog()))
        text(R.string.common_confirm).performClick()
        edit("电视剧")
        chip(R.string.list_motion_off).performClick()
        text(R.string.common_confirm).performClick()
        edit("电影")
        chip(R.string.list_motion_fan).assertIsSelected()
        chip(R.string.list_motion_flip).performClick()
        text(R.string.common_cancel).performClick()
        assertTrue(saved.isEmpty())
        capture("motion-rows")
        text(R.string.common_save).performClick()
        val actual = orderedHomeRows(saved, "site", defaults)
        assertEquals(PosterEffect(PosterMotion.Fan, 1300), actual.first { it.categoryId == "1" }.motion)
        assertEquals(PosterMotion.Off, actual.first { it.categoryId == "2" }.motion?.style)
        assertEquals(defaults, orderedHomeRows(saved, "other", defaults))
        edit("电影")
        chip(R.string.list_motion_inherit).performClick()
        text(R.string.common_confirm).performClick()
        text(R.string.common_save).performClick()
        assertNull(orderedHomeRows(saved, "site", defaults).first { it.categoryId == "1" }.motion)
        text(R.string.discovery_reset).performClick()
        text(R.string.common_save).performClick()
        assertEquals(defaults, orderedHomeRows(saved, "site", defaults))
    }

    @Test fun dragAcrossGroupsAndHideOnlyCommitsOnSave() {
        var result = ""
        compose.setContent {
            TestSurface {
                Box(Modifier.fillMaxSize().padding(14.dp), contentAlignment = androidx.compose.ui.Alignment.BottomCenter) {
                    HomeLayoutDraft("site", defaults, defaults) { rows, reset ->
                        result = saveHomeRows("{}", "site", rows, reset)
                    }
                }
            }
        }
        val handle = compose.onNodeWithContentDescription(label(R.string.discovery_drag, "电影"))
        handle.performTouchInput { swipe(center, center.copy(y = center.y + 319f), 620) }
        compose.waitForIdle()
        assertTrue(handle.getUnclippedBoundsInRoot().top > text(R.string.discovery_platforms).getUnclippedBoundsInRoot().top)
        compose.onAllNodesWithText(label(R.string.discovery_hide))[1].performClick()
        assertTrue(result.isEmpty())
        capture("editor")
        text(R.string.common_save).performClick()
        val actual = orderedHomeRows(result, "site", defaults)
        assertFalse(actual.first { it.key == HomeRow.RECOMMENDED }.visible)
        assertEquals(5, actual.indexOfFirst { it.categoryId == "1" })
        assertEquals(defaults, orderedHomeRows(result, "other", defaults))
        text(R.string.discovery_reset).performClick()
        text(R.string.common_save).performClick()
        assertEquals(defaults, orderedHomeRows(result, "site", defaults))
    }

    @Test fun moveLastPlatformToFrontAndRestoreDefault() {
        val choice = mutableStateOf(ShelfPlacement())
        val shelf = HomeShelf.PLATFORMS
        compose.setContent { TestSurface {
            ShelfEditor(shelf, choice.value, emptyList(), true, {}) { choice.value = it }
        } }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(ChartFeed.platforms.size)
        compose.onNodeWithContentDescription(label(R.string.discovery_move_first, "Peacock")).performClick()
        compose.waitForIdle()
        assertEquals(ChartFeed.PEACOCK, choice.value.feeds(shelf).first())
        compose.onNodeWithText("Peacock").assertIsDisplayed()
        text(R.string.discovery_reset).performClick()
        assertEquals(ChartFeed.platforms, choice.value.feeds(shelf))
        assertFalse(choice.value.visible)
    }

    private fun sampleMovies() = localCardPreviewVideos(
        compose.activity.resources.getStringArray(R.array.card_local_sample_titles).toList(),
        label(R.string.card_sample_synopsis))

    @Test fun filmstripSelectsBeforeOpeningAndHandlesAShorterList() {
        val videos = sampleMovies()
        var rows by mutableStateOf(videos)
        var opened: String? = null
        compose.setContent { TestSurface(true) {
            Box { HomeCardCollection(38, rows, { null }, { opened = it.id }) }
        } }
        compose.onAllNodes(isNotSelected())[0].performClick()
        compose.onNodeWithText("2 / ${videos.size}").assertIsDisplayed()
        compose.runOnIdle { assertNull(opened) }
        compose.onNodeWithText(videos[1].name.orEmpty()).performClick()
        compose.runOnIdle {
            assertEquals(videos[1].id, opened)
            rows = videos.take(1)
        }
        compose.onNodeWithText("1 / 1").assertIsDisplayed()
        compose.onNodeWithText(videos.first().name.orEmpty()).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "zh-rCN-w390dp-h1320dp-xhdpi")
    fun allRecommendationStylesUseTheSameSourceAndOpenTheSelectedTitle() {
        val videos = sampleMovies()
        var opened: String? = null
        var held: String? = null
        val titles = listOf(R.string.discovery_filmstrip, R.string.discovery_journal,
            R.string.discovery_arch, R.string.discovery_twins)
        compose.setContent { TestSurface(true) {
            Box {
                Column(Modifier.testTag("recommendations").fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color(0xFF252132), Color(0xFF10151F))))
                    .padding(vertical = 7.dp)) {
                    recommendationLayouts.forEachIndexed { i, layout ->
                        Text(label(titles[i]), Modifier.padding(start = 16.dp, top = 13.dp, bottom = 9.dp),
                            fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        Box(Modifier.testTag("layout-$layout")) {
                            HomeCardCollection(layout, videos, { null }, { opened = it.id }, { held = it.id })
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        } }
        capture("recommendations", compose.onNodeWithTag("recommendations"))
        for (layout in recommendationLayouts) {
            val first = compose.onNode(hasText(videos.first().name.orEmpty()) and hasAnyAncestor(hasTestTag("layout-$layout")))
            first.assertIsDisplayed().performClick()
            compose.runOnIdle { assertEquals(videos.first().id, opened); opened = null }
            first.performTouchInput { longClick() }
            compose.runOnIdle { assertEquals(videos.first().id, held); held = null }
        }
        val secondStill = compose.onNode(hasText(videos[1].name.orEmpty()) and hasAnyAncestor(hasTestTag("layout-41")))
        secondStill.performClick()
        compose.runOnIdle { assertEquals(videos[1].id, opened) }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w360dp-h1360dp-xhdpi")
    fun categoryAndChartSizesGrowTogetherWithoutLosingAnyCards() {
        val labels = compose.activity.resources.getStringArray(R.array.category_samples)
        val samples = compose.activity.resources.getStringArray(R.array.card_local_sample_titles)
        val sorts = labels.mapIndexed { index, name -> MovieSort.SortData(index.toString(), name) }
        val sizes = compose.activity.resources.getStringArray(R.array.card_sizes)
        compose.setContent { TestSurface(true) {
            Box {
                Column(Modifier.testTag("sizes").fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color(0xFF2F2332), Color(0xFF111623))))
                    .padding(bottom = 16.dp)) {
                    for (size in ShelfSize.entries) {
                        Box(Modifier.testTag("categories-$size")) {
                            HomeCategoryChips(CategoryStyle.Classic, size, sorts, samples.toList(),
                                emptyMap(), samples.toList(), {}, {})
                        }
                        DiscoveryRow(label(R.string.discovery_streaming) + " · " + sizes[size.ordinal],
                            ChartFeed.platforms.take(4), true, 12.dp, edge = 16.dp, cardSize = size,
                            modifier = Modifier.testTag("charts-$size").padding(top = 4.dp, bottom = 8.dp)) { feed ->
                            card(label(R.string.discovery_hot_by, feed.title()), ChartFeed.platforms.indexOf(feed) * 3)
                        }
                    }
                }
            }
        } }
        capture("sizes", compose.onNodeWithTag("sizes"))
        for (name in listOf("categories", "charts")) {
            val heights = ShelfSize.entries.map { compose.onNodeWithTag("$name-$it").getUnclippedBoundsInRoot().let { it.bottom - it.top } }
            assertTrue(heights.zipWithNext().all { it.first < it.second })
        }
    }

    @Test fun phonePlatformSizesKeepAllServicesReachable() = checkPlatformSizes("platform-sizes")

    @Test
    @Config(qualifiers = "zh-rCN-sw800dp-w1120dp-h800dp-mdpi")
    fun tabletPlatformSizesKeepAllServicesReachable() = checkPlatformSizes("platform-tablet")

    private fun checkPlatformSizes(shot: String) {
        val labels = compose.activity.resources.getStringArray(R.array.card_sizes)
        compose.setContent { TestSurface(true) {
            CompositionLocalProvider(LocalCardPreviewMode provides !useArtwork) {
                Box {
                    Column(Modifier.testTag("platform-sizes").fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color(0xFF302338), Color(0xFF101825))))
                        .padding(vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
                        for (size in ShelfSize.entries) {
                            DiscoveryRow(label(R.string.discovery_platforms) + " · " + labels[size.ordinal],
                                ChartFeed.platforms, false, 12.dp, Modifier.testTag("services-$size"),
                                edge = 16.dp, cardSize = size) { feed ->
                                card(feed.title(), ChartFeed.platforms.indexOf(feed) * 4, feed, service = true)
                            }
                        }
                    }
                }
            }
        } }
        capture(shot, compose.onNodeWithTag("platform-sizes"))
        val widths = ShelfSize.entries.map { size ->
            val inRow = hasAnyAncestor(hasTestTag("services-$size"))
            val first = compose.onNode(hasContentDescription("Netflix") and inRow)
                .assertIsDisplayed().assertHasClickAction().getUnclippedBoundsInRoot()
            compose.onNode(hasScrollToIndexAction() and inRow).performScrollToIndex(ChartFeed.platforms.lastIndex)
            compose.onNode(hasContentDescription("Peacock") and inRow).assertIsDisplayed().performClick()
            first.right - first.left
        }
        assertTrue(widths.zipWithNext().all { (a, b) -> a < b })
        compose.runOnIdle { assertEquals(List(3) { "Peacock" }, opened) }
    }

    @Test fun categoryRowCanBeMovedAndHiddenFromLayoutEditor() {
        var saved = ""
        compose.setContent { TestSurface {
            HomeLayoutDraft("site", defaults, defaults) { rows, reset -> saved = saveHomeRows("{}", "site", rows, reset) }
        } }
        val title = label(R.string.home_all_categories)
        val handle = compose.onNodeWithContentDescription(label(R.string.discovery_drag, title))
        handle.performTouchInput { swipe(center, center.copy(y = center.y + 319f), 600) }
        compose.waitForIdle()
        val hide = hasText(label(R.string.discovery_hide)) and hasAnySibling(hasText(title))
        compose.onNode(hide).performClick()
        capture("category-editor")
        text(R.string.common_save).performClick()
        val actual = orderedHomeRows(saved, "site", defaults)
        assertEquals(HomeShelf.CATEGORIES, actual[3].shelf)
        assertFalse(actual[3].visible)
        assertEquals(1, actual.count { it.shelf == HomeShelf.CATEGORIES })
    }

    @Test fun shelfSizeSelectionChangesOnlyTheSelectedArea() {
        val config = mutableStateOf("{}")
        compose.setContent { TestSurface {
            ShelfSizeContent(config.value, CategoryStyle.Auto, {}) { area, size ->
                config.value = updateShelfSize(config.value, area, size)
            }
        } }
        fun choose(title: Int, size: ShelfSize) = compose.onNodeWithContentDescription(
            label(title) + " · " + compose.activity.resources.getStringArray(R.array.card_sizes)[size.ordinal]
        ).performClick().assertIsSelected()
        choose(R.string.home_all_categories, ShelfSize.SMALL)
        capture("size-category-small")
        choose(R.string.home_all_categories, ShelfSize.LARGE)
        capture("size-category-large")
        choose(R.string.discovery_platforms, ShelfSize.SMALL)
        val small = compose.onNodeWithContentDescription("Netflix").assertIsDisplayed().getUnclippedBoundsInRoot()
        capture("size-platform-small")
        choose(R.string.discovery_platforms, ShelfSize.LARGE)
        val large = compose.onNodeWithContentDescription("Netflix").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(large.right - large.left > small.right - small.left)
        capture("size-platform-large")
        choose(R.string.discovery_charts, ShelfSize.SMALL)
        choose(R.string.discovery_streaming, ShelfSize.LARGE)
        capture("size-streaming")
        choose(R.string.discovery_brand_charts, ShelfSize.SMALL)
        assertEquals(ShelfSize.LARGE, shelfSize(config.value, ShelfArea.CATEGORIES))
        assertEquals(ShelfSize.LARGE, shelfSize(config.value, ShelfArea.PLATFORMS))
        assertEquals(ShelfSize.SMALL, shelfSize(config.value, ShelfArea.POPULAR))
        assertEquals(ShelfSize.LARGE, shelfSize(config.value, ShelfArea.STREAMING))
        assertEquals(ShelfSize.SMALL, shelfSize(config.value, ShelfArea.BRANDS))
    }

    @Test fun fiveCardSwitchesChangeOnlyTheirOwnShelf() {
        val config = mutableStateOf("{}")
        compose.setContent { TestSurface { Column {
            HomeShelfSettings(config.value, "site", defaults.filter { it.categoryId != null }, true) { shelf, choice ->
                config.value = updateHomeShelf(config.value, shelf, choice)
            }
        } } }
        val hidden = setOf(HomeShelf.PLATFORMS, HomeShelf.POPULAR, HomeShelf.STREAMING)
        for (shelf in HomeShelf.entries) {
            val toggle = compose.onNodeWithContentDescription(label(R.string.discovery_show, label(shelf.labelRes())))
            if (shelf in hidden) toggle.assertIsOff().performClick().assertIsOn()
            else toggle.assertIsOn().performClick().assertIsOff()
            val expected = if (shelf in hidden) hidden - shelf else hidden + shelf
            assertEquals(expected, homeShelves(config.value).filterValues { !it.visible }.keys)
            toggle.performClick()
            compose.waitForIdle()
            assertEquals(hidden, homeShelves(config.value).filterValues { !it.visible }.keys)
        }
        capture("settings", text(R.string.discovery_card_group).onParent())
    }

    @Composable private fun samplePlatform(filter: MutableState<PlatformFilter>, close: () -> Unit) {
        val feed = ChartFeed.PRIME
        PlatformContent(ChartState(feed, 0, ChartStatus.READY, filter.value.filterPicks(picks.getValue(feed))),
            filter.value, null, logo(feed), close, { filter.value = it }, {}, {}, {}, {})
    }

    @Composable private fun sampleChart(feed: MutableState<ChartFeed>, close: () -> Unit) {
        val movies = picks.getValue(ChartFeed.CN_MOVIE).take(3) + picks.getValue(ChartFeed.SCIFI).take(3)
        ChartContent(ChartState(feed.value, 0, ChartStatus.READY, movies),
            ChartAlternative(), Modifier.fillMaxSize(), { feed.value = it }, close, {}, {}, {}, {}, {})
    }

    @Test fun openPlatformAndBrandChartFollowTheLiveHomeSurfaceWithoutResettingSelections() {
        val background = mutableStateOf(HomeBackground(Color(0xFF352537), whiteText = true))
        val filter = mutableStateOf(PlatformFilter(true, 0, LocalDate.parse("2026-12-21")))
        val feed = mutableStateOf(ChartFeed.MOVIES)
        val platform = mutableStateOf(true)
        var foreground = Color.Unspecified
        var controlsDark = false
        compose.setContent { TestSurface {
            val body: @Composable () -> Unit = {
                val colors = MaterialTheme.colorScheme
                SideEffect {
                    foreground = colors.onSurface
                    controlsDark = colors.surfaceContainerHigh.luminance() < .5f
                }
                CompositionLocalProvider(LocalCardPreviewMode provides !useArtwork) {
                    Box(Modifier.fillMaxSize().testTag("inner-page")) {
                        if (platform.value) samplePlatform(filter) {} else sampleChart(feed) {}
                    }
                }
            }
            DiscoveryDialog(background.value, {}, body)
        } }
        fun verify() {
            compose.waitForIdle()
            val image = compose.onNodeWithTag("inner-page").captureToImage().asAndroidBitmap()
            assertEquals(background.value.surface.toArgb(), image.getPixel(4, image.height / 2))
            assertEquals(background.value.ink, foreground)
            assertEquals(background.value.whiteText, controlsDark)
        }
        verify()
        text(R.string.discovery_hot).performClick()
        compose.runOnIdle { background.value = HomeBackground(Color(0xFFE6F0E2), whiteText = false) }
        verify()
        text(R.string.discovery_hot).assertIsSelected()
        capture("light-platform", compose.onNode(isDialog()))
        text(R.string.discovery_all_years).performClick()
        compose.onNodeWithText(label(R.string.discovery_days, 90)).performClick()
        compose.runOnIdle {
            assertEquals(-90, filter.value.period)
            platform.value = false
        }
        verify()
        capture("light-chart", compose.onNode(isDialog()))
        text(R.string.discovery_series).performClick()
        compose.runOnIdle { background.value = HomeBackground(Color(0xFF203444), whiteText = true) }
        verify()
        text(R.string.discovery_series).assertIsSelected()
    }

    @Test
    @Config(qualifiers = "zh-rCN-sw800dp-w1120dp-h800dp-mdpi")
    fun tabletChartCoversTheWholeWindowAndKeepsTheHomeSurface() {
        val background = HomeBackground(Color(0xFFF1E5D9), whiteText = false)
        val feed = mutableStateOf(ChartFeed.MOVIES)
        var closed = false
        compose.setContent { TestSurface(true) {
            DiscoveryDialog(background, { closed = true }) {
                CompositionLocalProvider(LocalCardPreviewMode provides !useArtwork) {
                    Box(Modifier.fillMaxSize().testTag("tablet-chart")) { sampleChart(feed) { closed = true } }
                }
            }
        } }
        val body = compose.onNodeWithTag("tablet-chart")
        val bounds = body.getUnclippedBoundsInRoot()
        assertEquals(1120.dp, bounds.right - bounds.left)
        assertTrue(bounds.bottom - bounds.top in 800.dp..801.dp)
        val bitmap = body.captureToImage().asAndroidBitmap()
        assertEquals(background.surface.toArgb(), bitmap.getPixel(4, bitmap.height / 2))
        capture("tablet-chart", body)
        compose.onNodeWithContentDescription(label(R.string.common_back)).performClick()
        compose.runOnIdle { assertTrue(closed) }
    }

    @Test fun gridAndPosterAreSharedWhenOpeningAndClosingBothWindows() {
        val background = mutableStateOf(HomeBackground(Color(0xFF202126), whiteText = false, grid = true))
        val filter = mutableStateOf(PlatformFilter(true, 0, LocalDate.parse("2026-12-21")))
        val feed = mutableStateOf(ChartFeed.MOVIES)
        val window = mutableIntStateOf(0)
        val close = { window.intValue = 0 }
        compose.setContent { TestSurface(true) {
            CompositionLocalProvider(LocalCardPreviewMode provides !useArtwork) {
                val current = background.value
                Box(current.base(Modifier.fillMaxSize()).testTag("home")) {
                    current.Artwork()
                    previewRows(false, inheritBackground = true)
                }
                when (window.intValue) {
                    1 -> DiscoveryDialog(current, close) { samplePlatform(filter, close) }
                    2 -> DiscoveryDialog(current, close) { sampleChart(feed, close) }
                }
            }
        } }
        compose.onAllNodes(hasScrollToIndexAction())[0].performScrollToIndex(ChartFeed.platforms.indexOf(ChartFeed.PRIME))
        val home = compose.onNodeWithTag("home")
        val grid = home.captureToImage().asAndroidBitmap()
        assertEquals(Color.White, background.value.ink)
        assertNotEquals(grid.getPixel(3, 30), grid.getPixel(3, grid.height / 2))
        capture("grid-home", home)
        compose.runOnIdle { window.intValue = 1 }
        val dialog = compose.onNode(isDialog())
        val platform = dialog.captureToImage().asAndroidBitmap()
        assertEquals(grid.getPixel(3, grid.height / 2), platform.getPixel(3, platform.height / 2))
        capture("grid-platform", dialog)
        compose.onNodeWithContentDescription(label(R.string.common_back)).performClick()
        compose.runOnIdle { window.intValue = 2 }
        compose.onNode(hasText(label(R.string.discovery_charts)) and hasAnyAncestor(isDialog())).assertIsDisplayed()
        val chart = dialog.captureToImage().asAndroidBitmap()
        assertEquals(platform.width, chart.width)
        assertEquals(platform.height, chart.height)
        assertEquals(grid.getPixel(3, 30), chart.getPixel(3, 30))
        capture("grid-chart", dialog)
        compose.onNodeWithContentDescription(label(R.string.common_back)).performClick()
        compose.runOnIdle { assertEquals(0, window.intValue) }
        if (!useArtwork) return
        compose.runOnIdle {
            background.value = HomeBackground(Color(0xFF3C3032), whiteText = true,
                poster = picks.getValue(ChartFeed.NETFLIX).first().poster, immersive = true)
        }
        compose.mainClock.advanceTimeBy(1300)
        capture("poster-home", home)
        val art = home.captureToImage().asAndroidBitmap()
        assertNotEquals(art.getPixel(3, 30), art.getPixel(3, art.height / 2))
        compose.runOnIdle { window.intValue = 1 }
        compose.mainClock.advanceTimeBy(1300)
        capture("poster-platform", dialog)
        val detail = dialog.captureToImage().asAndroidBitmap()
        assertEquals(art.getPixel(3, art.height / 2), detail.getPixel(3, detail.height / 2))
        compose.onNodeWithContentDescription(label(R.string.common_back)).performClick()
        compose.runOnIdle { window.intValue = 2 }
        compose.mainClock.advanceTimeBy(1300)
        capture("poster-chart", dialog)
    }

    @Test fun platformIsIndependentAndTimeIsSelectable() {
        val applied = mutableStateOf(PlatformFilter(true, 0, LocalDate.parse("2026-12-21")))
        var selected = 0
        val feed = ChartFeed.PRIME
        val rows = names.mapIndexed { i, name -> ChartTitle(i+1, "tv", name, 2026-i, "", 8.7-i/3.0,
            aired = "${2026-i}-12-08") }
        compose.setContent { TestSurface(true) {
            PlatformContent(ChartState(feed, 0, ChartStatus.READY, applied.value.filterPicks(rows)),
                applied.value, null, logo(feed), {}, { applied.value = it }, {}, {}, {}, { selected = it.id })
        } }
        compose.onNodeWithText("Netflix").assertDoesNotExist()

        text(R.string.discovery_hot).performClick()
        assertFalse(applied.value.latest)
        text(R.string.discovery_all_years).performClick()
        compose.onNodeWithText(label(R.string.discovery_days, 30)).assertIsDisplayed().performClick()
        assertEquals(-30, applied.value.period)
        compose.onNodeWithText(names[1]).assertDoesNotExist()
        compose.onNodeWithText(label(R.string.discovery_days, 30)).performClick()
        compose.onNodeWithText(label(R.string.discovery_year, 2025)).performClick()
        compose.onNodeWithText(names[1]).performClick()
        assertEquals(2, selected)
    }

    @Test fun offlineTopicsHaveTheirOwnTypedPicks() {
        val topics = ChartFeed.charts.filter { it.isTopic }
        assertEquals(13, topics.size)
        assertEquals((ChartFeed.platforms + topics).toSet(), picks.keys)
        topics.forEach { feed ->
            val items = picks.getValue(feed)
            assertTrue(feed.name, items.size >= 3)
            assertTrue(feed.name, items.all { it.type == feed.type && it.poster.isNotBlank() && it.year > 1900 })
            assertEquals(items.size, items.distinctBy { it.id }.size)
        }
        assertEquals(110316, picks.getValue(ChartFeed.JP_DRAMA).first().id)
        assertEquals(157336, picks.getValue(ChartFeed.SCIFI).first().id)
    }

    @Test fun offlinePlatformShowsOnlyItsOwnPicksAndUsesActualBroadcastDates() {
        val data = picks.filterKeys { it.network > 0 }
        assertEquals(ChartFeed.platforms.toSet(), data.keys)
        assertEquals(ChartFeed.platforms.toSet(), platformMarks.keys)
        data.forEach { (_, titles) ->
            assertEquals(6, titles.size)
            assertTrue(titles.all { it.poster.isNotBlank() && it.name.isNotBlank() && it.type == "tv" })
            titles.forEach { assertEquals(it.year, LocalDate.parse(it.aired).year) }
        }
        assertEquals(data.size, data.values.map { it.first().id }.distinct().size)
        assertTrue(ChartFeed.platforms.all { feed -> data.getValue(feed).take(3).all { it.still.isNotBlank() } })
        val feed = ChartFeed.PRIME
        val local = data.getValue(feed)
        val filter = mutableStateOf(PlatformFilter(true, 0, LocalDate.parse("2026-12-21")))
        var selected = 0
        compose.setContent {
            TestSurface(true) {
                CompositionLocalProvider(LocalCardPreviewMode provides !useArtwork) {
                    PlatformContent(ChartState(feed, 0, ChartStatus.UNCONFIGURED), filter.value,
                        local, logo(feed), {}, { filter.value = it }, {}, {}, {}, { selected = it.id })
                }
            }
        }
        text(R.string.discovery_only_picks).assertIsDisplayed()
        val newest = local.maxBy { it.aired }
        compose.onNodeWithText(newest.name).assertIsDisplayed()
        capture("platform")
        text(R.string.discovery_all_years).performClick()
        compose.onNodeWithText(label(R.string.discovery_days, 90)).performClick()
        text(R.string.discovery_no_show).assertIsDisplayed()
        text(R.string.discovery_see_all).performClick()
        compose.onNodeWithText(newest.name).performClick()
        assertEquals(newest.id, selected)
    }

    @Test fun dialogCancellationLeavesHomeAloneAndSaveCommitsTheDraft() {
        val editing = mutableStateOf(true)
        var writes = 0
        compose.setContent { TestSurface {
            Box(Modifier.fillMaxSize()) {
                if (editing.value) HomeLayoutEditor("site", defaults, defaults, { editing.value = false }) { _, _ ->
                    writes++
                    editing.value = false
                }
            }
        } }
        compose.onAllNodesWithText(label(R.string.discovery_hide))[0].performClick()
        compose.onNodeWithContentDescription(label(R.string.common_cancel)).performClick()
        compose.runOnIdle { assertEquals(0, writes); editing.value = true }
        compose.onAllNodesWithText(label(R.string.discovery_hide)).assertCountEquals(defaults.count { it.visible })
        compose.onAllNodesWithText(label(R.string.discovery_reveal)).assertCountEquals(defaults.count { !it.visible })
        text(R.string.common_save).performClick()
        compose.runOnIdle { assertEquals(1, writes) }
    }

    @Test fun previewAndSheetShareTheSameNetworkLoadAndHonorDisabledTmdb() {
        val counter = AtomicInteger()
        var active = true
        val vm = ChartViewModel(TmdbCharts(fetch = { _, _, _ ->
            counter.incrementAndGet()
            """{"page":1,"results":[{"id":1,"name":"Sample"}]}"""
        }), { active }, { true })
        compose.runOnIdle {
            vm.open(ChartFeed.HBO, 1)
            vm.open(ChartFeed.HBO, 1)
        }
        compose.waitUntil(5000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            vm.state.value.status != ChartStatus.LOADING
        }
        compose.runOnIdle {
            assertEquals(ChartStatus.READY, vm.state.value.status)
            vm.open(ChartFeed.HBO, 1)
            assertEquals(1, counter.get())
            active = false
            vm.open(ChartFeed.HBO, 2)
            assertEquals(ChartStatus.DISABLED, vm.state.value.status)
            assertTrue(vm.state.value.items.isEmpty())
            assertEquals(1, counter.get())
        }
    }

    @Test fun chartsSwitchTabsAndOpenTheSelectedFilm() {
        val feed = mutableStateOf(ChartFeed.TOP_MOVIES)
        var opened = ""
        val names = listOf("火柴盒大电影", "人性本兽", "魔女嘉莉", "蜘蛛侠：崭新之日", "暗潮之下", "剧场版 Doctor-X")
        val rows = names.mapIndexed { i, n -> ChartTitle(i + 1, "movie", n, 0, "", 0.0) }
        compose.setContent {
            TestSurface(dark = true) {
                ChartContent(ChartState(feed.value, 0, ChartStatus.READY, rows, 1, true),
                    ChartAlternative(), Modifier.fillMaxSize(), { feed.value = it }, {}, {}, {}, {}, { opened = it.name }, {})
            }
        }
        capture("charts")
        compose.onNodeWithText(names[1]).assertIsDisplayed().performClick()
        text(R.string.discovery_top_series).assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(names[1], opened); assertEquals(ChartFeed.TOP_SERIES, feed.value) }
    }

    @Test fun noKeyShowsTheSourceAndOffersSetupWithoutAnInventedRanking() {
        var setup = false
        var selected: Movie.Video? = null
        val siteFilm = Movie.Video().apply { name = "暗潮之下" }
        compose.setContent {
            TestSurface {
                ChartContent(ChartState(ChartFeed.MOVIES, 0, ChartStatus.UNCONFIGURED),
                    ChartAlternative("院线热映", listOf(siteFilm)), Modifier.fillMaxSize(),
                    {}, {}, {}, {}, { setup = true }, {}, { selected = it })
            }
        }
        text(R.string.discovery_missing).assertIsDisplayed()
        compose.onNodeWithText(label(R.string.discovery_source, "院线热映")).assertIsDisplayed()
        compose.onNodeWithText("1").assertDoesNotExist()
        text(R.string.discovery_configure).performClick()
        compose.onNodeWithText(siteFilm.name.orEmpty()).performClick()
        compose.runOnIdle { assertTrue(setup); assertSame(siteFilm, selected) }
    }
}
