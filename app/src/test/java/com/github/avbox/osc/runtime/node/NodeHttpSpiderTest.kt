package com.github.avbox.osc.runtime.node

import android.app.Application
import java.net.ServerSocket
import java.net.Socket
import java.io.DataInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.ExecutionException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class NodeHttpSpiderTest {
    @Test fun missingInitDoesNotBlockHomeAndIsRememberedForThisSession() {
        val calls = CopyOnWriteArrayList<String>()
        val server = LocalServer(status = { if (it == "init") 404 else 200 }) { action, _ -> calls.add(action) }
        try {
            var epoch = 1L
            val spider = NodeHttpSpider("cattv-node://127.0.0.1:${server.port}/spider/demo/3", null, ensureSession = { 1L to epoch })
            assertNotNull(JSONObject(spider.homeContent(true)).optJSONArray("list"))
            spider.categoryContent("1", "1", true, null)
            assertEquals(listOf("init", "home", "category"), calls)
            epoch++
            spider.searchContent("sample", false)
            assertEquals(listOf("init", "search"), calls.takeLast(2))
        } finally { server.close() }
    }

    @Test fun otherInitializationErrorsAndMissingHomeRemainFailures() {
        val calls = CopyOnWriteArrayList<String>()
        val initCode = AtomicInteger(403)
        val server = LocalServer(status = { if (it == "init") initCode.get() else 404 }) { action, _ -> calls.add(action) }
        try {
            val spider = NodeHttpSpider("cattv-node://127.0.0.1:${server.port}/spider/demo/3", "", ensureSession = { 1L to 1L })
            val denied = runCatching { spider.homeContent(true) }.exceptionOrNull()
            assertTrue(denied is java.io.IOException && denied.message.orEmpty().contains("403"))
            assertEquals(listOf("init"), calls)
            initCode.set(404)
            val missing = runCatching { spider.homeContent(true) }.exceptionOrNull()
            assertTrue(missing is java.io.IOException && missing.message.orEmpty().contains("home"))
            assertEquals(listOf("init", "init", "home"), calls)
        } finally { server.close() }
    }

    @Test fun realHttpCallsReinitializeAfterRuntimeGenerationChanges() {
        val calls = CopyOnWriteArrayList<Pair<String, JSONObject>>()
        val server = LocalServer { action, body ->
            calls.add(action to body)
        }
        try {
            var epoch = 1L
            val spider = NodeHttpSpider("cattv-node://127.0.0.1:${server.port}/spider/test", "original", ensureSession = { 1L to epoch })
            spider.homeContent(true)
            spider.searchContent("original search", false, "2")
            assertEquals(listOf("init", "home", "search"), calls.map { it.first })
            assertEquals("original", calls[0].second.getString("ext"))
            assertEquals("original search", calls[2].second.getString("wd"))
            assertEquals(2, calls[2].second.getInt("page"))
            epoch++
            spider.playerContent("line", "original-file-id", emptyList())
            assertEquals(listOf("init", "play"), calls.takeLast(2).map { it.first })
            assertEquals("original-file-id", calls.last().second.getString("id"))
        } finally { server.close() }
    }

    @Test fun cancellingARequestDoesNotWaitForTheFullNetworkTimeout() {
        val waiting = CountDownLatch(1)
        val release = CountDownLatch(1)
        val server = LocalServer { action, _ ->
            if (action == "home") { waiting.countDown(); release.await(5, TimeUnit.SECONDS) }
        }
        val executor = Executors.newSingleThreadExecutor()
        try {
            val spider = NodeHttpSpider("cattv-node://127.0.0.1:${server.port}/spider/test", "", ensureSession = { 1L to 1L })
            val result = executor.submit<String> { spider.homeContent(true) }
            assertTrue(waiting.await(3, TimeUnit.SECONDS))
            spider.cancelByTag()
            try {
                result.get(2, TimeUnit.SECONDS)
                fail("Cancelled request returned successfully")
            } catch (error: ExecutionException) {
                assertTrue(error.cause is java.io.IOException)
            }
        } finally { release.countDown(); server.close(); executor.shutdownNow() }
    }

    private class LocalServer(
        private val status: (String) -> Int = { 200 },
        private val receive: (String, JSONObject) -> Unit,
    ) : AutoCloseable {
        private val listener = ServerSocket(0, 8, java.net.InetAddress.getByName("127.0.0.1"))
        val port: Int get() = listener.localPort
        @Volatile private var active: Socket? = null
        private val thread = Thread {
            try {
                while (!listener.isClosed) listener.accept().use { socket ->
                    active = socket
                    val input = DataInputStream(socket.getInputStream().buffered())
                    val path = line(input).split(' ')[1]
                    var length = 0
                    while (true) {
                        val header = line(input)
                        if (header.isEmpty()) break
                        if (header.startsWith("Content-Length:", true)) length = header.substringAfter(':').trim().toInt()
                    }
                    val body = ByteArray(length)
                    input.readFully(body)
                    val action = path.substringAfterLast('/')
                    receive(action, JSONObject(String(body, Charsets.UTF_8)))
                    val code = status(action)
                    val response = "{\"list\":[]}".toByteArray()
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 $code Result\r\nContent-Type: application/json\r\nContent-Length: ${response.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        write(response)
                        flush()
                    }
                    active = null
                }
            } catch (error: java.io.IOException) {
                if (!listener.isClosed) throw error
            }
        }.apply { isDaemon = true; start() }

        private fun line(input: DataInputStream): String = buildString {
            while (true) {
                val byte = input.read()
                if (byte < 0 || byte == 10) break
                if (byte != 13) append(byte.toChar())
            }
        }

        override fun close() { listener.close(); active?.close(); thread.join(1000) }
    }
}
