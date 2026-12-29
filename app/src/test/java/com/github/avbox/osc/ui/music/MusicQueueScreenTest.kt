package com.github.avbox.osc.ui.music

import org.junit.Assert.assertEquals
import org.junit.Test

class MusicQueueScreenTest {
    @Test
    fun searchPreservesOriginalIndicesIncludingDuplicateNamesAcrossGroups() {
        val songs = listOf("Past", "Blue", "Present", "Future", "Blue", "BLUE moon")
        assertEquals(listOf(1, 4, 5), musicQueueIndices(songs, "  bLuE ", 1, 3))
        assertEquals(emptyList<Int>(), musicQueueIndices(songs, "unknown", 0, 3))
    }

    @Test
    fun rangeSelectionIncludesOnlyExistingTracksAndAllRestoresOriginalOrder() {
        val songs = List(12) { it.toString() }
        assertEquals((0..4).toList(), musicQueueIndices(songs, "", 1, 5))
        assertEquals((5..9).toList(), musicQueueIndices(songs, "", 2, 5))
        assertEquals(listOf(10, 11), musicQueueIndices(songs, "  ", 3, 5))
        assertEquals(songs.indices.toList(), musicQueueIndices(songs, "", 0, 5))
        assertEquals(emptyList<Int>(), musicQueueIndices(emptyList(), "", 0, 5))
    }

    @Test
    fun missingAndAlbumCoversStayOffTrackRows() {
        assertEquals("", musicTrackCover(null, "artist.jpg"))
        assertEquals("", musicTrackCover("  ", "artist.jpg"))
        assertEquals("", musicTrackCover("artist.jpg", "artist.jpg"))
        assertEquals("", musicTrackCover("artist.jpg ", " artist.jpg"))
        assertEquals("song.jpg", musicTrackCover("song.jpg", "artist.jpg"))
    }

    @Test
    fun searchingTheAlbumStillFindsTheCorrectTrackInALongQueue() {
        val tracks = List(200) { if (it == 186) "晴天 - 叶惠美" else "其他" }
        assertEquals(listOf(186), musicQueueIndices(tracks, "叶惠美", 2, 20))
        assertEquals(listOf(186), musicQueueIndices(tracks, "晴天", 0, 20))
    }
}
