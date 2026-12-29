package com.github.avbox.osc.player

import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import com.github.avbox.osc.player.core.OkHttpDataSource
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class PlaybackDataSourceTest {
    private val requests = mutableListOf<Request>()
    private fun open(type: String, response: String, status: Int = 200, offset: Long = 0): HttpDataSource {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requests += chain.request()
            Response.Builder().request(chain.request()).code(status).message("test").protocol(Protocol.HTTP_1_1)
                .body(response.toResponseBody(type.toMediaType())).build()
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

    @Test fun rejectsErrorDocumentsAndBoundsErrorReads() {
        assertThrows(HttpDataSource.InvalidContentTypeException::class.java) { open("text/html", "<html>error</html>") }
        assertThrows(HttpDataSource.InvalidContentTypeException::class.java) { open("application/json", "{}") }
        val error = assertThrows(HttpDataSource.InvalidResponseCodeException::class.java) {
            open("text/plain", "a".repeat(100000), 503)
        }
        assertEquals(65536, error.responseBody.size)
    }
}
