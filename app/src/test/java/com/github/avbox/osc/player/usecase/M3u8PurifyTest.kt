package com.github.avbox.osc.player.usecase

import android.app.Application
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class M3u8PurifyTest {
    private val source = "https://vod.example/season/hd/index.m3u8?token=123"
    private val insert = "#EXTINF:5,\nhttps://other.example/clip.ts\n"
    private val end = "#EXT-X-ENDLIST\n"

    private fun playlist(extra: String = "") = "#EXTM3U\n" + (1..8).joinToString("") {
        (if (it == 5) extra else "") + "#EXTINF:6,\nep$it.ts\n"
    } + end

    @Test fun skipsForeignIslandAndPreservesRelativePaths() {
        val output = requireNotNull(M3u8.purify(source, playlist(insert)))
        assertEquals(1, M3u8.currentAdCount)
        assertFalse(output.contains("other.example"))
        assertTrue(output.trim().endsWith("#EXT-X-ENDLIST"))
        for (n in 1..8) assertTrue(output.contains("https://vod.example/season/hd/ep$n.ts"))
        assertEquals(8, output.lines().count { it.startsWith("#EXTINF:") })
    }

    @Test fun keepsLegitimateCdnSwitchAndQueryParameters() {
        val input = playlist().replace("ep5.ts", "https://other.example/ep5.ts?ad=0")
        val output = requireNotNull(M3u8.purify(source, input))
        assertEquals(0, M3u8.currentAdCount)
        assertTrue(output.contains("ep5.ts?ad=0"))
    }

    @Test fun cueOutAndInWorkOnSameServer() {
        val input = playlist("#EXT-X-CUE-OUT:5\n#EXTINF:5,\nbreak.ts\n#EXT-X-CUE-IN\n")
        val output = requireNotNull(M3u8.purify(source, input.replace("\n", "\r\n")))
        assertEquals(1, M3u8.currentAdCount)
        assertFalse(output.contains("break.ts"))
        assertTrue(output.contains("ep5.ts"))
    }

    @Test fun foreignBreakWithExplicitBoundaries() {
        val input = playlist("#EXT-X-DISCONTINUITY\n" + insert + "#EXT-X-DISCONTINUITY\n")
            .replace("ep5.ts", "a-different-file.ts")
        val output = requireNotNull(M3u8.purify(source, input))
        assertEquals(1, M3u8.currentAdCount)
        assertFalse(output.contains("clip.ts"))
        assertTrue(output.contains("a-different-file.ts"))
    }

    @Test fun shortForeignPrerollPreservesHeaderAndFirstEpisodeSegment() {
        val input = playlist().replace("#EXTM3U\n", "#EXTM3U\n#EXT-X-TARGETDURATION:6\n" +
            insert + "#EXT-X-DISCONTINUITY\n")
        val output = requireNotNull(M3u8.purify(source, input))
        assertTrue(output.startsWith("#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:6,"))
        assertFalse(output.contains("clip.ts"))
        assertTrue(output.contains("ep1.ts"))
        assertEquals(1, M3u8.currentAdCount)
    }

    @Test fun keepsOrdinaryCdnHandoffAndUnboundedOpening() {
        for (prefix in listOf(insert, insert.replace("clip.ts", "ep0.ts") + "#EXT-X-DISCONTINUITY\n")) {
            val input = playlist().replace("#EXTM3U\n", "#EXTM3U\n" + prefix)
            val output = requireNotNull(M3u8.purify(source, input))
            assertTrue(output.contains("other.example"))
            assertEquals(0, M3u8.currentAdCount)
        }
    }

    @Test fun sameHostDifferentFolderInterruptsConsecutiveEpisodeSegments() {
        val clip = (1..3).joinToString("") { "#EXTINF:6,\n/other/x$it.ts\n" }
        val input = playlist("#EXT-X-DISCONTINUITY\n" + clip + "#EXT-X-DISCONTINUITY\n")
            .replace("#EXT-X-ENDLIST", (9..30).joinToString("") { "#EXTINF:6,\nep$it.ts\n" } + end)
        val output = requireNotNull(M3u8.purify(source, input))
        assertFalse(output.contains("/other/"))
        assertEquals(3, M3u8.currentAdCount)
        assertTrue(output.contains("ep4.ts"))
        assertTrue(output.contains("ep5.ts"))
    }

    @Test fun unsafePlaylistsStayOnOriginalUrl() {
        for (input in listOf(
            playlist(insert).removeSuffix(end),
            playlist("#EXT-X-CUE-OUT:6\n"),
            playlist("#EXT-X-BYTERANGE:200@0\n"),
            playlist("#EXT-X-KEY:METHOD=AES-128,URI=\"key\"\n"),
            "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=123\nhd.m3u8\n",
            playlist("#EXTINF:9,\n"),
        )) {
            assertNull(M3u8.purify(source, input))
            assertEquals(0, M3u8.currentAdCount)
        }
    }
}
