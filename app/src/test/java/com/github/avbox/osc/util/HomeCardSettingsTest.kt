package com.github.avbox.osc.util

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeCardSettingsTest {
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
        assertEquals(listOf(1, 0, 5, 6, 2, 8, 14, 7, 10, 11, 12, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37), referenceHomeCardLayouts)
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
}
