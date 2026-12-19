package com.github.avbox.osc.ui

import com.github.avbox.osc.util.TmdbImages
import org.junit.Assert.assertEquals
import org.junit.Test

class TitleArtworkTest {
    @Test fun logoSizesAndFormats() {
        val base = "https://example.org/t/p"
        for (path in listOf("/title.png", "/title.svg")) {
            assertEquals(listOf("$base/w500/title.png", "$base/original/title.png"),
                TmdbImages.logoCandidates("$base/", path))
        }
        assertEquals(emptyList<String>(), TmdbImages.logoCandidates(base, ""))
    }
}
