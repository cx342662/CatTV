package com.github.avbox.osc.player.engine

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.TimestampAdjuster
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.hls.HlsMediaChunkExtractor
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.DiscardingTrackOutput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.ts.TsExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class HlsTsEndTest {
    private val marker = HlsEndList()
    private val last = Uri.parse("https://media.invalid/v/last.ts?q=1")
    private val size = TsExtractor.TS_PACKET_SIZE * 6
    private val finalEntry = "#EXTINF:1,\nlast.ts?q=1\n"
    private val ended = finalEntry + "#EXT-X-ENDLIST\n"

    private fun master(body: String, filter: Boolean = false): HlsMultivariantPlaylist {
        val text = "#EXTM3U\n#EXT-X-VERSION:6\n#EXT-X-INDEPENDENT-SEGMENTS\n" + body.trimIndent() + "\n"
        return HlsEndList(filter).createPlaylistParser().parse(last, text.byteInputStream()) as HlsMultivariantPlaylist
    }

    @Test fun videoOnlyCodecHintsWithoutAudioGroupsRequireSegmentDiscovery() {
        for (filter in listOf(false, true)) {
            val list = master("""
                #EXT-X-STREAM-INF:BANDWIDTH=16000000,CODECS="hvc1.2.4.L153.B0",RESOLUTION=3840x2160
                uhd.m3u8
                #EXT-X-STREAM-INF:BANDWIDTH=2000000,CODECS="avc1.640028",RESOLUTION=1280x720
                hd.m3u8
            """, filter)
            assertTrue(list.hasIndependentSegments)
            assertEquals(listOf(2160, 720), list.variants.map { it.format.height })
            assertEquals(listOf("uhd.m3u8", "hd.m3u8"), list.variants.map { it.url.lastPathSegment })
            assertTrue(list.variants.all { it.format.codecs == null })
        }
    }

    @Test fun probeOnlyUndeclaredVariantsInMixedUhdMaster() {
        val list = master("""
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="surround",NAME="DDP",DEFAULT=YES,URI="ddp.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=16000000,CODECS="hvc1.2.4.L153.B0",RESOLUTION=3840x2160
            uhd.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=9000000,CODECS="hvc1.2.4.L153.B0",AUDIO="surround"
            split.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2000000,CODECS="avc1.640028,mp4a.40.2"
            hd.m3u8
            #EXT-X-I-FRAME-STREAM-INF:BANDWIDTH=100000,CODECS="avc1.640028",URI="seek.m3u8"
        """)
        assertEquals(listOf(null, "hvc1.2.4.L153.B0", "avc1.640028,mp4a.40.2", "avc1.640028"),
            list.variants.map { it.format.codecs })
        assertEquals("ddp.m3u8", list.audios.single().url?.lastPathSegment)
    }

    @Test fun declaredAudioKeepsItsCodecsAndRenditions() {
        for (codec in listOf("mp4a.40.2", "ec-3", "ac-3")) {
            val codecs = "hvc1.2.4.L153.B0,$codec"
            val list = master("""
                #EXT-X-STREAM-INF:BANDWIDTH=16000000,CODECS="$codecs",RESOLUTION=3840x2160
                uhd.m3u8
            """)
            assertEquals(codecs, list.variants.single().format.codecs)
        }
        val split = master("""
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="DDP",DEFAULT=YES,AUTOSELECT=YES,URI="audio.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=16000000,CODECS="hvc1.2.4.L153.B0",RESOLUTION=3840x2160,AUDIO="a"
            uhd.m3u8
        """)
        assertEquals("audio.m3u8", split.audios.single().url?.lastPathSegment)
        assertEquals("hvc1.2.4.L153.B0", split.variants.single().format.codecs)
    }

    private fun playlist(entries: String, refresh: Boolean = false) {
        val parser = if (refresh) marker.createPlaylistParser(HlsMultivariantPlaylist.EMPTY, null)
        else marker.createPlaylistParser()
        val text = "#EXTM3U\n#EXT-X-VERSION:7\n#EXT-X-TARGETDURATION:1\n" + entries
        parser.parse(Uri.parse("https://media.invalid/v/list.m3u8"), text.byteInputStream())
    }

    private fun reached(uri: Uri = last, length: Int = size, position: Long = length.toLong()): Boolean {
        val data = marker.track(ByteArrayDataSource(ByteArray(length)))
        data.open(DataSpec(uri))
        return try {
            marker.reached(position)
        } finally {
            data.close()
        }
    }

    @Test fun onlyTheExactLastAddressAfterEndListQualifies() {
        playlist(finalEntry)
        assertFalse(reached())
        playlist("#EXTINF:1,\nfirst.ts\n$ended", refresh = true)
        assertFalse(reached(Uri.parse("https://media.invalid/v/first.ts")))
        assertFalse(reached(Uri.parse("https://media.invalid/v/last.ts?q=2")))
        assertTrue(reached())
        playlist(finalEntry, refresh = true)
        assertFalse(reached())
    }

    @Test fun ambiguousOrPartialSegmentsUseNormalHlsHandling() {
        for (entry in listOf(
            "#EXTINF:1,\n./last.ts?q=1\n$ended",
            "#EXT-X-GAP\n$ended",
            "#EXT-X-MAP:URI=\"init.mp4\"\n$ended",
            "#EXT-X-KEY:METHOD=AES-128,URI=\"key\"\n$ended",
            "#EXT-X-BYTERANGE:$size@0\n$ended",
            "#EXT-X-PART:DURATION=0.5,URI=\"part.ts\"\n$ended",
            finalEntry + "#EXT-X-PART:DURATION=0.5,URI=\"part.ts\"\n#EXT-X-ENDLIST\n",
        )) {
            playlist(entry)
            assertFalse(entry, reached())
        }
    }

    @Test fun partialUnknownAndMisalignedReadsCannotFlush() {
        playlist(ended)
        assertFalse(reached(position = size - 188L))
        assertFalse(reached(length = size - 1))
        val stream = ByteArrayDataSource(ByteArray(size))
        val source = marker.track(object : DataSource by stream {
            override fun open(dataSpec: DataSpec): Long {
                stream.open(dataSpec)
                return C.LENGTH_UNSET.toLong()
            }
        })
        source.open(DataSpec(last))
        assertFalse(marker.reached(size.toLong()))
        source.close()
        val ranged = marker.track(stream)
        ranged.open(DataSpec.Builder().setUri(last).setLength(188L).build())
        assertFalse(marker.reached(188L))
        ranged.close()
    }

    @Test fun closingOrRefreshingClearsEndAndResumeCanFinishOnlyOnce() {
        playlist(ended)
        val data = marker.track(ByteArrayDataSource(ByteArray(size)))
        data.open(DataSpec(last))
        data.close()
        assertFalse(marker.reached(size.toLong()))
        data.open(DataSpec(last))
        playlist(finalEntry, refresh = true)
        assertFalse(marker.reached(size.toLong()))
        data.close()
        playlist(ended, refresh = true)
        data.open(DataSpec(last).subrange(37))
        assertTrue(marker.reached(size.toLong()))
        assertFalse(marker.reached(size.toLong()))
        data.close()
    }

    @Test fun simultaneousLoadsDoNotShareTheirEndMarker() {
        playlist(ended)
        val data = marker.track(ByteArrayDataSource(ByteArray(size)))
        data.open(DataSpec(last))
        val other = java.util.concurrent.FutureTask {
            marker.reached(size.toLong()) || reached(last.buildUpon().clearQuery().build())
        }
        Thread(other).start()
        assertFalse(other.get(5, java.util.concurrent.TimeUnit.SECONDS))
        assertTrue(marker.reached(size.toLong()))
        data.close()
    }

    @Test fun threeAvcFramesSurviveTheBoundaryWithoutAnExtraSample() {
        playlist("#EXTINF:1,\nfirst.ts\n$ended")
        val samples = mutableListOf<Long>()
        val output = object : ExtractorOutput {
            override fun track(id: Int, type: Int) = object : TrackOutput by DiscardingTrackOutput() {
                override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
                    if (type == C.TRACK_TYPE_VIDEO) samples.add(timeUs)
                }
            }
            override fun endTracks() = Unit
            override fun seekMap(seekMap: SeekMap) = Unit
        }
        fun read(uri: Uri, bytes: ByteArray, previous: HlsMediaChunkExtractor? = null): HlsMediaChunkExtractor {
            val data = marker.track(ByteArrayDataSource(bytes))
            val input = DefaultExtractorInput(data, 0L, data.open(DataSpec(uri)))
            try {
                val chunk = previous ?: HlsTsExtractorFactory(marker).createExtractor(
                    uri, Format.Builder().build(), null, TimestampAdjuster(0), emptyMap(), input, PlayerId.UNSET,
                ).also { it.init(output) }
                assertTrue(chunk.isReusable)
                var reads = 0
                while (chunk.read(input)) {
                    reads++
                    check(reads <= bytes.size / TsExtractor.TS_PACKET_SIZE + 2)
                }
                return chunk
            } finally {
                data.close()
            }
        }
        val bytes = threeRedFrames()
        val cut = 5 * TsExtractor.TS_PACKET_SIZE
        val chunk = read(Uri.parse("https://media.invalid/v/first.ts"), bytes.copyOfRange(0, cut))
        assertEquals(listOf(0L), samples)
        read(last, bytes.copyOfRange(cut, bytes.size), chunk)
        assertEquals(listOf(0L, 41666L, 83333L), samples)
    }

    private fun threeRedFrames() = (
        "474011100042f0250001c10000ff01ff0001fc80144812010646466d70656709536572766963653031777c43ca" + "ff".repeat(143) +
            "474000100000b00d0001c100000001f0002ab104b2" + "ff".repeat(167) +
            "475000100002b0120001c10000e100f0001be100f00015bd4d56" + "ff".repeat(162) +
            "474100306950000000007e00" + "ff".repeat(98) +
            "000001e0000080800521000100010000000109f0000000016764000aacb4f60220000003002000000601e244d4" +
            "0000000168ef0fcb0000016588840cffd2781eefa4f3288335eee2b23c959e49c1" +
            "474100319800" + "ff".repeat(151) + "000001e000008080052100011d4d0000000109f000000001419a26217ffee0" +
            "47410032981000000ea67e00" + "ff".repeat(145) + "000001e000008080052100013a990000000109f000000001419a46215ffec1"
        ).chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
