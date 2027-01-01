package com.github.avbox.osc.player

import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import com.github.avbox.osc.player.core.OkHttpDataSource
import com.github.avbox.osc.player.core.RetryPolicy
import com.github.avbox.osc.player.engine.HlsErrorHandlingPolicy
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.buffer
import okio.source
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class PlaybackDataSourceTest {
    @Test fun cancelBeforeHeadersReleasesLoaderAndClosesLateResponse() {
        val pending = CountDownLatch(1)
        val client = OkHttpClient()
        val request = Request.Builder().url("https://example.invalid/slow.ts").build()
        lateinit var callback: Callback
        val delayed = object : Call by client.newCall(request) {
            override fun enqueue(responseCallback: Callback) {
                callback = responseCallback
                pending.countDown()
            }
        }
        val source = OkHttpDataSource.Factory { delayed }.createDataSource()
        val spec = DataSpec.Builder().setUri(request.url.toString()).build()
        val failure = AtomicReference<Throwable>()
        val loader = Thread {
            try {
                source.open(spec)
            } catch (error: IOException) {
                failure.set(error)
            } finally {
                source.close()
            }
        }
        val stream = object : ByteArrayInputStream(ByteArray(16)) {
            var closed = false
            override fun close() {
                closed = true
                super.close()
            }
        }
        loader.isDaemon = true
        loader.start()
        assertTrue(pending.await(5, TimeUnit.SECONDS))
        try {
            loader.interrupt()
            loader.join(1000)
            assertFalse("Cancelled load waited for the HTTP callback", loader.isAlive)
            assertTrue(delayed.isCanceled())
            assertTrue(failure.get()?.cause is InterruptedIOException)
        } finally {
            callback.onResponse(delayed, Response.Builder().request(request).code(200).message("OK")
                .protocol(Protocol.HTTP_1_1).body(stream.source().buffer().asResponseBody()).build())
            loader.join(1000)
        }
        assertTrue(stream.closed)
    }

    private val requests = mutableListOf<Request>()
    private fun open(type: String, response: String, status: Int = 200, offset: Long = 0): HttpDataSource =
        open(type, response.toByteArray(), status, offset)

    private fun open(type: String, response: ByteArray, status: Int = 200, offset: Long = 0): HttpDataSource {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requests += chain.request()
            Response.Builder().request(chain.request()).code(status).message("test").protocol(Protocol.HTTP_1_1)
                .header("Content-Type", type).body(response.toResponseBody(type.toMediaType())).build()
        }.build()
        val source = OkHttpDataSource.Factory(client).setUserAgent("default").createDataSource()
        source.setRequestProperty("user-agent", "custom")
        source.setRequestProperty("range", "bytes=0-")
        val spec = DataSpec.Builder().setUri("https://example.invalid/no-suffix").setPosition(offset).build()
        try {
            source.open(spec)
        } catch (e: Throwable) {
            source.close()
            throw e
        }
        return source
    }

    @Test fun sniffPreservesManifestAndHeadersWithoutProbe() {
        val data = "#EXTM3U\n#EXT-X-VERSION:3\n#EXTINF:2\npart.ts"
        val source = open("text/html", data)
        try {
            val bytes = ByteArray(256)
            assertEquals(data, String(bytes, 0, source.read(bytes, 0, bytes.size)))
            val request = requests.single()
            assertEquals("GET", request.method)
            assertEquals(listOf("custom"), request.headers("User-Agent"))
        } finally {
            source.close()
        }
    }

    @Test fun generatedRangeReplacesStaleRange() {
        val source = open("video/mp4", "sample", 206, offset = 30L)
        source.close()
        assertEquals(listOf("bytes=30-"), requests.single().headers("Range"))
    }

    private fun tsPackets() = ByteArray(188 * 6).apply {
        repeat(6) { i ->
            this[i * 188] = 0x47
            this[i * 188 + 3] = (0x10 + i).toByte()
        }
    }

    @Test fun imageLabeledTransportStreamPreservesPacketsAndCorrectsTheExtractorHint() {
        val data = tsPackets()
        val source = open("image/png", data)
        try {
            assertEquals(listOf("video/mp2t"), source.responseHeaders["Content-Type"])
            val buffer = ByteArray(data.size)
            assertEquals(data.size, source.read(buffer, 0, data.size))
            assertArrayEquals(data, buffer)
            assertEquals(1, requests.size)
        } finally {
            source.close()
        }
    }

    @Test fun imageLabeledHlsNeedsAnActualPlaylistAndPreservesBytes() {
        for (header in listOf("#EXTM3U\n#EXT-X-VERSION:3", "\uFEFF#EXTM3U\r\n#EXT-X-STREAM-INF:BANDWIDTH=480000")) {
            val data = "$header\nnext.m3u8\n".toByteArray()
            val source = open("image/webp", data)
            try {
                assertEquals(listOf("application/x-mpegURL"), source.responseHeaders["Content-Type"])
                val copy = ByteArray(data.size)
                assertEquals(data.size, source.read(copy, 0, copy.size))
                assertArrayEquals(data, copy)
            } finally {
                source.close()
            }
        }
        assertEquals(2, requests.size)
        for (bad in listOf("#EXTM3U", "#EXTM3UX\n#EXT-X-VERSION:3", "<html>#EXTM3U\n#EXT-X-VERSION:3")) {
            assertThrows(HttpDataSource.InvalidContentTypeException::class.java) { open("image/jpeg", bad) }
        }
    }

    @Test fun jpegLabeledMp4PreservesHeaderAndDoesNotProbeAgain() {
        val data = java.nio.ByteBuffer.allocate(40).putInt(32).put("ftypisom".toByteArray())
            .putInt(512).put("isomiso2avc1mp41".toByteArray()).putInt(8).put("free".toByteArray()).array()
        val source = open("image/jpeg", data, 206)
        try {
            assertEquals(listOf("video/mp4"), source.responseHeaders["Content-Type"])
            val buffer = ByteArray(data.size)
            assertEquals(data.size, source.read(buffer, 0, data.size))
            assertArrayEquals(data, buffer)
            assertEquals(1, requests.size)
        } finally {
            source.close()
        }
        for (bad in listOf(data.copyOf(32), data.clone().apply { this[8] = 97 },
                data.clone().apply { this[36] = 0 }, byteArrayOf(-1, -40, -1, -32))) {
            assertThrows(HttpDataSource.InvalidContentTypeException::class.java) { open("image/jpeg", bad) }
        }
    }

    @Test fun rejectsRealImagesAndFalseSyncPatterns() {
        val samples = listOf(
            byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 13, 10, 26, 10),
            tsPackets().copyOf(188 * 4),
            tsPackets().apply { this[188 * 3] = 0 },
            tsPackets().apply { this[3] = 0 },
        )
        for (data in samples) {
            assertThrows(HttpDataSource.InvalidContentTypeException::class.java) { open("image/png", data) }
        }
    }

    @Test fun rejectsErrorDocumentsAndBoundsErrorReads() {
        assertThrows(HttpDataSource.InvalidContentTypeException::class.java) { open("text/html", "<html>error</html>") }
        assertThrows(HttpDataSource.InvalidContentTypeException::class.java) { open("application/json", "{}") }
        val error = assertThrows(HttpDataSource.InvalidResponseCodeException::class.java) {
            open("text/plain", "a".repeat(100000), 503)
        }
        assertEquals(65536, error.responseBody.size)
    }

    @Test fun rejectsErrorPagesWithoutRepeatingTheChunkButStillRetriesTimeouts() {
        val error = assertThrows(HttpDataSource.InvalidContentTypeException::class.java) {
            open("text/html", "<html>no media</html>")
        }
        val event = LoadEventInfo.Builder(1L, error.dataSpec, 0L).build()
        val data = MediaLoadData(C.DATA_TYPE_MEDIA)
        fun delayFor(cause: IOException) = HlsErrorHandlingPolicy().getRetryDelayMsFor(
            LoadErrorHandlingPolicy.LoadErrorInfo(event, data, cause, 1),
        )
        assertEquals(RetryPolicy.Transport.INVALID_CONTENT, RetryPolicy.transport(0, IOException(error)))
        assertEquals(C.TIME_UNSET, delayFor(error))
        assertEquals(C.TIME_UNSET, delayFor(IOException(error)))
        assertTrue(delayFor(SocketTimeoutException()) > 0)
    }
}
