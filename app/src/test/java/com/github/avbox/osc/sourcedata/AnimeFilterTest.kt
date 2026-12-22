package com.github.avbox.osc.sourcedata

import com.github.avbox.osc.bean.MovieSort
import org.junit.Test
import com.github.avbox.osc.util.ShelfPlacement

class AnimeFilterTest {
    @Test fun singleEntryIndependentOfSource() {
        val old = MovieSort.SortData("a","动漫筛选")
        val list = animeSorts(listOf(old, MovieSort.SortData("tv","剧集筛选")))
        check(animeSorts(list).count { it.name == "动漫筛选" } == 1)
        check(list.last().id == ANIME_ID)
        check(animeParams(mapOf("year" to "2024","order" to "score"),2)["tags"] == "动画,2024")
        check(animeParams(emptyMap(),2)["start"] == "20")
    }

    @Test fun regionsAndPosterFallback() {
        val anime = animeSorts(listOf(MovieSort.SortData("tv","电视"))).first { it.id == ANIME_ID }
        check(anime.filters.any { it.key == "region" })
        check(animeParams(mapOf("region" to "日本", "year" to "2025"), 1)["tags"] == "动画,日本,2025")
        check(animeParams(mapOf("region" to ""), 1)["tags"] == "动画")
        val raw = """{"items":[{"id":"1","title":"甲","pic":{"normal":"small","large":"big"}},{"id":"2","title":"乙","pic":{"normal":"","large":"fallback"}}]}"""
        check(parseAnimePage(raw,1).movie!!.videoList!!.map { it.pic } == listOf("small","fallback"))
    }

    @Test fun moviePageOmitsPromotions() {
        val page = parseAnimePage("""{"total":500,"items":[{"id":"film_genre_31"},{"id":"123","title":"动画","year":"2024","rating":{"value":8.1},"pic":{"normal":"poster"}}]}""",1)
        check(page.movie!!.pagecount == 25)
        val video = page.movie!!.videoList!!.single()
        check(video.doubanId == "123" && video.pic == "poster" && video.doubanScore == 8.1)
    }

    @Test fun hideAndRepositionOnlyTheInjectedFilter() {
        val source = listOf(MovieSort.SortData("anime","动漫"), MovieSort.SortData("film","电影"))
        val all = animeSorts(source)
        check(placeAnimeFilter(all, ShelfPlacement(visible = false)) == source)
        check(placeAnimeFilter(all, ShelfPlacement(after = 0)).first().id == ANIME_ID)
        check(placeAnimeFilter(all, ShelfPlacement(after = 1))[1].id == ANIME_ID)
        check(placeAnimeFilter(all, ShelfPlacement(after = 50)).last().id == ANIME_ID)
    }
}
