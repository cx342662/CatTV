package com.github.avbox.osc.util

import com.github.avbox.osc.bean.ChartFeed
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeCardSettingsTest {
    @Test fun freshHomeOmitsChartsAndPlatformsWithOrWithoutSources() {
        val hidden = setOf(HomeShelf.PLATFORMS, HomeShelf.POPULAR, HomeShelf.STREAMING)
        val settings = homeShelves("{}")
        assertEquals(hidden, settings.filterValues { !it.visible }.keys)
        assertEquals(emptyMap<Int, List<HomeShelf>>(), discoverySlots(settings, 0, 0))
        val grid = homeShelves("{}", "main", horizontal = false)
        assertEquals(emptyMap<Int, List<HomeShelf>>(), discoverySlots(grid, 10, 2, includeCategories = true))
        val defaults = defaultHomeRows(listOf(HomeRow("category:1", "1", "Movies")))
        assertEquals(hidden, defaults.filterNot { it.visible }.mapNotNull { it.shelf }.toSet())
        assertEquals(defaults, orderedHomeRows("{}", "main", defaults))
        assertEquals(listOf(HomeRow.shelf(HomeShelf.CATEGORIES).key, HomeRow.RECOMMENDED, "category:1", HomeRow.BRANDS),
            defaults.filter { it.visible }.map { it.key })
    }

    @Test fun savedLayoutsKeepDiscoveryRowsUntilSwitchedOffOrReset() {
        val old = """{"@rows:main":[{"key":"shelf_POPULAR","visible":true},{"key":"shelf_PLATFORMS","visible":false}]}"""
        val defaults = defaultHomeRows(emptyList())
        val active = homeShelves(old, "main")
        assertEquals(listOf(HomeShelf.POPULAR), discoverySlots(active, 8, 2)[2])
        assertEquals(false, homeShelves(old, "other").getValue(HomeShelf.POPULAR).visible)
        val switched = updateHomeShelf(old, HomeShelf.POPULAR, ShelfPlacement(visible = false))
        assertEquals(false, homeShelves(switched, "main").getValue(HomeShelf.POPULAR).visible)
        val reset = saveHomeRows(old, "main", defaults, reset = true)
        assertEquals(defaults, orderedHomeRows(reset, "main", defaults))
    }

    @Test fun categoryStripRespectsOldStylesAndNavigationUntilTheUserChangesIt() {
        val shelf = HomeShelf.CATEGORIES
        val navigation = updateHomeCardLayout("{}", "main", "@navigation", 16)
        assertEquals(false, homeShelves(navigation, "main").getValue(shelf).visible)
        assertEquals(true, homeShelves(navigation, "other").getValue(shelf).visible)
        assertEquals(false, homeShelves("{}", categoryStyle = CategoryStyle.Hidden).getValue(shelf).visible)
        val defaults = defaultHomeRows(emptyList())
        val rows = orderedHomeRows(navigation, "main", defaults)
        assertEquals(false, rows.first().visible)
        val legacy = saveHomeRows(navigation, "main", rows.drop(1).reversed(), false)
        assertEquals(rows.take(1) + rows.drop(1).reversed(), orderedHomeRows(legacy, "main", defaults))
        val enabled = saveHomeRows(legacy, "main", defaults, false)
        assertEquals(true, homeShelves(enabled, "main").getValue(shelf).visible)
        assertEquals(CategoryStyle.Classic, categoryDisplayStyle(enabled, CategoryStyle.Hidden))
        val hidden = updateCategoryVisibility(enabled, CategoryStyle.Hidden)
        assertEquals(CategoryStyle.Hidden, categoryDisplayStyle(hidden, CategoryStyle.Stamp))
        val auto = updateCategoryVisibility(hidden, CategoryStyle.Auto)
        assertEquals(false, homeShelves(auto, "main").getValue(shelf).visible)
        assertEquals(16, homeCardLayout(auto, "main", "@navigation"))
    }

    @Test fun gridStripIsOptInAndAppearsOnceAtChosenRow() {
        val shelf = HomeShelf.CATEGORIES
        val original = homeShelves("{}", horizontal = false)
        assertEquals(false, original.getValue(shelf).visible)
        val stored = updateHomeShelf("{}", shelf, ShelfPlacement(after = 3))
        val settings = homeShelves(stored, horizontal = false)
        assertEquals(listOf(shelf), discoverySlots(settings, 10, 2, true)[3])
        assertEquals(1, discoverySlots(settings, 10, 2, true).values.flatten().count { it == shelf })
        assertEquals(false, discoverySlots(settings, 10, 2).values.flatten().contains(shelf))
        assertEquals(true, discoverySlots(settings, 1, 2, true)[1].orEmpty().contains(shelf))
    }

    @Test fun sizePreferencesDoNotAffectVisibilityOrderOrOtherSources() {
        val config = updateHomeShelf("{}", HomeShelf.STREAMING, ShelfPlacement(visible = false, after = 2))
        val next = updateShelfSize(updateShelfSize(config, ShelfArea.STREAMING, ShelfSize.LARGE),
            ShelfArea.CATEGORIES, ShelfSize.SMALL)
        assertEquals(homeShelves(config), homeShelves(next))
        assertEquals(ShelfSize.SMALL, shelfSize(next, ShelfArea.CATEGORIES))
        assertEquals(ShelfSize.LARGE, shelfSize(next, ShelfArea.STREAMING))
        assertEquals(ShelfSize.MEDIUM, shelfSize(next, ShelfArea.POPULAR))
        assertEquals(ShelfSize.MEDIUM, shelfSize("bad", ShelfArea.BRANDS))
        assertEquals(false, homeCardsEnabled(next))
    }

    @Test fun resizingPlatformsPreservesThePreviousLineupAndHasItsOwnDefault() {
        val shelf = HomeShelf.PLATFORMS
        val placement = ShelfPlacement(after = 2, order = ChartFeed.platforms.reversed(), hidden = setOf(ChartFeed.TVB))
        val previous = updateShelfSize(updateHomeShelf("{}", shelf, placement), ShelfArea.STREAMING, ShelfSize.LARGE)
        assertEquals(ShelfSize.MEDIUM, shelfSize(previous, ShelfArea.PLATFORMS))
        val small = updateShelfSize(previous, ShelfArea.PLATFORMS, ShelfSize.SMALL)
        assertEquals(ShelfSize.SMALL, shelfSize(small, ShelfArea.PLATFORMS))
        assertEquals(ShelfSize.LARGE, shelfSize(small, ShelfArea.STREAMING))
        assertEquals(homeShelves(previous), homeShelves(small))
        val hidden = updateHomeShelf(small, shelf, placement.copy(visible = false))
        assertEquals(ShelfSize.SMALL, shelfSize(hidden, ShelfArea.PLATFORMS))
        assertEquals(previous, updateShelfSize(small, ShelfArea.PLATFORMS, ShelfSize.MEDIUM))
    }

    @Test fun layoutSwitchRestoresFullyHiddenFeedsAndPreservesPartialChoices() {
        val shelf = HomeShelf.PLATFORMS
        val placement = ShelfPlacement(visible = false, order = ChartFeed.platforms.reversed())
        val rows = defaultHomeRows(emptyList()).map { if (it.shelf == shelf) it.copy(visible = true) else it }
        fun show(hidden: Set<ChartFeed>): ShelfPlacement {
            val config = updateHomeShelf("{}", shelf, placement.copy(hidden = hidden))
            return homeShelves(saveHomeRows(config, "site", rows, reset = false)).getValue(shelf)
        }
        assertEquals(placement.order, show(ChartFeed.platforms.toSet()).feeds(shelf))
        assertEquals(placement.order.drop(1), show(setOf(placement.order.first())).feeds(shelf))
    }

    @Test fun addingNewFeedsPreservesPreviousOrderAndHiddenChoices() {
        val shelf = HomeShelf.PLATFORMS
        val old = ChartFeed.platforms.take(12).reversed()
        val prefs = updateHomeShelf("{}", shelf, ShelfPlacement(order = old, hidden = setOf(ChartFeed.NETFLIX)))
        val saved = homeShelves(prefs)
        assertEquals(old.dropLast(1) + ChartFeed.platforms.drop(12), saved.getValue(shelf).feeds(shelf))
        assertEquals(ChartFeed.platforms, saved.getValue(HomeShelf.STREAMING).feeds(HomeShelf.STREAMING))
        assertEquals(ChartFeed.charts, saved.getValue(HomeShelf.POPULAR).feeds(HomeShelf.POPULAR))
    }

    @Test fun legacyNavigationMovesOutOfMovieRows() {
        val legacy = """{"source":{"movies":16}}"""
        assertEquals(-1, homeCardLayout(legacy, "source", "movies"))
        assertEquals(16, homeCardLayout(legacy, "source", "@navigation"))
        val disabled = updateHomeCardLayout(legacy, "source", "@navigation", -1)
        assertEquals(-1, homeCardLayout(disabled, "source", "@navigation"))
    }

    @Test fun presentationIsScopedAndLegacySelectionsKeepDefaults() {
        val saved = """{"source":{"movies":5},"@presentation":{"source":{"movies":{"size":2,"title":false,"year":false}}}}"""
        assertEquals(CardPresentation(2, false, false), cardPresentation(saved, "source", "movies"))
        assertEquals(CardPresentation(), cardPresentation(saved, "source", "series"))
        assertEquals(CardPresentation(), cardPresentation(saved, "other", "movies"))
        assertEquals(5, homeCardLayout(saved, "source", "movies"))
    }

    @Test fun damagedPresentationFallsBackWithoutBreakingLayout() {
        assertEquals(CardPresentation(), cardPresentation("invalid", "source", "movies"))
        assertEquals(CardPresentation(2), cardPresentation("""{"@presentation":{"source":{"movies":{"size":99}}}}""", "source", "movies"))
    }

    @Test fun onlyReferenceChoicesAreExposedAndOldExtraLayoutsFallBack() {
        assertEquals(listOf(1, 0, 38, 39, 40, 41, 5, 6, 2, 8, 14, 7, 10, 11, 12, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37), referenceHomeCardLayouts)
        for (layout in referenceHomeCardLayouts) {
            val saved = updateHomeCardLayout("{}", "source", "movies", layout)
            assertEquals(layout, homeCardLayout(saved, "source", "movies"))
        }
        assertEquals(-1, homeCardLayout("{\"source\":{\"movies\":3}}", "source", "movies"))
        assertEquals(-1, homeCardLayout("{\"source\":{\"movies\":9}}", "source", "movies"))
    }

    @Test fun disablingPreservesSelectionAndReenablingRestoresIt() {
        val selected = updateHomeCardLayout("{}", "source", "movies", 5)
        val off = toggleHomeCards(selected, false, "Vertical")
        assertEquals(false, homeCardsEnabled(off))
        assertEquals(-1, homeCardLayout(off, "source", "movies"))
        val on = toggleHomeCards(off, true, "Vertical")
        assertEquals(true, homeCardsEnabled(on))
        assertEquals(5, homeCardLayout(on, "source", "movies"))
        assertEquals(false, homeCardsEnabled("{}"))
    }

    @Test fun portraitDeckCanBeSavedAndRestored() {
        assertEquals(14, homeCardLayout(updateHomeCardLayout("{}", "source", "movies", 14), "source", "movies"))
    }
    @Test fun layoutSurvivesSerializationAndIsScopedToSourceAndSection() {
        val first = updateHomeCardLayout("{}", "source-A", "movies", 5)
        val second = updateHomeCardLayout(first, "source-A", "series", 1)
        val third = updateHomeCardLayout(second, "source-B", "movies", 8)
        assertEquals(5, homeCardLayout(third, "source-A", "movies"))
        assertEquals(1, homeCardLayout(third, "source-A", "series"))
        assertEquals(8, homeCardLayout(third, "source-B", "movies"))
        assertEquals(-1, homeCardLayout(third, "source-C", "movies"))
    }

    @Test fun malformedAndUnknownValuesKeepExistingHomeLayout() {
        assertEquals(-1, homeCardLayout("broken", "source", "movies"))
        assertEquals(-1, homeCardLayout("{\"source\":{\"movies\":99}}", "source", "movies"))
        assertEquals(-1, homeCardLayout("{\"source\":null}", "source", "movies"))
    }

    @Test fun sourceAndSectionNamesAreEscaped() {
        val encoded = updateHomeCardLayout("{}", "a\"b", "x\\y", 14)
        assertEquals(14, homeCardLayout(encoded, "a\"b", "x\\y"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun invalidSelectionCannotBeSaved() {
        updateHomeCardLayout("{}", "source", "movies", 999)
    }

    @Test fun rowsPreserveOtherSourcesAndInsertNewCategoriesAheadOfTheLastChart() {
        fun row(i: Int) = HomeRow("category:$i", i.toString(), "Group $i")
        val defaults = defaultHomeRows((1..5).map(::row))
        assertEquals(HomeShelf.STREAMING, defaults.last().shelf)
        assertEquals(1, defaults.count { it.shelf == HomeShelf.PLATFORMS })
        val initial = updateHomeCardLayout("{}", "abc", "x", 5)
        val custom = moveHomeRow(defaults, defaults.lastIndex, 2).map {
            if (it.categoryId == "3") it.copy(visible = false) else it
        }
        val saved = saveHomeRows(initial, "abc", custom, false)
        assertEquals(custom, orderedHomeRows(saved, "abc", defaults))
        assertEquals(defaults, orderedHomeRows(saved, "other", defaults))
        val fresh = orderedHomeRows(saved, "abc", defaultHomeRows((2..6).map(::row)))
        assertEquals(1, fresh.count { it.categoryId == "6" })
        assertEquals(false, fresh.first { it.categoryId == "3" }.visible)
        assertEquals(false, fresh.any { it.categoryId == "1" })
        assertEquals(5, homeCardLayout(saved, "abc", "x"))
        assertEquals(defaults, orderedHomeRows(saveHomeRows(saved, "abc", defaults, true), "abc", defaults))
        assertEquals(false, homeCardsEnabled(saveHomeRows("{}", "abc", custom, false)))
    }

    @Test fun eachShelfRemembersItsOrderAndVisibilityAndDoesNotEnableCustomCards() {
        val initial = homeShelves("{}")
        val platforms = HomeShelf.PLATFORMS
        val latest = initial.getValue(platforms)
        val feeds = latest.feeds(platforms)
        val custom = latest.move(platforms, 3, -1).copy(visible = true, after = 0, hidden = setOf(feeds.first()))
        val streaming = updateHomeShelf("{}", HomeShelf.STREAMING, ShelfPlacement(visible = true))
        val saved = updateHomeShelf(streaming, platforms, custom)
        val decoded = homeShelves(saved)
        assertEquals(false, homeCardsEnabled(saved))
        assertEquals(feeds.drop(1).toMutableList().apply { add(1, removeAt(2)) }, decoded.getValue(platforms).feeds(platforms))
        assertEquals(feeds, decoded.getValue(HomeShelf.STREAMING).feeds(HomeShelf.STREAMING))
        val slots = discoverySlots(decoded, 10, 2)
        assertEquals(listOf(HomeShelf.PLATFORMS), slots[0])
        assertEquals(listOf(HomeShelf.STREAMING), slots[ShelfPlacement.END])
        val off = homeShelves(updateHomeShelf(saved, HomeShelf.POPULAR, ShelfPlacement(visible = false)))
        assertEquals(false, discoverySlots(off, 1, 2).values.flatten().contains(HomeShelf.POPULAR))
        assertEquals(custom, off.getValue(platforms))
    }
}
