package com.github.avbox.osc.net

import com.github.avbox.osc.bean.DriveShare
import com.github.avbox.osc.bean.ShareStatus
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.MediaType.Companion.toMediaType
import org.junit.Assert.*
import org.junit.Test

class SharePageProbeTest {
    private val link = DriveShare.find("http://pan.quark.cn/s/V1234567?pwd=private#part").single()

    private suspend fun status(code: Int, text: String, type: String = "text/html"): ShareStatus {
        val requests = AtomicInteger()
        val client = OkHttpClient.Builder().followRedirects(false).addInterceptor { chain ->
            requests.incrementAndGet()
            val request = chain.request()
            assertEquals("https://pan.quark.cn/s/V1234567", request.url.toString())
            assertNull(request.header("Cookie"))
            assertNull(request.header("Authorization"))
            if (code == -1) throw SocketTimeoutException()
            if (code == -2) throw IOException()
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .message("test").code(code).header("Location", "https://outside.invalid/login")
                .body(text.toResponseBody(type.toMediaType())).build()
        }.build()
        return SharePageProbe(client).check(link).also { assertEquals(1, requests.get()) }
    }

    @Test fun pageStatusAndRedirectsAreNotPlaybackAssertions() = runBlocking {
        assertEquals(ShareStatus.EXPIRED, status(404, ""))
        assertEquals(ShareStatus.EXPIRED, status(410, ""))
        assertEquals(ShareStatus.RESTRICTED, status(403, ""))
        assertEquals(ShareStatus.RESTRICTED, status(302, ""))
        assertEquals(ShareStatus.NETWORK, status(502, ""))
        assertEquals(ShareStatus.TIMEOUT, status(-1, ""))
        assertEquals(ShareStatus.NETWORK, status(-2, ""))
        assertEquals(ShareStatus.UNKNOWN, status(200, "fake", "application/octet-stream"))
    }

    @Test fun visibleTextTakesPrecedenceOverEmbeddedScriptMessages() = runBlocking {
        assertEquals(ShareStatus.PASSWORD, status(200, "<body>请输入提取码</body>"))
        assertEquals(ShareStatus.RESTRICTED, status(200, "<body>需要安全验证</body>"))
        assertEquals(ShareStatus.EXPIRED, status(200, "<title>分享已取消</title>"))
        assertEquals(ShareStatus.UNKNOWN, status(200, "<title>网盘</title><body><script>分享已取消</script></body>"))
        assertEquals(ShareStatus.REACHABLE, status(200, "<body>公开分享文档<script>分享已失效</script></body>"))
    }

    @Test fun closingWhileLoadingCancelsTheSocketCall() = runBlocking {
        val seen = CompletableDeferred<Call>()
        val client = OkHttpClient.Builder().addInterceptor {
            val call = it.call()
            seen.complete(call)
            while (!call.isCanceled()) Thread.sleep(5)
            throw IOException("closed")
        }.build()
        val job = launch { SharePageProbe(client).check(link) }
        val active = withTimeout(3000) { seen.await() }
        job.cancelAndJoin()
        assertTrue(active.isCanceled())
    }
}
