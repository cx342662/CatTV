package com.github.avbox.osc.ui.music

import org.junit.Assert.assertEquals
import org.junit.Test

class MusicCoverTest {
    @Test fun largerVariantsKeepOriginalAndSingerAsFallbacks() {
        val original = "https://img1.kuwo.cn/star/albumcover/120/1_120.jpg"
        val portrait = "https://y.gtimg.cn/music/photo_new/T001R150x150M000singer123.jpg"
        assertEquals(listOf("https://img1.kuwo.cn/star/albumcover/500/1_500.jpg", original,
            portrait.replace("150x150", "500x500"), portrait), musicCoverCandidates(original, portrait))
        assertEquals(2, musicCoverCandidates(original, original).size)
    }

    @Test fun signedImagesAndOtherSitesAreNotModified() {
        listOf("https://img.kuwo.cn/star/starheads/120/photo.jpg?token=1",
            "https://img.kuwo.cn/star/starheads/120/photo.jpg|Referer=test",
            "https://other.test/star/albumcover/120/photo.jpg",
            "https://y.gtimg.cn/music/photo_new/T001R800x800M000test.jpg"
        ).forEach { assertEquals(listOf(it), musicCoverCandidates(it, "")) }
    }

    @Test fun labelUsesOriginalPixelsAndFitsInsideTheTransparentRecord() {
        assertEquals(162f, labelDiameterPx(120, 240, 1000), .001f)
        assertEquals(384f, labelDiameterPx(2048, 2048, 1000), .001f)
        assertEquals(0f, labelDiameterPx(0, 0, 1000), .001f)
    }

    @Test fun labelsSplitAlbumButKeepHyphenatedNames() {
        assertEquals(MusicTrackLabel("歌曲", "专辑"), musicTrackLabel("歌曲 - 专辑", "歌手"))
        assertEquals(MusicTrackLabel("A-B", ""), musicTrackLabel("歌手 — A-B", "歌手"))
        assertEquals(MusicTrackLabel("A-B", ""), musicTrackLabel("A-B - 歌手", "歌手"))
    }
}
