package com.github.avbox.osc.util

import org.junit.Assert.*
import org.junit.Test
import okhttp3.HttpUrl.Companion.toHttpUrl

class CloudMediaTest {
    private val root = "https://host.test/user/dav/"

    private fun file(path: String): LibraryItem {
        val url = root.toHttpUrl().newBuilder().addPathSegments(path).build()
        return CloudMedia.identify(LibraryItem(path.substringAfterLast('/'), url.toString(), false), root)
    }

    @Test fun extractsReleaseLabelsWithoutChangingTheStream() {
        val movie = file("电影/[资源组]流浪地球2.2023.2160p.WEB-DL.H265.mkv")
        assertEquals("流浪地球2", movie.metadata.title)
        assertEquals("2023", movie.year)
        assertTrue(movie.metadata.quality.contains("2160P"))
        assertTrue(movie.path.endsWith("2160p.WEB-DL.H265.mkv"))
        assertTrue(movie.title.endsWith(".mkv"))
        val dual = file("[4K]星际穿越.Interstellar.2014.BluRay.mkv")
        assertEquals("星际穿越", dual.metadata.title)
        assertEquals("Interstellar", dual.metadata.original)
        assertEquals("1917", file("1917.2019.1080p.mkv").metadata.title)
        assertEquals("2001 A Space Odyssey", file("2001.A.Space.Odyssey.1968.mkv").metadata.title)
        assertEquals("John Wick 2", file("John_Wick_2.mp4").metadata.title)
    }

    @Test fun seriesAndNumberedFilesUseTheCorrectFolder() {
        val tv = file("三体 (2024)/Season 1/02.mkv")
        assertEquals("三体", tv.metadata.title)
        assertEquals("2024", tv.year)
        assertEquals("S01E02", tv.metadata.episodeLabel)
        assertEquals("tv", tv.metadata.mediaType)
        val tagged = file("Some.Show.S02E12.1080p.WEBRip.AAC.mkv")
        assertEquals("Some Show", tagged.metadata.title)
        assertEquals("S02E12", tagged.metadata.episodeLabel)
        assertEquals("花开", file("花开.第十二集.mp4").metadata.title)
        assertEquals("E12", file("花开.第十二集.mp4").metadata.episodeLabel)
        assertEquals("02", file("02.mkv").metadata.title)
        assertEquals("02", file("电影/02.mkv").metadata.title)
        assertEquals(123, file("Film (2023) {tmdb-123}.mp4").metadata.tmdbId)
    }

    @Test fun sidecarsAreNotListedOrSharedAcrossFilms() {
        val names = listOf("a.mp4", "B.mkv", "a-poster.JPG", "b.nfo", "poster.jpg", "movie.nfo",
            "child/B.jpg", "../B.png", "https://other.test/B.webp")
        val items = PersonalLibrary.dav("<multistatus>" + names.joinToString("") {
            "<response><href>$it</href></response>"
        } + "</multistatus>", root)
        assertEquals(2, items.size)
        val first = items.single { it.title == "a.mp4" }
        val second = items.single { it.title == "B.mkv" }
        assertEquals(root + "a-poster.JPG", first.poster)
        assertNull(first.nfo)
        assertNull(second.poster)
        assertEquals(root + "b.nfo", second.nfo)
    }
}
