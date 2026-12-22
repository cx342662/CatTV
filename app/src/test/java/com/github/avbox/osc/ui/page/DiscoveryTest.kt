package com.github.avbox.osc.ui.page

import androidx.compose.ui.unit.dp
import com.github.avbox.osc.util.ShelfSize
import com.github.avbox.osc.bean.ChartFeed
import com.github.avbox.osc.bean.ChartPage
import com.github.avbox.osc.bean.ChartTitle
import com.github.avbox.osc.bean.MovieSort
import org.junit.Assert.*
import org.junit.Test

class DiscoveryTest {
    @Test fun platformSizesFitNarrowScreensAndRemainDistinctOnTablets() {
        for (width in listOf(160, 220, 288, 328, 358, 568, 1088, 1480)) {
            for (gap in listOf(4, 12, 24)) {
                val widths = ShelfSize.entries.map { platformCardWidth(width.dp, gap.dp, it) }
                assertTrue(widths.zipWithNext().all { (a, b) -> a < b })
                assertTrue(widths.last() <= width.dp)
                if (width >= 288) {
                    assertTrue(widths.first() * 2 + gap.dp <= width.dp)
                    assertEquals((width.dp * .753f).coerceIn(204.dp, 292.dp), widths[1])
                }
            }
        }
    }

    @Test fun feedGroupsAreFixedAndOnlyTheMatchingSourceCanSubstituteForAChart() {
        val networks = ChartFeed.platforms
        assertEquals(27, networks.size)
        assertEquals(20, ChartFeed.charts.size)
        assertTrue(networks.none { it.network == 521 })
        assertTrue(ChartFeed.charts.filter { it.isTopic }.all {
            chartPartitionScore(it, "热门电影") == 0 && chartPartitionScore(it, "热门剧集") == 0
        })
        assertEquals(listOf(ChartFeed.NETFLIX, ChartFeed.TENCENT), networks.take(2))
        assertTrue(networks.all { it.network > 0 && it.type == "tv" })
        assertEquals(networks.size, networks.map { it.network }.distinct().size)
        assertEquals(ChartFeed.entries.toSet(), (networks + ChartFeed.charts).toSet())
        assertEquals(ChartFeed.MOVIES, ChartFeed.charts.first())
        assertEquals(0, chartPartitionScore(ChartFeed.NETFLIX, "热门剧集"))
        assertEquals(0, chartPartitionScore(ChartFeed.VARIETY, "热门电影"))
        assertTrue(chartPartitionScore(ChartFeed.VARIETY, "热门综艺") > 0)
    }

    @Test fun movieAndSeriesFallbackPreferMatchingSiteSections() {
        val categories = listOf("动漫筛选", "电影", "热门剧集", "电影榜单", "热门电影", "高分剧集").mapIndexed { index, name ->
            HomeViewModel.Partition(MovieSort.SortData(index.toString(), name),
                HomeViewModel.PartitionState.Idle, emptyList(), 1, 2)
        }
        assertEquals("热门电影", chartPartition(ChartFeed.MOVIES, categories)?.sort?.name)
        assertEquals("电影榜单", chartPartition(ChartFeed.TOP_MOVIES, categories)?.sort?.name)
        assertEquals("热门剧集", chartPartition(ChartFeed.SERIES, categories)?.sort?.name)
        assertEquals("高分剧集", chartPartition(ChartFeed.TOP_SERIES, categories)?.sort?.name)
        assertEquals("电影榜单", chartPartition(ChartFeed.WEEK, categories)?.sort?.name)
        assertNull(chartPartition(ChartFeed.MOVIES, categories.take(1)))
        assertNull(chartPartition(ChartFeed.SERIES, categories.map { it.copy(state = HomeViewModel.PartitionState.Error) }))
    }

    @Test fun pagesMergeInOrderAndStopWhenNothingNewArrives() {
        val film = ChartTitle(8,"movie","A",2012,"",8.0)
        val show = film.copy(type = "tv", name = "B")
        val one = ChartState(ChartFeed.TODAY, 1).withPage(ChartPage(listOf(film), true), false)
        val two = one.withPage(ChartPage(listOf(film, show), true), false)
        assertTrue(two.more)
        assertEquals(listOf(film, show), two.items)
        assertFalse(two.withPage(ChartPage(listOf(show), true), false).more)
        assertEquals(ChartStatus.STALE, one.withPage(ChartPage(listOf(film), true), true).status)
    }
}
