package com.github.avbox.osc.sourcedata

import com.github.avbox.osc.bean.MovieSort
import org.junit.Test

class AnimeFilterTest {
    @Test fun singleEntryIndependentOfSource() {
        val old = MovieSort.SortData("a","动漫筛选")
        val list = animeSorts(listOf(old, MovieSort.SortData("tv","剧集筛选")))
        check(animeSorts(list).count { it.name == "动漫筛选" } == 1)
        check(list.last().id == ANIME_ID)
        check(animeParams(mapOf("year" to "2024","order" to "score"),2)["tags"] == "动画,2024")
        check(animeParams(emptyMap(),2)["start"] == "20")
    }

    @Test fun moviePageOmitsPromotions() {
        val page = parseAnimePage("""{"total":500,"items":[{"id":"film_genre_31"},{"id":"123","title":"动画","year":"2024","rating":{"value":8.1},"pic":{"normal":"poster"}}]}""",1)
        check(page.movie!!.pagecount == 25)
        val video = page.movie!!.videoList!!.single()
        check(video.doubanId == "123" && video.pic == "poster" && video.doubanScore == 8.1)
    }
}
