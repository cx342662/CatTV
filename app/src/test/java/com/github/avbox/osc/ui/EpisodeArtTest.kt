package com.github.avbox.osc.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class EpisodeArtTest {
    @Test fun stillThenSiteThenMatchedPoster() {
        assertEquals(listOf("still", "site", "matched"), episodeArtUrls("still", "site", "matched"))
    }

    @Test fun movieWithoutStillCanRecoverFromBadSiteCover() {
        assertEquals(listOf("bad", "poster"), episodeArtUrls(null, "bad", "poster"))
    }

    @Test fun repeatedUrlsDoNotLoop() {
        assertEquals(listOf("same"), episodeArtUrls("same", " same ", "same"))
    }

    @Test fun missingUrlsAllowDisplayedArtwork() {
        assertEquals(emptyList<String>(), episodeArtUrls(null, "  ", ""))
    }
}
