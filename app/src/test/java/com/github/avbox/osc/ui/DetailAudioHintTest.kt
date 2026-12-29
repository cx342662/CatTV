package com.github.avbox.osc.ui

import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.util.resolveMusicSite
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailAudioHintTest {
    private val mixedSite = "综合资源"
    private val tracks = mutableListOf(VodInfo.VodSeries("01", "https://example.test/play?id=1"))
    private val opaqueTrack = VodInfo(
        playFlag = "默认",
        seriesMap = linkedMapOf("默认" to tracks),
    )

    @Test
    fun musicSiteRecognizedBeforeResolvingTrackUrl() {
        assertTrue(DetailPlaybackPolicy.audioCandidate(opaqueTrack, "🐈小猫 | 音乐"))
    }

    @Test
    fun searchUsesSourceMetadataBeforeVisitingHome() {
        val source = SourceBean().apply { api = "csp_Kuwo" }
        assertTrue(DetailPlaybackPolicy.audioCandidate(opaqueTrack, "搜索", source))
        assertFalse(DetailPlaybackPolicy.audioCandidate(opaqueTrack.copy(playFlag = "MV"), "搜索", source))
        val book = SourceBean().apply { key = "听书" }
        assertTrue(DetailPlaybackPolicy.audioCandidate(opaqueTrack, "搜索", book))
    }

    @Test
    fun detailHonorsTheResolvedSourceInsteadOfItsDisplayName() {
        val source = SourceBean()
        source.resolveMusicSite(listOf("专辑", "歌单"))
        assertTrue(DetailPlaybackPolicy.audioCandidate(opaqueTrack, "综合", source))
        source.name = "音乐"
        source.resolveMusicSite(listOf("电影", "音乐", "电视剧"))
        val mixed = opaqueTrack.copy(sourceName = "音乐", name = "音乐之声")
        assertFalse(DetailPlaybackPolicy.audioCandidate(mixed, "音乐", source))
        assertTrue(DetailPlaybackPolicy.audioCandidate(mixed.copy(type = "有声书"), "音乐", source))
    }

    @Test
    fun supportsSimplifiedAndTraditionalAudioSites() {
        for (site in listOf("小猫 | 听书", "小貓 | 聽書", "小貓 | 音樂", "有声书", "有聲書")) {
            assertTrue(site, DetailPlaybackPolicy.audioCandidate(opaqueTrack, site))
        }
    }

    @Test
    fun typeOrSelectedLineCanIdentifyAudioOnMixedSite() {
        val book = opaqueTrack.copy(type = "有声书")
        assertTrue(DetailPlaybackPolicy.audioCandidate(book, mixedSite))

        val info = opaqueTrack.copy(
            playFlag = "听书",
            seriesMap = linkedMapOf("默认" to tracks, "听书" to tracks),
        )
        assertTrue(DetailPlaybackPolicy.audioCandidate(info, mixedSite))
        assertFalse(DetailPlaybackPolicy.audioCandidate(info.copy(playFlag = "默认"), mixedSite))
    }

    @Test
    fun onlySelectedTrackSuffixCountsAndQueryIsIgnored() {
        val info = VodInfo(
            playFlag = "默认",
            seriesMap = linkedMapOf(
                "默认" to mutableListOf(
                    VodInfo.VodSeries("01", "https://example.test/clip.mp4?next=2.mp3"),
                    VodInfo.VodSeries("02", "https://example.test/track.M4A?token=abc"),
                ),
            ),
        )
        assertFalse(DetailPlaybackPolicy.audioCandidate(info, mixedSite))
        assertTrue(DetailPlaybackPolicy.audioCandidate(info.copy(playIndex = 1), mixedSite))
    }

    @Test
    fun videoStreamIsNotPresumedToBeAudio() {
        val film = VodInfo(
            type = "电影",
            playFlag = "高清",
            seriesMap = linkedMapOf("高清" to mutableListOf(VodInfo.VodSeries("正片", "https://example.test/movie.m3u8"))),
        )
        assertFalse(DetailPlaybackPolicy.audioCandidate(film, "影院"))
    }

    @Test
    fun filmTitleAloneDoesNotIdentifyAudio() {
        val film = opaqueTrack.copy(name = "音乐之声", type = "电影")
        assertFalse(DetailPlaybackPolicy.audioCandidate(film, mixedSite))
    }

    @Test
    fun unmarkedMixedSiteWaitsForPlaybackDetection() {
        assertFalse(DetailPlaybackPolicy.audioCandidate(opaqueTrack, mixedSite))
    }
}
