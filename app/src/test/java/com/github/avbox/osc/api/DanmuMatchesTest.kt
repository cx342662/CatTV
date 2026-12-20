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

    @Test fun unnumberedEpisodeUsesThePlaybackOrder() {
        val vod = VodInfo(playFlag = "a", seriesMap = linkedMapOf("a" to mutableListOf(VodInfo.VodSeries(), VodInfo.VodSeries())))
        assertEquals("第1集", DanmuMatches.episodeLabel(vod, "开端"))
        assertEquals("第2集", DanmuMatches.episodeLabel(vod.copy(reverseSort = true), "开端"))
        assertEquals("20261220", DanmuMatches.episodeLabel(vod, "20261220"))
    }

    @Test fun unavailableCommentEndpointTriesTheSameEpisodeOnAnotherSource() {
        ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { server ->
            val requests = mutableListOf<String>()
            val response = """{"comments":[{"p":"1.00,1,16777215,[qiyi]","m":"云初 & 测试"}]}"""
            val worker = thread(isDaemon = true) {
                try {
                    while (!server.isClosed) server.accept().use { socket ->
                        val input = socket.getInputStream().bufferedReader()
                        val path = input.readLine().split(' ')[1].substringBefore('?')
                        while (!input.readLine().isNullOrEmpty()) { /* drain headers */ }
                        requests += path
                        val (status, body) = when (path) {
                            "/test/api/v2/search/episodes" -> "200 OK" to series
                            "/test/api/v2/comment/3" -> "200 OK" to response
                            else -> "502 Bad Gateway" to ""
                        }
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
            val xml = runBlocking { DanmakuApi.searchLocal("http://127.0.0.1:" + server.localPort + "/test", "云初令", "第2集") }
            server.close()
            worker.join(2000)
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
