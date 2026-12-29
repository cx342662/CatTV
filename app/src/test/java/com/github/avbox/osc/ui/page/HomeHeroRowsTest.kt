package com.github.avbox.osc.ui.page

import com.github.avbox.osc.bean.Movie
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeHeroRowsTest {
    private fun film(id: String) = Movie.Video().apply {
        this.id = id
        name = "Movie $id"
    }

    private fun operation(id: String) = film(id).apply { action = id }

    @Test fun panelUsesOnlyOneSiteImageAndLeavesTheEntireRowInPlace() {
        val first = operation("settings").apply { pic = "panel-1" }
        val second = operation("login").apply { pic = "panel-2" }
        val cards = listOf(operation("no-image"), first, second)
        val rows = homeHeroRows(true, cards, listOf(film("other")), 7, fixedPoster = true)
        assertEquals(listOf(first), rows.posters)
        assertEquals(cards, rows.recommendations)
        assertTrue(homeHeroRows(false, cards, null, 7, fixedPoster = true).posters.isEmpty())
        assertTrue(homeHeroRows(true, cards.take(1), null, 7, fixedPoster = true).posters.isEmpty())
    }

    @Test fun disabledCarouselKeepsAllRecommendationsAndIgnoresSavedSelection() {
        val cards = listOf(operation("login"), film("1"), film("2"))
        val result = homeHeroRows(false, cards, listOf(film("3")), limit = 1)
        assertTrue(result.posters.isEmpty())
        assertEquals(cards, result.recommendations)
    }

    @Test fun mixedRowFillsPostersFromFilmsAndKeepsActionsInOriginalOrder() {
        val login = operation("login")
        val clear = operation("clear")
        val films = listOf(film("1"), film("2"), film("3"))
        val cards = listOf(login, films[0], clear, films[1], films[2])
        val result = homeHeroRows(true, cards, null, limit = 2)
        assertEquals(films.take(2), result.posters)
        assertEquals(listOf(login, clear, films[2]), result.recommendations)
    }

    @Test fun allOperationsLeaveNoPostersOrRatingsToPrefetch() {
        val cards = listOf("夸克注册", "夸克扫码登录", "夸克 Cookie 手动输入", "清除夸克网盘 Cookie")
            .mapIndexed { index, title -> film(index.toString()).apply { name = title } }
        val result = homeHeroRows(true, cards, null, limit = 1)
        assertTrue(result.posters.isEmpty())
        assertEquals(cards, result.recommendations)
    }

    @Test fun chosenCategoryExcludesActionsWithoutConsumingRecommendations() {
        val cards = listOf(film("1"), film("2"))
        val poster = film("3")
        val result = homeHeroRows(true, cards, listOf(operation("login"), poster), limit = 1)
        assertEquals(listOf(poster), result.posters)
        assertEquals(cards, result.recommendations)
    }

    @Test fun ordinaryFolderAndBareLoginStayClickableOutsideCarousel() {
        val folder = film("dir").apply { tag = "folder" }
        val login = film("login").apply { name = "登录" }
        val movie = film("movie").apply { name = "我在云端" }
        val result = homeHeroRows(true, listOf(folder, login, movie), null, limit = 1)
        assertEquals(listOf(movie), result.posters)
        assertEquals(listOf(folder, login), result.recommendations)
    }

    @Test fun shortRowsKeepTheirExistingPresentation() {
        val cards = listOf(film("1"), film("2"))
        val result = homeHeroRows(true, cards, null, limit = 2)
        assertEquals(cards, result.posters)
        assertEquals(cards, result.recommendations)
    }
}
