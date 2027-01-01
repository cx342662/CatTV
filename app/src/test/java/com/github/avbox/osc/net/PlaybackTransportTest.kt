package com.github.avbox.osc.net

import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class PlaybackTransportTest {
    @Test fun congestionDoesNotBlockMediaOrDuplicateCalls() {
        val busy = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val count = java.util.concurrent.atomic.AtomicInteger()
        val parent = OkHttpClient.Builder().addInterceptor {
            if (it.request().url.encodedPath == "/home") {
                busy.countDown()
                release.await(5, TimeUnit.SECONDS)
            } else count.incrementAndGet()
            Response.Builder().request(it.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body("test".toResponseBody()).build()
        }.build()
        parent.dispatcher.maxRequestsPerHost = 1
        val media = parent.newBuilder().playbackTransport().build()
        assertSame(parent.connectionPool, media.connectionPool)
        fun start(client: OkHttpClient, path: String) {
            client.newCall(Request.Builder().url("https://example.invalid/$path").build()).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = Unit
                override fun onResponse(call: Call, response: Response) {
                    response.close()
                    if (path == "play") finished.countDown()
                }
            })
        }
        try {
            start(parent, "home")
            assertTrue(busy.await(2, TimeUnit.SECONDS))
            start(media, "play")
            assertTrue(finished.await(2, TimeUnit.SECONDS))
            assertEquals(1, count.get())
        } finally {
            release.countDown()
            parent.dispatcher.executorService.shutdown()
            media.dispatcher.executorService.shutdown()
        }
    }

    @Test fun stagesAreMeasuredSeparately() {
        var clock = 100L
        val trace = StartupTrace { clock }
        clock += 8
        trace.dispatched()
        clock += 120
        trace.headers(200, 90, true)
        clock += 12
        val result = trace.summary(true)
        for (label in listOf("调度 8ms", "末跳响应 90ms", "累计到响应头 128ms", "响应头到首读 12ms", "总计 140ms"))
            assertTrue(result, result.contains(label))
    }
}
