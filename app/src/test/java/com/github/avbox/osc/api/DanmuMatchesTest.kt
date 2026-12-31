package com.github.avbox.osc.api

import android.app.Application
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.bean.Danmu
import com.github.avbox.osc.player.danmu.DanmakuXmlParser
import master.flame.danmaku.danmaku.model.DanmakuTimer
import master.flame.danmaku.danmaku.model.android.DanmakuContext
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class DanmuMatchesTest {
    private val series = """{"animes":[
        {"animeTitle":"云初令(2026)【国产剧】from iqiyi","episodes":[
           {"episodeTitle":"【qiyi】 云初令第1集 云初进入大循环时代","episodeId":1},
           {"episodeTitle":"【qiyi】 云初令第2集 表面心连心背后玩脑筋","episodeId":2}]},
        {"animeTitle":"云初令(2026)【电视剧】from 360","episodes":[
           {"episodeTitle":"【qiyi】 第2集","episodeId":3}]},
        {"animeTitle":"云初令外传","episodes":[{"episodeTitle":"第2集","episodeId":4}]}
    ]}"""

    @Test fun manualChoiceSurvivesEndpointAndEpisodeChangesWithoutSavingAnEpisodeUrl() {
        val group = "云初令(2026)【电视剧】from 360"
        val manual = CommentSeries(group, CommentRoute.BUILTIN)
        assertEquals(manual, CommentSeries.decode(manual.encode()))
        assertEquals(CommentSeries(group, CommentRoute.LOCAL_NAME), CommentSeries.decode(group))
        assertEquals(null, CommentSeries.decode("CUSTOM\nhttps://invalid.test/1"))
        assertEquals(null, CommentSeries.decode("UNKNOWN\n云初令"))
        serve({ path ->
            when {
                path.endsWith("/episodes") -> "200 OK" to series
                else -> "200 OK" to """{"comments":[{"p":"2.0,1,16777215","m":"测试"}]}"""
            }
        }) { base, requests ->
            runBlocking {
                assertTrue(!DanmakuApi.matchSeries(base, group, "第2集", 2026).isNullOrEmpty())
                assertTrue(!DanmakuApi.matchSeries(base, group, "第1集", 2026).isNullOrEmpty())
                assertEquals(null, DanmakuApi.matchSeries(base, group, "第3集", 2026))
            }
            assertEquals(listOf("/test/api/v2/comment/3", "/test/api/v2/comment/1"),
                requests.filter { it.contains("/comment/") })
        }
    }

    @Test fun manualGroupIsPreferredButNeverReusesAnEpisode() {
        val preferred = "云初令(2026)【电视剧】from 360"
        assertEquals(listOf("3", "2"), DanmuMatches.select(series, "云初令", "第2集", preferred = preferred).map { it.id })
        assertEquals("1", DanmuMatches.select(series, "云初令", "第1集", preferred = preferred).single().id)
        assertTrue(DanmuMatches.select(series, "云初令", "第3集", preferred = preferred).isEmpty())
        assertEquals("云初令(2026)", DanmuMatches.seriesTitle(preferred))
    }

    @Test fun sameEpisodeCanFallBackToAnotherProvider() {
        assertEquals(listOf("2", "3"), DanmuMatches.select(series, "云初令", "第二集").map { it.id })
        assertTrue(DanmuMatches.select(series, "云初令", "第3集").isEmpty())
    }

    @Test fun prefersRightSeasonEvenWhenOrderIsReversed() {
        val rows = """{"animes":[
           {"animeTitle":"庆余年 第二季(2024)【国产剧】from tencent","episodes":[
              {"episodeTitle":"【qq】 庆余年第二季_02","episodeId":102}]},
           {"animeTitle":"庆余年 第一季(2019)【国产剧】from tencent","episodes":[
              {"episodeTitle":"【qq】 庆余年_02","episodeId":2}]}]}"""
        assertEquals("2", DanmuMatches.select(rows, "庆余年", "第02集").single().id)
        assertEquals("102", DanmuMatches.select(rows, "庆余年第二季", "S02E02").single().id)
        assertTrue(DanmuMatches.select(rows, "庆余年", "S03E02").isEmpty())
    }

    @Test fun movieWithQualityLabel() {
        val body = """{"animes":[{"animeTitle":"飞驰人生2(2024)【华语电影】from tencent","type":"华语电影",
            "episodes":[{"episodeTitle":"【qq】 飞驰人生2","episodeId":12}]}]}"""
        assertEquals("12", DanmuMatches.select(body, "飞驰人生2", "正片").single().id)
        assertTrue(DanmuMatches.select(body, "飞驰人生2", "粤语版").isEmpty())
    }

    @Test fun selectsBracketedEpisodesEvenWithoutTheFileExtension() {
        val episodes = (166..172).map { VodInfo.VodSeries("仙逆 [$it]", null) }.toMutableList()
        val vod = VodInfo(playFlag = "a", playIndex = 5, seriesMap = linkedMapOf("a" to episodes))
        val label = DanmuMatches.episodeLabel(vod, episodes[5].name)
        val rows = """{"animes":[{"animeTitle":"仙逆","episodes":[
            {"episodeTitle":"第6集 1920x1080","episodeId":6},
            {"episodeTitle":"第171集 1920x1080","episodeId":171}]}]}"""
        assertEquals("171", DanmuMatches.select(rows, "仙逆", label).single().id)
    }

    @Test fun unnumberedEpisodeUsesThePlaybackOrder() {
        val vod = VodInfo(playFlag = "a", seriesMap = linkedMapOf("a" to mutableListOf(VodInfo.VodSeries(), VodInfo.VodSeries())))
        assertEquals("第1集", DanmuMatches.episodeLabel(vod, "开端"))
        assertEquals("第2集", DanmuMatches.episodeLabel(vod.copy(reverseSort = true), "开端"))
        assertEquals("20261220", DanmuMatches.episodeLabel(vod, "20261220"))
    }

    private val remakes = """{"animes":[
        {"animeTitle":"射雕英雄传(2017)【电视剧】from 360","episodes":[{"episodeTitle":"第5集","episodeId":17}]},
        {"animeTitle":"射雕英雄传 解说版(2003)","episodes":[{"episodeTitle":"第5集","episodeId":9}]},
        {"animeTitle":"射雕英雄传 李亚鹏版(2003)【电视剧】from 360","episodes":[{"episodeTitle":"第5集","episodeId":3}]}
    ]}"""

    @Test fun yearHintsExcludeOtherRemakesAndNeverGuessAnEditionWithoutAYear() {
        assertEquals("3", DanmuMatches.select(remakes, "射雕英雄传", "第5集", 2003).single().id)
        assertEquals("17", DanmuMatches.select(remakes, "射雕英雄传", "第5集").single().id)
        assertTrue(DanmuMatches.select(remakes, "射雕英雄传", "第5集", 2008).isEmpty())
        assertTrue(DanmuMatches.select(remakes, "射雕英雄传", "第4集", 2003).isEmpty())
        val filter = DanmuMatches.SeriesFilter("射雕英雄传", "第5集", 1994)
        assertTrue(filter.accepts("射雕英雄传 94版(1994)"))
        assertFalse(filter.accepts("射雕英雄传 83版(1994)"))
        assertFalse(filter.accepts("射雕英雄传(2017)"))
        assertFalse(filter.accepts("射雕英雄传 第二季(1994)"))
    }

    @Test fun shortNameAcceptsTheOfficialTitleButNotCommentaryOrSpinOffs() {
        val filter = DanmuMatches.SeriesFilter("甄嬛传", "第20集", 2011)
        assertTrue(filter.accepts("后宫甄嬛传(2011)【电视剧】from 360"))
        assertTrue(filter.accepts("后宫·甄嬛传(2011)"))
        assertFalse(filter.accepts("揭秘甄嬛传(2011)"))
        assertFalse(filter.accepts("甄嬛传之鸾凤还巢(2011)"))
        assertFalse(filter.accepts("后宫甄嬛传(2018)"))
    }

    @Test fun remoteFallbackCannotReintroduceARejectedYear() {
        serve({ "200 OK" to remakes }) { base, requests ->
            val result = runBlocking {
                DanmakuApi.lookupTitle(base, "射雕英雄传", "第5集", setOf(CommentRoute.BUILTIN), yearHint = 2008)
            }
            assertEquals(CommentLookup.Empty, result)
            assertTrue(requests.none { it.contains("/comment/") })
        }
    }

    @Test fun remoteSourceUsesTheVersionedTitleWhenFirstResultIsWrong() {
        serve({ path ->
            if (path.endsWith("/episodes")) "200 OK" to remakes
            else "200 OK" to """{"comments":[{"p":"2.0,1,16777215","m":"测试"}]}"""
        }) { base, requests ->
            val result = runBlocking {
                DanmakuApi.lookupTitle(base, "射雕英雄传", "第5集", setOf(CommentRoute.CUSTOM), yearHint = 2003)
            }
            assertTrue(result is AutoComments)
            assertEquals("/test/api/v2/comment/3", requests.last())
        }
    }

    @Test fun rateLimitStopsCandidateRetriesOnTheSameEndpoint() {
        serve({ path ->
            if (path.endsWith("/episodes")) "200 OK" to series else "429 Too Many Requests" to ""
        }) { base, requests ->
            runBlocking {
                assertNull(DanmakuApi.searchLocal(base, "云初令", "第2集"))
                assertEquals(1, requests.count { it.contains("/comment/") })
                assertEquals(CommentLookup.Unavailable,
                    DanmakuApi.lookupTitle(base, "云初令", "第2集", setOf(CommentRoute.BUILTIN)))
                assertEquals(2, requests.count { it.contains("/comment/") })
            }
        }
    }

    @Test fun legacyLookupDoesNotReuseSeasonOneForSeasonTwo() {
        val filter = DanmuMatches.SeriesFilter("云初令 第二季", "第2集", 2026)
        assertNull(DanmuMatches.compatibleResponse(series, filter))
    }

    @Test fun localSearchRetriesWithYearWhenOnlyTheWrongVersionWasReturned() {
        val queries = mutableListOf<String>()
        serve({ path ->
            when {
                path.endsWith("/episodes") && queries.size == 1 -> "200 OK" to remakes.replace("(2003)", "(2008)")
                path.endsWith("/episodes") -> "200 OK" to remakes
                else -> "200 OK" to """{"comments":[{"p":"2.0,1,16777215","m":"测试"}]}"""
            }
        }, queries) { base, requests ->
            val result = runBlocking { DanmakuApi.searchLocal(base, "射雕英雄传", "第5集", yearHint = 2003) }
            assertEquals(listOf("anime=射雕英雄传", "anime=射雕英雄传 2003"), queries.take(2))
            assertEquals(listOf("/test/api/v2/comment/3"), requests.filter { it.contains("/comment/") })
            assertEquals(1, renderedCount(result))
        }
    }

    private fun serve(
        respond: (String) -> Pair<String, String>,
        queries: MutableList<String>? = null,
        verify: (String, List<String>) -> Unit,
    ) {
        ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { server ->
            val requests = java.util.concurrent.CopyOnWriteArrayList<String>()
            val worker = thread(isDaemon = true) {
                try {
                    while (!server.isClosed) server.accept().use { socket ->
                        val input = socket.getInputStream().bufferedReader()
                        val target = input.readLine().split(' ')[1]
                        val path = target.substringBefore('?')
                        queries?.add(java.net.URLDecoder.decode(target.substringAfter('?', ""), "UTF-8"))
                        while (!input.readLine().isNullOrEmpty()) Unit
                        requests += path
                        val (status, body) = respond(path)
                        val content = body.toByteArray()
                        socket.getOutputStream().apply {
                            write(("HTTP/1.1 $status\r\nConnection: close\r\nContent-Length: " +
                                content.size + "\r\n\r\n").toByteArray())
                            write(content)
                            flush()
                        }
                    }
                } catch (e: java.io.IOException) {
                    if (!server.isClosed) throw e
                }
            }
            try {
                verify("http://127.0.0.1:" + server.localPort + "/test", requests)
            } finally {
                server.close()
                worker.join(2000)
            }
        }
    }

    @Test fun stripsPlaybackLabelsButKeepsSeasonAndTitleNumbers() {
        assertEquals("云初令", DanmuMatches.queryTitle("【4K】云初令 (2026) [1080P]"))
        assertEquals("庆余年 第二季", DanmuMatches.queryTitle("庆余年 第二季 | 4K HDR"))
        assertEquals("飞驰人生2", DanmuMatches.queryTitle("飞驰人生2 4K"))
        assertEquals("1917", DanmuMatches.queryTitle("1917"))
        assertEquals("【我推的孩子】", DanmuMatches.queryTitle("【我推的孩子】"))
        assertEquals("三体·周年纪念版", DanmuMatches.queryTitle("三体·周年纪念版"))
    }

    @Test fun manualLookupUsesTheSameCleanNameAndKeepsTheLocalSession() {
        val queries = java.util.concurrent.CopyOnWriteArrayList<String>()
        serve({ "200 OK" to series }, queries) { base, requests ->
            val name = "云初令 [4K]"
            val hits = runBlocking { DanmakuApi.localResults(base, name) }
            assertEquals(listOf("anime=云初令"), queries)
            assertEquals(listOf("/test/api/v2/search/episodes"), requests)
            assertEquals(4, hits.size)
            assertTrue(hits.all { it.localQuery == name && it.url.startsWith("$base/api/v2/comment/") })
        }
    }

    @Test fun sameTitleMatchesTheRequestedYearWithoutLosingTheEpisode() {
        val rows = """{"animes":[
            {"animeTitle":"三体(2023)【国产剧】from tencent","episodes":[{"episodeTitle":"【qq】 三体_01","episodeId":1}]},
            {"animeTitle":"三体(2022)【动画】from 360","episodes":[{"episodeTitle":"第1集","episodeId":2}]}
        ]}"""
        assertEquals("2", DanmuMatches.select(rows, "三体 4K", "第1集", 2022).single().id)
        assertTrue(DanmuMatches.select(rows, "三体（2021）", "第1集").isEmpty())
        val queries = java.util.concurrent.CopyOnWriteArrayList<String>()
        serve({ path ->
            if (path.endsWith("/episodes")) "200 OK" to rows
            else "200 OK" to """{"comments":[{"p":"1.0,1,16777215","m":"测试弹幕"}]}"""
        }, queries) { base, requests ->
            val xml = runBlocking { DanmakuApi.searchLocal(base, "三体 (2022) [4K]", "第1集", yearHint = 2023) }
            assertEquals("anime=三体", queries.first())
            assertEquals(listOf("/test/api/v2/search/episodes", "/test/api/v2/comment/2"), requests)
            assertEquals(1, renderedCount(xml))
        }
    }

    @Test fun gatewayFailureIsNotAnEmptyEpisodeOrAFeed() {
        serve({ "502 Bad Gateway" to "<html>Bad Gateway</html>" }) { base, requests ->
            runBlocking {
                assertEquals(CommentLookup.Unavailable,
                    DanmakuApi.lookupTitle(base, "云初令", "第2集", setOf(CommentRoute.BUILTIN)))
                assertEquals(listOf("/test/api/v2/search/episodes"), requests)
            }
        }
    }

    @Test fun workingCustomEndpointCanRecoverWithoutNodeOrTheDefaultService() {
        val routes = linkedSetOf(CommentRoute.BUILTIN, CommentRoute.CUSTOM)
        serve({ path ->
            if (path.endsWith("/episodes")) "200 OK" to series
            else "200 OK" to """{"comments":[{"p":"2.0,1,16777215","m":"测试弹幕"}]}"""
        }) { base, _ ->
            val match = runBlocking { DanmakuApi.lookupTitle(base, "云初令", "第2集", routes) }
            assertTrue(match is AutoComments)
            routes.clear()
            assertEquals(CommentRoute.CUSTOM, (match as AutoComments).attempted.last())
            assertEquals(1, renderedCount(match.content))
        }
    }

    @Test fun healthyEmptyServiceReportsNoMatch() {
        serve({ "200 OK" to """{"animes":[]}""" }) { base, _ ->
            runBlocking {
                assertEquals(CommentLookup.Empty,
                    DanmakuApi.lookupTitle(base, "云初令", "第2集", setOf(CommentRoute.CUSTOM)))
            }
        }
    }

    @Test fun seasonlessLookupStillChecksTheSeasonAndEpisode() {
        val queries = mutableListOf<String>()
        var count = 0
        serve({ path ->
            "200 OK" to when {
                path.endsWith("/episodes") && count++ == 0 -> """{"animes":[]}"""
                path.endsWith("/episodes") -> """{"animes":[
                    {"animeTitle":"测试 第一季","episodes":[{"episodeId":3,"episodeTitle":"第3集"}]},
                    {"animeTitle":"测试 第二季","episodes":[{"episodeId":7,"episodeTitle":"第3集"}]}]}"""
                else -> """{"comments":[{"p":"2.0,1,16777215","m":"测试"}]}"""
            }
        }, queries) { base, requests ->
            val xml = runBlocking { DanmakuApi.searchLocal(base, "测试 第二季", "第3集") }
            assertEquals(listOf("anime=测试 第二季", "anime=测试"), queries.take(2))
            assertEquals("/test/api/v2/comment/7", requests.last())
            assertEquals(1, renderedCount(xml))
        }
    }

    @Test fun onlineLookupCleansTheNameAndRetriesTheNextProvider() {
        val queries = mutableListOf<String>()
        serve({ path ->
            when {
                path.endsWith("/episodes") -> "200 OK" to series
                path.endsWith("/comment/3") -> "200 OK" to """{"comments":[{"p":"2.0,1,16777215","m":"测试"}]}"""
                else -> "502 Bad Gateway" to ""
            }
        }, queries) { base, requests ->
            val result = runBlocking { DanmakuApi.lookupTitle(base, "云初令 [4K]", "第2集", setOf(CommentRoute.CUSTOM)) }
            assertTrue(queries.first().substringBefore("&") == "anime=云初令")
            assertEquals("/test/api/v2/comment/3", requests.last())
            assertTrue(result is AutoComments)
        }
    }

    @Test fun successfulSearchWithUnavailableCommentsIsRecoverable() {
        serve({ path ->
            if (path.endsWith("/episodes")) "200 OK" to series else "502 Bad Gateway" to ""
        }) { base, requests ->
            runBlocking {
                assertEquals(CommentLookup.Unavailable,
                    DanmakuApi.lookupTitle(base, "云初令", "第2集", setOf(CommentRoute.BUILTIN)))
                assertTrue(requests.last().contains("/comment/"))
            }
        }
    }

    @Test fun unavailableCommentEndpointTriesTheSameEpisodeOnAnotherSource() {
        val response = """{"comments":[{"p":"1.00,1,16777215,[qiyi]","m":"云初 & 测试"}]}"""
        serve({ path ->
            when (path) {
                "/test/api/v2/search/episodes" -> "200 OK" to series
                "/test/api/v2/comment/3" -> "200 OK" to response
                else -> "502 Bad Gateway" to ""
            }
        }) { base, requests ->
            val xml = runBlocking { DanmakuApi.searchLocal(base, "云初令", "第2集") }
            assertEquals(listOf("/test/api/v2/search/episodes", "/test/api/v2/comment/2", "/test/api/v2/comment/3"), requests)
            assertEquals(1, renderedCount(xml))
            val comment = Danmu.fromXml(xml).getData().single()
            assertEquals("1.0,1,25.0,16777215", comment.getParam())
            assertEquals("云初 & 测试", comment.getText())
        }
    }
}

internal fun renderedCount(xml: String?): Int {
    val context = DanmakuContext.create()
    context.displayer.setSize(1920, 1080)
    context.displayer.setDensities(2f, 320, 2f)
    return DanmakuXmlParser(xml, randomColor = false)
        .setConfig(context).setDisplayer(context.displayer).setTimer(DanmakuTimer()).danmakus.size()
}
