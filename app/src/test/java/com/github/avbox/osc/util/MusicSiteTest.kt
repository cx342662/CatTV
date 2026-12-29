package com.github.avbox.osc.util

import com.github.avbox.osc.bean.SourceBean
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicSiteTest {
    private fun site(name: String = "小猫", key: String = "cat", api: String = "csp_Cat") =
        SourceBean().also {
            it.name = name
            it.key = key
            it.api = api
        }

    @Test
    fun musicSourcesWorkBeforeCategoriesLoad() {
        for (name in listOf("🐈小猫 | 音乐", "小貓 | 音樂", "网易云", "酷狗", "酷我", "QQ Music", "Spotify")) {
            assertTrue(name, isMusicSite(site(name)))
            assertTrue(name, hasAudioLabel(name))
        }
        assertTrue(isMusicSite(site(key = "cat_QQMusic")))
        assertTrue(isMusicSite(site(api = "csp_Music")))
        assertTrue(isMusicSite(site(api = "https://example.test/js/KuWo.js?v=1")))
        assertTrue(isMusicSite(site(api = "https://music.163.com/api")))
        assertFalse(isMusicSite(site(api = "https://example.test/api?category=music")))
    }

    @Test
    fun recognizesMusicDirectoriesWithoutDependingOnTheSiteName() {
        assertTrue(isMusicSite(site(), listOf("歌手", "歌单", "榜单", "新碟")))
        assertTrue(isMusicSite(site(), listOf("華語男", "華語女", "華語組合", "日韓男")))
        assertTrue(isMusicSite(site(), listOf("榜单", "新碟", "歌单")))
        assertFalse(isMusicSite(site(), listOf("男", "女", "组合", "艺人")))
        assertFalse(isMusicSite(site(), listOf("华语男", "华语女", "电影")))
    }

    @Test
    fun categoriesCanComeFromConfigOrLoadedDataOrBoth() {
        val configured = site().apply { categories = arrayListOf("歌单", "专辑") }
        assertTrue(isMusicSite(configured))
        assertTrue(isMusicSite(site(), listOf("推薦", "歌手", "專輯", "歌單")))
        val partial = site().apply { categories = arrayListOf("歌单") }
        assertTrue(isMusicSite(partial, listOf("推荐", "歌手")))
        assertFalse(isMusicSite(partial, listOf("推荐", "歌单")))
    }

    @Test
    fun soundtracksAreValidMusicSectionsButFilmsAndMusicVideosStaySeparate() {
        assertTrue(isMusicSite(site("音乐"), listOf("影视原声", "歌单", "歌手")))
        assertTrue(isMusicSite(site(), listOf("電影配樂", "歌手")))
        assertTrue(hasAudioLabel("电影配乐"))
        assertFalse(hasVideoLabel("影视原声"))
        assertTrue(hasVideoLabel("影视原声 MV"))
        assertFalse(isMusicSite(site("音乐"), listOf("电影", "影视原声", "歌手")))
    }

    @Test
    fun resolvedCategoriesBelongToOneSiteAndRefreshReplacesThem() {
        val home = site()
        assertFalse(isMusicSite(home))
        assertTrue(home.resolveMusicSite(listOf("歌手", "专辑")))
        assertTrue(isMusicSite(home))
        assertTrue(isAudioSite(home))
        assertFalse(isMusicSite(site(key = "different")))
        assertFalse(home.resolveMusicSite(emptyList()))
        assertFalse(isAudioSite(home))
    }

    @Test
    fun loadedMovieCategoriesOverrideAnAmbiguousMusicKey() {
        val mixed = site(key = "Music")
        assertTrue(isMusicSite(mixed))
        assertFalse(mixed.resolveMusicSite(listOf("电影", "音乐", "剧集")))
        assertFalse(isMusicSite(mixed))
        assertFalse(isAudioSite(mixed))
        mixed.resolvedMusicSite = null
        assertTrue(isMusicSite(mixed))
    }

    @Test
    fun mixedCatalogsAndMissingSourcesKeepTheDefaultHome() {
        assertFalse(isMusicSite(null, listOf("歌单", "歌手")))
        assertFalse(isMusicSite(site()))
        assertFalse(isMusicSite(site(), listOf("音乐")))
        assertFalse(isMusicSite(site(), listOf("电影", "剧集", "音乐")))
        assertFalse(isMusicSite(site("综合影视"), listOf("专辑", "歌曲")))
        assertFalse(isMusicSite(site("影视 | 音乐")))
        assertFalse(isMusicSite(site("网易云盘")))
    }

    @Test
    fun musicVideosKeepVideoPlaybackAndLayout() {
        for (name in listOf("音乐 | KTV", "酷狗 MV", "音乐视频", "音樂視頻", "Music Video", "演唱会", "音樂劇")) {
            assertFalse(name, isMusicSite(site(name), listOf("歌手", "专辑")))
            assertFalse(name, hasAudioLabel(name))
        }
    }

    @Test
    fun configurationSourcesStayManualEvenAfterRenaming() {
        assertFalse(isMusicSite(site("音乐").apply { manualOnly = true }))
        assertFalse(isMusicSite(site("音乐").apply { configurationCenter = true }))
        assertFalse(isMusicSite(site("音乐", api = "csp_PanConfig")))
        assertFalse(isMusicSite(site("音乐 | 手动配置")))
    }

    @Test
    fun spokenAudioUsesAudioPlaybackWithoutSwitchingToMusicHome() {
        for (name in listOf("听书", "聽書", "听小说", "有聲書", "评书", "广播剧", "播客", "電臺", "AudioBooks", "Podcast", "音频")) {
            assertTrue(name, hasAudioLabel(name))
            assertFalse(name, isMusicSite(site(name)))
            assertTrue(name, isAudioSite(site(name)))
        }
        assertFalse(hasAudioLabel(null))
        assertFalse(hasAudioLabel("电影"))
    }
}
