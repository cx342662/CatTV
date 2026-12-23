package com.github.avbox.osc.ui.page

import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.ui.player.cinemaRows
import com.github.avbox.osc.ui.player.CinemaAction
import org.junit.Assert.*
import org.junit.Test

class HomeCardOptionsTest {
    @Test fun absoluteDiskEpisode() {
        val name = "[536.7MB]凡人修仙传 第205集 S04E05 2160p.mkv"
        assertEquals(205, com.github.avbox.osc.bean.DiskFileLabel.parse(name, null).episode)
        assertEquals(205, com.github.avbox.osc.bean.DiskFileLabel.parse("[536MB]凡人修仙传.205.魔道争锋.mkv", null).episode)
    }

    @Test fun assTextFallback() {
        val result = com.github.avbox.osc.subtitle.assAsSrt("Dialogue: 0,0:00:01.20,0:00:02.30,Default,,0,0,0,,你好,世界")
        assertTrue(result.contains("00:00:01,200 --> 00:00:02,300"))
        assertTrue(result.contains("你好,世界"))
    }

    private fun video(site: String, key: String, title: String, category: String?) = Movie.Video().apply {
        sourceKey = site
        id = key
        name = title
        type = category
        note = "更新至195集"
    }

    @Test fun usesSameSourceCategoryForRecommendations() {
        val first = video("a", "1", "遮天", null)
        val second = video("a", "2", "凡人修仙传", null)
        val hints = recommendationHints(listOf(first, second), listOf(
            video("a", "1", "遮天", "动漫"), video("a", "3", "凡人修仙传", "动漫"),
            video("b", "2", "凡人修仙传", "电视剧")))
        assertEquals("动漫", hints[first])
        assertEquals("动漫", hints[second])
        assertNull(first.type)
    }

    @Test fun ambiguousRecommendationsKeepOriginal() {
        val item = video("a", "1", "遮天", null)
        assertTrue(recommendationHints(listOf(item), listOf(
            video("a", "2", "遮天", "动漫"), video("a", "3", "遮天", "剧集"))).isEmpty())
    }

    @Test fun movesAndHidesControls() {
        val rows = cinemaRows("Speed,Timer|More,Cast,Pip,Danmu,Audio,Video,Episodes|Subtitle")
        assertEquals(CinemaAction.Speed, rows.first().first())
        assertEquals(CinemaAction.Subtitle, rows.last().first())
        assertEquals(rows, cinemaRows("Speed,Volume,Timer|More,Cast,Pip,Danmu,Audio,Video,Episodes|Subtitle,Brightness"))
        assertEquals(cinemaRows(""), cinemaRows("Speed|Speed|More"))
    }

    @Test fun iconGrouping() {
        assertEquals("GIF", LibraryIcon("a", "https://example.org/m.GIF?v=1").groupName())
        assertEquals("Emby", LibraryIcon("b", "https://cx342662.github.io/tubiao/icons/emby/b.png").groupName())
    }
}
