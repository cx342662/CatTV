package com.github.avbox.osc.ui

import com.github.avbox.osc.bean.DriveShare
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.VodInfo
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ShareCandidatesTest {
    @Test fun allowsOnlyRecognizedPublicSharePathsAndStripsSecrets() {
        val text = """https://pan.quark.cn/s/A_b-22?pwd=pass https://pan.quark.cn/s/A_b-22#folder
            |https%3A%2F%2Fdrive.uc.cn%2Fs%2Fuc123
            |https://www.alipan.com/s/00000
            |https://cloud.189.cn/t/abcdefgh
            |https:\/\/115.com\/s\/AAAAA?password=abc
        """.trimMargin()
        val urls = ShareCandidates.manual(text).map { it.link.url }
        assertEquals(5, urls.size)
        assertEquals("https://pan.quark.cn/s/A_b-22", urls.first())
        assertTrue(urls.none { '?' in it || '#' in it })
        for (bad in listOf("127.0.0.1/s/demo", "https://unknown.test/s/video",
            "https://pan.quark.cn.example.test/s/abcd", "https://pan.quark.cn@other.org/s/abcd",
            "https://admin@pan.quark.cn/s/abcd", "https://pan.baidu.com:80/s/abc123",
            "https://drive.uc.cn/movie.mp4", "https://cloud.189.cn/s/abcd")) {
            assertTrue(bad, DriveShare.find(bad).none())
        }
    }

    @Test fun stopsAfterTheFirstOverflowItemAndKeepsSiteOrder() {
        val many = (1000..1300).joinToString("\n") { "https://pan.quark.cn/s/$it" }
        val links = ShareCandidates.manual(many)
        assertEquals(ShareCandidates.LIMIT + 1, links.size)
        assertEquals("1000", links.first().link.code)
        assertEquals("1020", links.last().link.code)
    }

    @Test fun recognizesWrappedLinksAndIgnoresInputBeyondTheLimit() {
        val text = "（https://pan.quark.cn/s/abc123） [https://www.alipan.com/s/xyz789] " +
            " ".repeat(32768) + "https://pan.quark.cn/s/extra"
        assertEquals(listOf("abc123", "xyz789"), ShareCandidates.manual(text).map { it.link.code })
    }

    @Test fun searchRespectsTheSelectedSiteAndUsesRawUrlLists() = runBlocking {
        fun result(id: String) = SearchViewModel.SourceResult(
            id, "site $id", SearchViewModel.ResultState.Done, listOf(Movie.Video().apply {
                name = "Film"
                urlBean = Movie.Video.UrlBean().apply {
                    infoList = arrayListOf(Movie.Video.UrlBean.UrlInfo().apply {
                        urls = "Film\$https://pan.quark.cn/s/part$id#Trailer\$https://example.test/trailer"
                    })
                }
            })
        )
        val hits = listOf(result("1"), result("2"))
        val only = ShareCandidates.search(hits, "2")
        assertEquals("part2", only.single().link.code)
        val all = ShareCandidates.search(hits, null)
        assertEquals(2, all.size)
        assertSame(only.single(), all.last())
        assertTrue(ShareCandidates.search(listOf(hits.last().copy(videos = emptyList())), null).isEmpty())
    }

    @Test fun duplicateEpisodeSharesAreOnlyShownOnce() {
        val info = VodInfo(name = "Film", seriesMap = linkedMapOf("line" to mutableListOf(
            VodInfo.VodSeries("ep1", "https://115.com/s/abcdefghijkl#one"),
            VodInfo.VodSeries("ep2", "https://115.com/s/abcdefghijkl#two"),
            VodInfo.VodSeries("ep3", "https://example.com/v.mp4"),
        )))
        assertEquals("line · ep1", ShareCandidates.detail(info).single().label)
    }
}
