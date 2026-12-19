package com.github.avbox.osc.ui

class PlaybackRatingTest {
    @org.junit.Test fun supportedBands() {
        listOf("0+", "6+", "12+", "15+", "18+").forEachIndexed { i, label ->
            check(vodRating(mapOf("TW" to label)) == i)
        }
        check(vodRating(emptyMap()) == null)
        check(vodRating(emptyMap(), genres = listOf("剧情")) == 1)
        check(vodRating(emptyMap(), ageHint = 2, genres = listOf("剧情")) == 2)
        check(vodRating(mapOf("US" to "PG", "TW" to "12+")) == 2)
    }
}
