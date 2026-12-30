package com.github.avbox.osc.player

import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import com.github.avbox.osc.player.core.OkHttpDataSource
import com.github.avbox.osc.util.RedirectHeaders
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class PlaybackOriginTest {
    private fun server() = ServerSocket(0, 2, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 5000 }
    private fun ServerSocket.url() = "http://127.0.0.1:$localPort/track.mp4"
    private fun ServerSocket.reply(status: String, body: String = "") = accept().use { socket ->
        socket.soTimeout = 5000
        val reader = socket.getInputStream().bufferedReader()
        val request = generateSequence { reader.readLine() }.takeWhile { it.isNotEmpty() }.toList()
        val response = "HTTP/1.1 $status\r\nConnection: close\r\nContent-Length: ${body.length}\r\n\r\n$body"
        socket.getOutputStream().write(response.toByteArray())
        request
    }

    private fun withSource(block: (HttpDataSource) -> Unit) {
        val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).callTimeout(5, TimeUnit.SECONDS)
            .addNetworkInterceptor(RedirectHeaders).build()
        val source = OkHttpDataSource.Factory(client).setUserAgent("media-test").createDataSource()
        try {
            block(source)
        } finally {
            source.close()
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }

    @Test fun redirectedMediaRetainsPublicContextWithoutSendingSecrets() {
        val root = "https://www.bilibili.com"
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val first = chain.request()
            fun redirected(url: String) = RedirectHeaders.sanitize(first, first.newBuilder().url(url).build())
            val target = redirected("https://media.bilivideo.com/video.m4s")
            assertEquals("bytes=1-3", target.header("Range"))
            assertEquals("viewer", target.header("User-Agent"))
            for (key in listOf("Authorization", "Cookie", "X-Session")) assertNull(target.header(key))
            for (url in listOf(
                "https://bilivideo.com.invalid/video.m4s", "https://evilbilivideo.com/video.m4s",
                "https://media.bilivideo.com:8080/video.m4s", "http://media.bilivideo.com/video.m4s"
            )) {
                val other = redirected(url)
                assertNull(other.header("Referer"))
                assertNull(other.header("Origin"))
            }
            val ok = target.header("Referer") == "$root/" && target.header("Origin") == root
            okhttp3.Response.Builder().request(target).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(if (ok) 206 else 403).message(if (ok) "Partial Content" else "Forbidden")
                .header("Content-Range", "bytes 1-3/4").header("Content-Type", "video/mp4")
                .body("abc".toResponseBody()).build()
        }.build()
        val source = OkHttpDataSource.Factory(client).setUserAgent("viewer").createDataSource()
        try {
            source.setRequestProperty("Cookie", "session=local")
            source.setRequestProperty("Authorization", "Bearer local")
            source.setRequestProperty("X-Session", "private")
            source.setRequestProperty("Referer", "$root/")
            source.setRequestProperty("Origin", root)
            val spec = DataSpec.Builder().setUri("https://resolver.invalid/video.m4s").setPosition(1).setLength(3).build()
            assertEquals(3L, source.open(spec))
            assertEquals(3, source.read(ByteArray(3), 0, 3))
        } finally {
            source.close()
            client.dispatcher.executorService.shutdown()
        }
    }

    @Test fun playbackExceptionDoesNotForwardPrivateUrlsOrAffectOtherTraffic() {
        val root = "https://www.bilibili.com"
        val ordinary = okhttp3.Request.Builder().url("https://parser.invalid/media")
            .header("Referer", "$root/").header("Origin", root).build()
        val marked = ordinary.newBuilder().tag(RedirectHeaders.Playback::class.java, RedirectHeaders.Playback).build()
        fun redirected(request: okhttp3.Request) = RedirectHeaders.sanitize(request,
            request.newBuilder().url("https://video.bilivideo.cn/media").build())
        assertEquals("$root/", redirected(marked).header("Referer"))
        assertNull(redirected(ordinary).header("Referer"))
        assertNull(redirected(ordinary).header("Origin"))
        for (referer in listOf("$root/?key=secret", "$root/episode", "$root.invalid/", "https://private.invalid/")) {
            assertNull(redirected(marked.newBuilder().header("Referer", referer).build()).header("Referer"))
        }
        assertNull(redirected(marked.newBuilder().addHeader("Referer", "$root/").build()).header("Referer"))
        assertNull(redirected(marked.newBuilder().head().build()).header("Referer"))
        assertNull(redirected(marked.newBuilder().removeHeader("Origin").build()).header("Origin"))
    }

    @Test fun redirectedRangeRetainsOnlyPlaybackHeaders() {
        val first = server()
        val second = server()
        val executor = Executors.newSingleThreadExecutor()
        try {
            val requests = executor.submit<Pair<List<String>, List<String>>> {
                val origin = first.reply("302 Found\r\nLocation: ${second.url()}")
                origin to second.reply("206 Partial Content\r\nContent-Type: video/mp4\r\nContent-Range: bytes 3-5/9", "def")
            }
            withSource { source ->
                source.setRequestProperty("range", "bytes=0-")
                source.setRequestProperty("X-Session", "sample")
                source.setRequestProperty("Cookie", "test=sample")
                source.setRequestProperty("Authorization", "Bearer sample")
                val spec = DataSpec.Builder().setUri(first.url()).setPosition(3).setLength(3).build()
                assertEquals(3L, source.open(spec))
                val result = ByteArray(3)
                var read = 0
                while (read < result.size) {
                    val n = source.read(result, read, result.size - read)
                    assertTrue(n > 0)
                    read += n
                }
                assertEquals("def", String(result))
                assertEquals(C.RESULT_END_OF_INPUT, source.read(result, 0, 1))
                assertEquals(second.url(), source.uri.toString())
            }
            val (origin, redirected) = requests.get(5, TimeUnit.SECONDS)
            for (name in listOf("X-Session", "Cookie", "Authorization")) {
                assertTrue(origin.any { it.startsWith("$name:", true) })
                assertFalse(redirected.any { it.startsWith("$name:", true) })
            }
            for (headers in listOf(origin, redirected)) {
                assertEquals(listOf("bytes=3-5"), headers.filter { it.startsWith("Range:", true) }.map { it.substringAfter(':').trim() })
                assertTrue(headers.any { it.equals("User-Agent: media-test", true) })
            }
        } finally {
            first.close()
            second.close()
            executor.shutdownNow()
        }
    }

    @Test fun exactEndIsEofButPastEndIsAnError() {
        val http = server()
        val executor = Executors.newSingleThreadExecutor()
        try {
            val requests = executor.submit {
                repeat(2) { http.reply("416 Range Not Satisfiable\r\nContent-Range: bytes */9") }
            }
            withSource { source ->
                val spec = DataSpec.Builder().setUri(http.url()).setPosition(9).build()
                assertEquals(0L, source.open(spec))
                assertEquals(C.RESULT_END_OF_INPUT, source.read(ByteArray(1), 0, 1))
                source.close()
                val error = assertThrows(HttpDataSource.InvalidResponseCodeException::class.java) {
                    source.open(spec.buildUpon().setPosition(10).build())
                }
                assertEquals(416, error.responseCode)
            }
            requests.get(5, TimeUnit.SECONDS)
        } finally {
            http.close()
            executor.shutdownNow()
        }
    }
}
