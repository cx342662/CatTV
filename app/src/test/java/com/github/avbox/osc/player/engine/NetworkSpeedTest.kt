package com.github.avbox.osc.player.engine

import org.junit.Assert.assertEquals
import org.junit.Test
import android.app.Application
import android.net.Uri
import androidx.media3.datasource.DataSpec
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class NetworkSpeedTest {
    @Test fun countsOnlyCurrentMediaTransfersAndIgnoresLocalData() {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).code(200).message("OK")
                .protocol(Protocol.HTTP_1_1).body(ByteArray(8192).toResponseBody()).build()
        }.build()
        val sources = MediaSources(RuntimeEnvironment.getApplication(), client)
        val buffer = ByteArray(512)
        val url = DataSpec(Uri.parse("https://example.com/video.mp4"))
        sources.beginTransfer()
        val first = sources.createDataSourceFactory(emptyMap()).createDataSource()
        try {
            first.open(url)
            assertEquals(512, first.read(buffer, 0, 512))
            assertEquals(512L, sources.bytesPerSecond())
            sources.beginTransfer()
            first.read(buffer, 0, 512)
            assertEquals(0L, sources.bytesPerSecond())
        } finally {
            first.close()
        }
        val local = sources.createDataSourceFactory(emptyMap()).createDataSource()
        try {
            local.open(DataSpec(Uri.parse("data:text/plain,hello")))
            assertEquals(5, local.read(buffer, 0, 512))
            assertEquals(0L, sources.bytesPerSecond())
        } finally {
            local.close()
        }
    }

    @Test fun countsOverlappingReadsOnceEvenWhenOverlaysPollTogether() {
        var time = 5000L
        val rate = NetworkSpeed { time }
        rate.record(100)
        rate.record(40)
        time += 300
        rate.record(75)
        repeat(3) { assertEquals(215L, rate.bytesPerSecond()) }
        time += 700
        assertEquals(75L, rate.bytesPerSecond())
        time += 300
        assertEquals(0L, rate.bytesPerSecond())
        time += 1700
        rate.record(500)
        assertEquals(500L, rate.bytesPerSecond())
        assertEquals(0L, NetworkSpeed { time }.bytesPerSecond())
    }
}
