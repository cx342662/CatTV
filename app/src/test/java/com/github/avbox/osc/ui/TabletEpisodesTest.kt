package com.github.avbox.osc.ui

class TabletEpisodesTest {
    @org.junit.Test fun columnsFit() {
        check(episodeColumns(1120f,true) == 5)
        check(episodeColumns(787f,true) == 3)
        check(episodeColumns(360f,false) == 2)
        check(episodeCardWidthPx(1088,16,24,5) == 204)
    }
}
