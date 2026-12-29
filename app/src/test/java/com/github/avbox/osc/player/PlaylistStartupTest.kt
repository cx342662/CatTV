package com.github.avbox.osc.player

import android.app.Application
import com.github.avbox.osc.player.engine.MediaSources
import com.github.avbox.osc.player.usecase.M3u8PurifyUseCase
import java.lang.reflect.Proxy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PlaylistStartupTest {
    private val url = "https://vod.example/index.m3u8"
    private val useCase = M3u8PurifyUseCase(RuntimeEnvironment.getApplication(), object : M3u8PurifyUseCase.Callback {
        override fun startPlayUrl(url: String?, headers: HashMap<String, String>?) = Unit
        override fun onM3u8ProxyUrl(proxyUrl: String?, sourceUrl: String?) = Unit
    })

    @Test fun directPlayAndNextEpisodeUseCurrentGeneration() {
        var generation = 3
        val received = mutableListOf<Int>()
        val bridge = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(PlaybackViewBridge::class.java)) { _, method, args ->
            if (method.name == "playM3u8") received.add(args[2] as Int)
            null
        } as PlaybackViewBridge
        val host = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(PlaybackStarter.Host::class.java)) { _, method, args ->
            when (method.name) {
                "resolverCurrentGen" -> generation
                "resolverIsParseResultCurrent" -> args[0] == generation
                "playerCfg" -> org.json.JSONObject().put("pl", 3)
                "sourceKey" -> ""
                "view" -> bridge
                else -> null
            }
        } as PlaybackStarter.Host
        val starter = PlaybackStarter(host) { true }
        starter.playUrl(url, null)
        generation++
        starter.playUrl(3, url, null)
        starter.playUrl(url, null)
        assertEquals(listOf(3, 4), received)
        assertTrue(MediaSources.isHlsUri("http://127.0.0.1:9978/proxyM3u8/index.m3u8?k=1"))
    }

    @Test fun media3FiltersInPlaceAndKeepsOriginalWhenDisabledOrLive() {
        val text = "#EXTM3U\n#EXT-X-TARGETDURATION:5\n#EXTINF:5,\na.ts\n#EXT-X-CUE-OUT:5\n#EXTINF:5,\nmid.ts\n#EXT-X-CUE-IN\n#EXTINF:5,\nb.ts\n#EXT-X-ENDLIST"
        fun parse(enabled: Boolean, source: String) = com.github.avbox.osc.player.engine.HlsEndList(enabled)
            .createPlaylistParser().parse(android.net.Uri.parse(url), source.byteInputStream()) as
            androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
        assertEquals(3, parse(false, text).segments.size)
        assertEquals(3, parse(true, text.substringBefore("#EXT-X-ENDLIST")).segments.size)
        val clean = parse(true, text)
        assertEquals(listOf("a.ts", "b.ts"), clean.segments.map { it.url.substringAfterLast('/') })
        assertEquals(10_000_000L, clean.durationUs)
        assertEquals(3, parse(true, text.replace("#EXTM3U", "#EXTM3U\n#" + "x".repeat(2_000_000))).segments.size)
        assertEquals(mapOf("Referer" to url), MediaSources.toRequestHeaders(mapOf("TVBox-Filter-Hls" to "1", "Referer" to url)))
    }

    @Test fun defaultKernelStartsOriginalUrlOnceWithoutUiInspection() {
        val starts = mutableListOf<String>()
        val bridge = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(PlaybackViewBridge::class.java)) { _, method, args ->
            when (method.name) {
                "isPageAlive" -> true
                "playM3u8" -> error("unexpected preflight")
                "startVideoPlayback" -> {
                    starts.add(args[0] as String)
                    assertEquals("1", (args[1] as Map<*, *>)["TVBox-Filter-Hls"])
                    null
                }
                else -> null
            }
        } as PlaybackViewBridge
        val host = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(PlaybackStarter.Host::class.java)) { _, method, args ->
            when (method.name) {
                "resolverCurrentGen" -> 4
                "resolverIsParseResultCurrent" -> args[0] == 4
                "playerCfg" -> org.json.JSONObject().put("pl", 2)
                "attemptState" -> PlaybackAttemptState()
                "getSavedProgress" -> 0L
                "sourceKey", "progressKey" -> ""
                "view" -> bridge
                else -> null
            }
        } as PlaybackStarter.Host
        val starter = PlaybackStarter(host) { true }
        starter.playUrl(3, url, null)
        starter.playUrl(url, null)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(listOf(url), starts)
    }

    @Test fun delayedInspectionFallsBack() = runBlocking {
        assertNull(useCase.resolvePlaylist(url, null) { _, _ ->
            delay(5000L)
            error("inspection was not cancelled")
        })
    }

    @Test fun cancelledEpisodeDoesNotStartFallback() = runBlocking {
        try {
            useCase.resolvePlaylist(url, null) { _, _ -> throw CancellationException() }
            fail("cancelled episode resumed")
        } catch (_: CancellationException) {
            Unit
        }
    }

    @Test fun failedRequestAndUnmodifiedPlaylistsFallBack() = runBlocking {
        assertNull(useCase.resolvePlaylist(url, null) { _, _ -> throw java.io.IOException() })
        assertNull(useCase.resolvePlaylist(url, null) { _, _ -> url to "#EXTM3U\n#EXTINF:6,\nx.ts\n#EXT-X-ENDLIST" })
    }

    @Test fun redirectsUseFinalDirectoryForSegments() = runBlocking {
        val result = useCase.resolvePlaylist(url, null) { _, _ ->
            "https://cdn.example/show/list.m3u8" to
                "#EXTM3U\n#EXTINF:5,\na.ts\n#EXT-X-CUE-OUT:5\n#EXTINF:5,\nmid.ts\n#EXT-X-CUE-IN\n#EXTINF:5,\nb.ts\n#EXT-X-ENDLIST"
        }
        assertTrue(requireNotNull(result).first.contains("https://cdn.example/show/b.ts"))
        assertEquals(1, result.second)
    }
}
