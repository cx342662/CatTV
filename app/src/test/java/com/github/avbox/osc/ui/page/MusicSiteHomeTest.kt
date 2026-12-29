package com.github.avbox.osc.ui.page

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.MovieSort
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.ComposeTestActivity
import com.github.avbox.osc.ui.DetailDefaults
import com.github.avbox.osc.ui.components.LocalCardPreviewMode
import com.github.avbox.osc.ui.page.HomeViewModel.Partition
import com.github.avbox.osc.ui.page.HomeViewModel.PartitionState
import com.github.avbox.osc.ui.theme.AVBoxTypography
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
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
class MusicSiteHomeTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()
    private val loads = mutableListOf<String>()
    private val pages = mutableListOf<Partition>()
    private val partitions = mutableStateOf<List<Partition>>(emptyList())
    private var clicked: Movie.Video? = null
    private var held: Movie.Video? = null
    private var opened: MovieSort.SortData? = null

    private fun song(title: String, artist: String) = Movie.Video().apply {
        id = title
        name = title
        actor = artist
    }

    private fun section(id: String, label: String, vararg songs: Movie.Video) =
        Partition(MovieSort.SortData(id, label), PartitionState.Ready, songs.toList(), 2, 1)

    private fun render(rec: List<Movie.Video>, vararg sections: Partition) {
        partitions.value = sections.toList()
        compose.setContent {
            CompositionLocalProvider(LocalCardPreviewMode provides true) {
                MaterialTheme(typography = AVBoxTypography) {
                    MusicSiteHome(
                        rec, partitions.value, topPadding = 4.dp, bottomPadding = 12.dp,
                        onClick = { clicked = it }, onLongClick = { held = it },
                        onCategory = { opened = it }, onLoad = { loads.add(it) },
                        onLoadMore = { pages.add(it) },
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun label(id: Int) = compose.onNodeWithText(compose.activity.getString(id))

    private fun capture(name: String) {
        val directory = System.getenv("CATTV_UI_SCREENSHOT_DIR") ?: return
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File(directory, "music-$name.png").apply { parentFile?.mkdirs() }.outputStream().use {
            assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    private fun tab(name: String) = compose.onNode(hasText(name) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected))

    @Test fun mixedDirectorySplitsTheActiveCategoryAndLoadsOnlyOnSelection() {
        val names = listOf("林序", "周怀安", "陆雨", "童新", "高乔", "徐桥", "南初", "顾白", "陈言",
            "傅言冬", "周以南", "叶岚", "乔树", "余柏", "柯禾", "陆川屿")
        val singers = section("s", "歌手", *names.map { song(it, "歌手").apply { type = "歌手" } }.toTypedArray())
        val playlists = section("p", "歌单", *Array(14) { song("歌单 ${it + 1}", "合辑") })
        val charts = section("c", "榜单").copy(state = PartitionState.Idle)
        val discs = section("d", "新碟").copy(state = PartitionState.Idle)
        render(emptyList(), singers, playlists, charts, discs)
        tab("歌手").assertIsSelected()
        label(R.string.music_site_artist_picks).assertIsDisplayed()
        label(R.string.music_site_categories).assertIsDisplayed()
        label(R.string.music_site_more_artists).assertIsDisplayed()
        label(R.string.music_site_playlists).assertDoesNotExist()
        val cells = listOf(0, 2, 8).map { compose.onNodeWithText(names[it]).assertIsDisplayed().fetchSemanticsNode().boundsInRoot }
        assertTrue(cells[0].bottom < cells[1].top && cells[1].bottom < cells[2].top)
        capture("mixed")
        compose.onNodeWithText(names[8]).performClick()
        assertSame(singers.videos[8], clicked)
        tab("歌单").performClick().assertIsSelected()
        label(R.string.music_site_picks).assertIsDisplayed()
        label(R.string.music_site_more).assertIsDisplayed()
        compose.onNodeWithText(names.first()).assertDoesNotExist()
        compose.onNodeWithText("歌单 1").performClick()
        assertSame(playlists.videos.first(), clicked)
        assertTrue(loads.isEmpty())
        tab("榜单").performClick()
        label(R.string.common_loading_more).assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(listOf("c"), loads)
            partitions.value = listOf(singers, playlists, section("c", "榜单", *Array(12) { song("排行 $it", "") }), discs)
        }
        compose.onNodeWithText("排行 0").assertIsDisplayed()
        compose.onNodeWithText("排行 8").performClick()
        assertEquals("排行 8", clicked?.name)
        tab("新碟").performClick()
        label(R.string.common_loading_more).assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf("c", "d"), loads) }
    }

    @Test fun homeFeedWithoutTabsHasNoMadeUpChartOrDuplicateEntries() {
        val feed = List(15) { song("春日 $it", "南初") }
        render(feed)
        label(R.string.music_site_trending).assertDoesNotExist()
        listOf(0, 2, 8).forEach {
            compose.onNodeWithText("春日 $it").assertIsDisplayed().performClick()
            assertSame(feed[it], clicked)
        }
        assertTrue(loads.isEmpty())
    }

    @Test fun artistDirectoryUsesDistinctShelvesAndPreservesArtistActions() {
        val names = listOf("林序", "周怀安", "陆雨", "童新", "高乔", "徐桥", "南初", "顾白", "陈言",
            "傅言冬", "周以南", "叶岚", "乔树", "余柏", "柯禾", "陆川屿", "彭昊然", "楚和")
        val male = section("m", "华语男", *names.map { song(it, "华语男").apply { type = "华语男" } }.toTypedArray())
        val female = section("f", "华语女", song("唐念", "华语女"))
        render(emptyList(), male, female, section("group", "华语组合"), section("jk", "日韩男"))
        label(R.string.music_site_artist_picks).assertIsDisplayed()
        label(R.string.music_site_artists).assertIsDisplayed()
        label(R.string.music_site_more_artists).assertIsDisplayed()
        label(R.string.music_site_playlists).assertDoesNotExist()
        label(R.string.music_site_trending).assertDoesNotExist()
        tab("华语男").assertIsSelected()
        val cells = listOf(0, 2, 3, 8).map {
            compose.onNodeWithText(names[it]).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        }
        assertTrue(cells[0].bottom < cells[1].top && cells[2].bottom < cells[3].top)
        assertEquals(cells[1].top, cells[2].top, 1f)
        assertTrue(cells[1].right < cells[2].left)
        capture("artists")
        compose.onNodeWithText(names[0]).performTouchInput { longClick() }
        compose.runOnIdle { assertSame(male.videos[0], held) }
        compose.onNodeWithText(names[2]).performClick()
        assertSame(male.videos[2], clicked)
        compose.onNodeWithText(names[8]).performClick()
        assertSame(male.videos[8], clicked)
        tab("华语女").performClick().assertIsSelected()
        compose.onNodeWithText(names[0]).assertDoesNotExist()
        label(R.string.music_site_artist_picks).assertDoesNotExist()
        label(R.string.music_site_more_artists).assertDoesNotExist()
        compose.onNodeWithText("唐念").assertIsDisplayed()
        label(R.string.music_site_artists).performClick()
        assertSame(female.sort, opened)
        assertTrue(pages.isEmpty())
    }

    @Test fun artistPaginationWaitsForTheLastRowAndStopsOnRepeatedData() {
        val artists = List(36) { song("歌手 $it", "日韩男") }
        val first = section("jk", "日韩男", *artists.toTypedArray()).copy(maxPage = 0)
        render(emptyList(), first)
        val list = compose.onNode(hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        assertTrue(pages.isEmpty())
        list.performScrollToNode(hasText("歌手 35"))
        compose.runOnIdle {
            assertEquals(listOf(first), pages)
            partitions.value = listOf(first.copy(nextPage = 3, videos = artists + artists))
        }
        list.performScrollToIndex(0)
        list.performScrollToNode(hasText("歌手 35"))
        compose.runOnIdle { assertEquals(listOf(first), pages) }
    }

    @Test @Config(qualifiers = "zh-rCN-w800dp-h540dp-land-mdpi")
    fun tabletFitsFiveArtistCovers() {
        val group = section("group", "華語組合", *Array(10) { song("组合 $it", "華語組合") })
        render(emptyList(), group)
        val first = compose.onNodeWithText("组合 2").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val fifth = compose.onNodeWithText("组合 6").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals(first.top, fifth.top, 1f)
        assertTrue(first.right < fifth.left)
        assertTrue(pages.isEmpty())
    }

    @Test fun shelvesRouteTheOriginalTracksAndSwitchCategories() {
        val rec = listOf(song("晨雾邮局", "沿岸乐队"), song("纸上潮汐", "林序"))
        val all = section("all", "全部", song("深夜巴士", "周以南"), song("港口的猫", "阿久"), song("借一盏渔火", "乔树"))
        val indie = section("indie", "独立音乐", song("南岸来信", "陆雨"))
        val hot = section("chart", "热歌榜", song("海边手记", "林序"), song("小岛电波", "南风组合"),
            song("暖黄路灯", "乔树"), song("摘星手册", "陆雨"))
        render(rec, all, indie, section("folk", "民谣", song("半格月光", "乔树")),
            section("light", "轻音乐", song("白昼漫游", "沿岸乐队")), hot)
        label(R.string.music_site_listening).assertIsDisplayed()
        label(R.string.music_site_playlists).assertIsDisplayed()
        label(R.string.music_site_trending).assertIsDisplayed()
        compose.onNodeWithText("全部").assertIsSelected()
        capture("home")
        compose.onNodeWithText("晨雾邮局").performTouchInput { longClick() }
        compose.runOnIdle { assertSame(rec.first(), held) }
        compose.onNodeWithText("深夜巴士").performClick()
        assertSame(all.videos.first(), clicked)
        compose.onNodeWithText("海边手记").performClick()
        assertSame(hot.videos.first(), clicked)
        compose.onNodeWithText("独立音乐").performClick().assertIsSelected()
        compose.onNodeWithText("深夜巴士").assertDoesNotExist()
        compose.onNodeWithText("南岸来信").assertIsDisplayed().performClick()
        assertSame(indie.videos.first(), clicked)
        label(R.string.music_site_playlists).performClick()
        assertSame(indie.sort, opened)
        assertTrue(loads.isEmpty())
    }

    @Test fun lazyCategoryLoadsOnSelectionAndErrorCanRetry() {
        val idle = section("folk", "民谣").copy(state = PartitionState.Idle)
        val failed = section("rock", "摇滚").copy(state = PartitionState.Error)
        render(emptyList(), section("jazz", "爵士", song("心事蓝调", "林序")), idle, failed)
        assertTrue(loads.isEmpty())
        label(R.string.music_site_trending).assertDoesNotExist()
        compose.onNodeWithText("民谣").performClick()
        label(R.string.common_loading_more).assertIsDisplayed()
        assertEquals(listOf("folk"), loads)
        compose.onNodeWithText("摇滚").performClick()
        label(R.string.common_retry).assertIsDisplayed().performClick()
        assertEquals(listOf("folk", "rock"), loads)
    }

    @Test fun emptySourceHasNoInventedSections() {
        render(emptyList())
        label(R.string.common_empty_content).assertIsDisplayed()
        label(R.string.music_site_listening).assertDoesNotExist()
        label(R.string.music_site_playlists).assertDoesNotExist()
        label(R.string.music_site_trending).assertDoesNotExist()
        assertTrue(loads.isEmpty())
    }
}
