package com.github.avbox.osc.player

import android.app.Application
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import java.lang.reflect.Proxy
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PlayUrlSniffTest {
    private val page = "https://page.invalid/watch"
    private val media = "https://media.invalid/play"
    private val web = WebView(RuntimeEnvironment.getApplication())
    private val ui = LinkedBlockingDeque<Runnable>()
    private val starts = mutableListOf<Pair<String, Map<*, *>>>()
    private lateinit var resolver: PlayUrlResolver

    @Before fun openPage() {
        val bridge = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(PlaybackViewBridge::class.java)) { _, method, args ->
            when (method.name) {
                "newSniffWebView" -> web
                "isPageAlive" -> true
                "runOnUi" -> ui.addLast(args[0] as Runnable)
                else -> null
            }
        } as PlaybackViewBridge
        val host = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(PlayUrlResolver.Host::class.java)) { _, method, args ->
            when (method.name) {
                "view" -> bridge
                "playUrl" -> starts.add((args[1] as String) to (args[2] as Map<*, *>))
                else -> null
            }
        } as PlayUrlResolver.Host
        resolver = PlayUrlResolver(host)
        resolver.initParse("test", false, "", page)
        drainUi()
    }

    @After fun closePage() {
        resolver.stopParse()
        resolver.stopLoadWebView(true)
    }

    private fun drainUi() {
        while (ui.isNotEmpty()) ui.removeFirst().run()
    }

    private fun intercept(address: String, headers: Map<String, String>, verb: String = "GET", main: Boolean = false) =
        web.webViewClient.shouldInterceptRequest(web, object : WebResourceRequest {
            override fun getUrl() = Uri.parse(address)
            override fun getMethod() = verb
            override fun getRequestHeaders() = HashMap(headers)
            override fun isForMainFrame() = main
            override fun isRedirect() = false
            override fun hasGesture() = false
        })

    @Test fun mediaIsBlockedBeforeUiDispatchAndOnlyPlayedOnce() {
        val retained = mapOf("User-Agent" to "test-browser", "Referer" to page,
            "Origin" to "https://page.invalid", "Sec-Fetch-Dest" to "video", "Accept" to "*/*")
        val request = retained + mapOf("rAnGe" to "bytes=128-255", "IF-Range" to "etag",
            "if-none-match" to "*", "If-Modified-Since" to "yesterday", "If-Match" to "etag",
            "Host" to "media.invalid", "X-Invalid" to "bad\nheader")
        repeat(2) {
            val blocked = requireNotNull(intercept(media, request))
            assertEquals(-1, requireNotNull(blocked.data).read())
        }
        assertTrue(starts.isEmpty())
        drainUi()
        assertEquals(media, starts.single().first)
        assertEquals(retained, starts.single().second)
    }

    @Test fun ordinaryGetNavigationAndNonGetAreNotClaimed() {
        val hint = mapOf("Accept" to "video/mp4")
        assertNull(intercept(media, mapOf("Range" to "bytes=0-")))
        assertNull(intercept(page, hint, main = true))
        assertNull(intercept("$media.mp4", hint, verb = "POST"))
        assertNull(intercept("$media.js", hint))
        assertTrue(ui.isEmpty())
        assertTrue(starts.isEmpty())
    }

    @Test fun staleMatchCannotPlayAfterEpisodeSwitch() {
        assertNotNull(intercept(media, mapOf("Accept" to "application/vnd.apple.mpegurl")))
        resolver.nextGen()
        drainUi()
        assertTrue(starts.isEmpty())
    }

    @Test fun extensionlessPlaylistRequiresConfirmedDocumentTypeAndCleanHeaders() {
        val headers = mapOf("X-Test" to "local", "Range" to "bytes=0-", "If-Range" to "etag")
        assertNull(intercept(page, headers, main = true))
        web.webViewClient.onPageFinished(web, page)
        val callback = requireNotNull(shadowOf(web).lastEvaluatedJavascriptCallback)
        callback.onReceiveValue("\"application/vnd.apple.mpegurl\"")
        requireNotNull(ui.poll(3, TimeUnit.SECONDS)).run()
        drainUi()
        assertEquals(page, starts.single().first)
        assertEquals(mapOf("X-Test" to "local"), starts.single().second)
    }

    @Test fun htmlAndStaleDocumentCallbacksDoNotStartPlayback() {
        assertNull(intercept(page, emptyMap(), main = true))
        web.webViewClient.onPageFinished(web, page)
        val callback = requireNotNull(shadowOf(web).lastEvaluatedJavascriptCallback)
        callback.onReceiveValue("\"text/html\"")
        assertNull(intercept(media, emptyMap(), main = true))
        callback.onReceiveValue("\"application/x-mpegurl\"")
        resolver.nextGen()
        drainUi()
        assertTrue(starts.isEmpty())
    }
}
