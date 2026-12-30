package com.github.avbox.osc.util.parser

import com.github.avbox.osc.net.SuperParse
import java.net.ServerSocket
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ParseRoundTest {
    @Test fun flagsAreScopedToCurrentConfig() {
        fun targets(name: String) = SuperParse.buildTargets(linkedMapOf(
            name to hashMapOf("type" to "1", "url" to "https://example.invalid/", "ext" to """{"flag":["vip"]}"""),
            "other" to hashMapOf("type" to "0", "url" to "https://other.invalid/")
        ), "vip")
        for (name in listOf("first", "second")) {
            val parsed = targets(name)
            assertTrue(parsed.webJx.isEmpty())
            assertEquals(setOf(name), parsed.jsonJx.keys)
        }
    }

    @Test fun rejectedWinnerIsSkippedOnlyForTheCurrentEligibleRetry() {
        val endpoint = "https://web.invalid/play"
        val config = linkedMapOf(
            "other" to hashMapOf("type" to "0", "url" to endpoint, "ext" to """{"flag":["other"]}"""),
            "web" to hashMapOf("type" to "0", "url" to endpoint, "ext" to """{"flag":["bilibili"]}"""),
            "primary" to hashMapOf("type" to "1", "url" to "https://primary.invalid/", "ext" to """{"flag":["bilibili"]}"""),
            "backup" to hashMapOf("type" to "1", "url" to "https://backup.invalid/", "ext" to """{"flag":["bilibili"]}""")
        )
        val retry = SuperParse.buildTargets(config, "bilibili", "primary")
        assertEquals(setOf("backup"), retry.jsonJx.keys)
        assertEquals("web", retry.webNames[endpoint])
        val fromWeb = SuperParse.buildTargets(config, "bilibili", "web")
        assertTrue(fromWeb.webJx.isEmpty())
        assertTrue(fromWeb.webNames.isEmpty())
        assertEquals(setOf("primary", "backup"), fromWeb.jsonJx.keys)
        val only = SuperParse.buildTargets(config, "other", "other")
        assertEquals(listOf(endpoint), only.webJx)
        assertEquals("other", only.webNames[endpoint])
        assertTrue(only.jsonJx.isEmpty())
        val next = SuperParse.buildTargets(config, "bilibili")
        assertEquals(setOf("primary", "backup"), next.jsonJx.keys)
        assertEquals(listOf(endpoint), next.webJx)
    }

    @Test fun onlyValidResultWinsAndSupersededRoundTerminates() {
        val executor = Executors.newCachedThreadPool()
        val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val started = CountDownLatch(1)
        val hold = CountDownLatch(1)
        executor.submit {
            repeat(3) {
                val socket = server.accept()
                executor.submit {
                    socket.use {
                        val input = it.getInputStream().bufferedReader()
                        val route = input.readLine().substringAfter("GET ").substringBefore("?")
                        while (!input.readLine().isNullOrEmpty()) Unit
                        if (route == "/slow") {
                            started.countDown()
                            hold.await(4, TimeUnit.SECONDS)
                        }
                        val body = when (route) {
                            "/bad" -> """{"url":"https://media.invalid/pixel.png"}"""
                            else -> """{"data":{"url":"https://media.invalid/stream","header":{"Origin":"test"}}}"""
                        }
                        it.getOutputStream().bufferedWriter().use { out ->
                            out.write("HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Length: " + body.length + "\r\n\r\n" + body)
                        }
                    }
                }
            }
        }
        try {
            val base = "http://127.0.0.1:" + server.localPort
            val old = JsonParallel.Round(1)
            val stalled = executor.submit<Any?> { old.parse(mapOf("old" to "$base/slow?url="), "1") }
            assertTrue(started.await(6, TimeUnit.SECONDS))
            old.cancel()
            val result = JsonParallel.Round(2).parse(linkedMapOf("bad" to "$base/bad?url=", "ok" to "$base/ok?url="), "2")
            assertNull(stalled.get(2,TimeUnit.SECONDS))
            assertEquals("ok", result?.optString("jxFrom"))
            assertEquals("test", result?.optJSONObject("header")?.optString("Origin"))
        } finally {
            hold.countDown()
            server.close()
            executor.shutdownNow()
        }
    }
}
