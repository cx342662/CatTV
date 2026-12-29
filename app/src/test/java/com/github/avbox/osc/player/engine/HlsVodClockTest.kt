package com.github.avbox.osc.player.engine

import android.net.Uri
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.TimestampAdjuster
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ts.TsPayloadReader
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class HlsVodClockTest {
    private val base = "https://test.invalid/video/"
    private val first = "#EXTINF:2,\nfirst.ts\n"
    private val next = "#EXTINF:2,\nnext.ts?v=1\n"
    private val end = "#EXT-X-ENDLIST\n"
    private val header = "#EXTM3U\n#EXT-X-TARGETDURATION:2\n"

    private fun playlist(body: String = first + next + end): HlsEndList {
        val owner = HlsEndList()
        owner.createPlaylistParser().parse(Uri.parse(base + "list.m3u8"), (header + body).byteInputStream())
        return owner
    }

    private fun header(pts: Long, dts: Long): ByteArray {
        fun stamp(t: Long, prefix: Int) = byteArrayOf(
            (prefix or ((t ushr 29).toInt() and 14)).toByte(), (t ushr 22).toByte(),
            ((t ushr 14) or 1).toByte(), (t ushr 7).toByte(), ((t shl 1) or 1).toByte(),
        )
        return byteArrayOf(0, 0, 1, 0xe0.toByte(), 0, 0, 0x80.toByte(), 0xc0.toByte(), 10) +
            stamp(pts, 0x31) + stamp(dts, 0x11)
    }

    private fun read(
        clock: HlsVodClock,
        uri: String = "next.ts?v=1",
        startUs: Long = 2_000_000,
        pts: Long = 313_200,
        dts: Long = 302_400,
        packet: ByteArray = header(pts, dts),
        flags: Int = TsPayloadReader.FLAG_PAYLOAD_UNIT_START_INDICATOR,
        adjuster: TimestampAdjuster = TimestampAdjuster(TimestampAdjuster.MODE_SHARED),
        leading: HevcLeadingPictures? = null,
    ): Long {
        adjuster.sharedInitializeOrWait(true, startUs, 0L)
        val input = ParsableByteArray(byteArrayOf(7, 8) + packet).apply { position = 2 }
        val sink = object : TsPayloadReader {
            override fun init(timestampAdjuster: TimestampAdjuster, output: ExtractorOutput, id: TsPayloadReader.TrackIdGenerator) = Unit
            override fun seek() = Unit
            override fun consume(data: ParsableByteArray, flags: Int) {
                assertEquals(2, data.position)
                adjuster.adjustTsTimestamp(dts)
                adjuster.adjustTsTimestamp(pts)
            }
        }
        clock.wrap(sink, Uri.parse(base + uri), adjuster, leading).consume(input, flags)
        return adjuster.timestampOffsetUs
    }

    private fun anchored(owner: HlsEndList = playlist()): HlsVodClock {
        val clock = requireNotNull(owner.vodClock)
        assertEquals(-1_400_000L, read(clock, "first.ts", 0, 133_200, 126_000))
        return clock
    }

    @Test fun openGopUsesActualDecodeOriginAcrossDifferentReorderDepths() {
        val clock = anchored()
        for (dts in listOf(302_400L, 294_000L, 298_800L, 306_000L)) {
            assertEquals(-1_400_000L, read(clock, dts = dts))
        }
    }

    @Test fun missingOrDifferentOriginNeverCarriesOver() {
        val previous = anchored()
        assertEquals(-1_360_000L, read(requireNotNull(playlist().vodClock)))
        assertEquals(-1_360_000L, read(previous, uri = "next.ts?v=2"))
        assertEquals(-1_360_000L, read(anchored(playlist(first + next + next + end))))
    }

    @Test fun inconsistentPresentationTimesAndUnreasonableOffsetsAreIgnored() {
        val clock = anchored()
        assertEquals(-1_360_000L, read(clock, pts = 320_400))
        assertEquals(-1_100_000L, read(clock, dts = 279_000))
        assertEquals(-1_440_000L, read(clock, dts = 309_600))
        assertEquals(-1_360_000L, read(clock, flags = 0))
    }

    @Test fun rejectsTruncatedPesBrokenMarkersAndScrambledPayload() {
        val clock = anchored()
        val bytes = header(313_200, 302_400)
        for (size in 0 until bytes.size) assertEquals(-1_360_000L, read(clock, packet = bytes.copyOf(size)))
        for (i in listOf(2, 3, 6, 7, 8, 9, 11, 13, 14, 16, 18)) {
            assertEquals(-1_360_000L, read(clock, packet = bytes.copyOf().apply { this[i] = 0 }))
        }
        assertEquals(-1_360_000L, read(clock, packet = bytes.copyOf().apply { this[6] = 0xb0.toByte() }))
    }

    @Test fun existingAudioClockIsNeverReinitialized() {
        val adjuster = TimestampAdjuster(TimestampAdjuster.MODE_SHARED)
        adjuster.sharedInitializeOrWait(true, 2_000_000, 0)
        adjuster.adjustSampleTimestamp(3_388_000)
        assertEquals(-1_388_000L, read(anchored(), adjuster = adjuster))
    }

    @Test fun skipsLiveDiscontinuitiesGapsRangesAndEncryptedMedia() {
        assertNull(playlist(first + next).vodClock)
        for (marker in listOf(
            "#EXT-X-DISCONTINUITY", "#EXT-X-GAP", "#EXT-X-BYTERANGE:188@0", "#EXT-X-MAP:URI=\"init.mp4\"",
            "#EXT-X-KEY:METHOD=AES-128,URI=\"k\"", "#EXT-X-PART:DURATION=0.5,URI=\"p.ts\"",
        )) {
            assertNull(marker, playlist(first + marker + "\n" + next + end).vodClock)
        }
    }

    private fun frame(type: Int, pts: Long, dts: Long, index: Int): ByteArray {
        val packet = ByteArray(188) { 0xff.toByte() }
        packet[0] = 0x47
        packet[1] = 0x41
        packet[2] = 0
        packet[3] = (0x30 + index).toByte()
        packet[4] = 1
        packet[5] = if (index == 0) 0x40 else 0
        header(pts, dts).copyInto(packet, 6)
        byteArrayOf(0, 0, 1, (type shl 1).toByte(), 1, 0x80.toByte()).copyInto(packet, 25)
        return packet
    }

    private val cra get() = frame(21, 313_200, 302_400, 0)
    private val rasl get() = frame(8, 309_600, 306_000, 1)
    private val trail get() = frame(1, 324_000, 309_600, 2)

    private fun peek(bytes: ByteArray, length: Long = bytes.size.toLong(), maxRead: Int = 96 * 188): HevcLeadingPictures? {
        var read = 0
        val input = DefaultExtractorInput({ target, offset, size ->
            val count = minOf(47, size, bytes.size - read)
            if (count == 0) -1 else {
                bytes.copyInto(target, offset, read, read + count)
                read += count
                count
            }
        }, 0L, length)
        val proof = HevcLeadingPictures.peek(input)
        assertEquals(0L, input.position)
        assertEquals(0L, input.peekPosition)
        assertTrue(read <= maxRead)
        val restored = ByteArray(bytes.size)
        input.readFully(restored, 0, restored.size)
        assertArrayEquals(bytes, restored)
        return proof
    }

    @Test fun directStartUsesTheVerifiedLastLeadingDts() {
        val proof = requireNotNull(peek(cra + rasl + trail))
        assertEquals(3_400_000L, proof.decodeStartUs)
        assertEquals(-1_400_000L, read(requireNotNull(playlist().vodClock), leading = proof))
    }

    @Test fun leadingPicturesMayBeDecodedOutOfDisplayOrder() {
        val burst = frame(21, 313_500, 294_750, 0) + frame(9, 306_000, 298_500, 1) +
            frame(8, 302_250, 302_250, 2) + frame(8, 309_750, 306_000, 3) + frame(1, 328_500, 309_750, 4)
        assertEquals(3_400_000L, requireNotNull(peek(burst)).decodeStartUs)
    }

    @Test fun incompleteOrUnknownInputsLeaveTheReaderIntact() {
        val bytes = cra + rasl + trail
        assertNull(peek(bytes, -1))
        assertNull(peek(bytes, bytes.size + 1L))
        assertNull(peek(cra + rasl))
        assertNull(peek(bytes.copyOf(410), bytes.size.toLong()))
    }

    @Test fun ignoresMismatchedClockAndUnexpectedSegment() {
        val proof = requireNotNull(peek(cra + rasl + trail))
        val clock = requireNotNull(playlist().vodClock)
        assertEquals(-1_360_000L, read(clock, pts = 313_300, leading = proof))
        assertEquals(-1_360_000L, read(clock, uri = "other.ts", leading = proof))
        assertEquals(-1_360_000L, read(clock, flags = 0, leading = proof))
    }

    @Test fun skipsOtherAccessPointsAndNonLeadingPictures() {
        assertNull(peek(frame(20, 313_200, 302_400, 0) + rasl + trail))
        assertNull(peek(cra + frame(1, 309_600, 306_000, 1) + trail))
        assertNull(peek(cra + rasl + frame(1, 313_200, 309_600, 2)))
        assertNull(peek(cra + rasl.apply { this[30] = 0 } + trail))
    }

    @Test fun skipsMalformedAndDiscontinuousTransportPackets() {
        for (flag in listOf(0x80, 0x00)) assertNull(peek(cra.apply { this[5] = flag.toByte() } + rasl + trail))
        assertNull(peek(cra + rasl.apply { this[3] = 0x33 } + trail))
        assertNull(peek(cra + rasl.apply { this[3] = 0xb1.toByte() } + trail))
        assertNull(peek(cra + rasl.apply { this[4] = 0xff.toByte() } + trail))
        assertNull(peek(cra + rasl.apply { this[5] = 0x80.toByte() } + trail))
        assertNull(peek(cra + rasl.apply { this[0] = 0x46 } + trail))
    }

    @Test fun rejectsInconsistentPtsOrDtsSpacing() {
        assertNull(peek(cra + frame(8, 309_550, 306_000, 1) + trail))
        assertNull(peek(cra + frame(8, 309_600, 306_040, 1) + trail))
        assertNull(peek(cra + frame(8, 313_200, 306_000, 1) + trail))
        assertNull(peek(cra + frame(8, 309_600, 302_400, 1) + trail))
    }

    private fun padding(count: Int): ByteArray {
        val packet = ByteArray(188) { 0xff.toByte() }
        byteArrayOf(0x47, 0x1f, 0xff.toByte(), 0x10).copyInto(packet)
        return ByteArray(count * 188) { packet[it % 188] }
    }

    @Test fun paddingAloneNeverExtendsTheInitialProbe() {
        assertNull(peek(padding(96) + cra + rasl + trail))
    }

    @Test fun onlyTransportPaddingAfterTheProgramTableExtendsTheInitialBudget() {
        val pat = padding(1).apply { this[1] = 0x40; this[2] = 0; this[4] = 0; this[5] = 0 }
        val frames = cra + rasl + trail
        assertEquals(3_400_000L, requireNotNull(peek(pat + padding(100) + frames, maxRead = 104 * 188)).decodeStartUs)
        assertNull(peek(pat + padding(250) + frames, maxRead = (96 + 128) * 188))
        val other = padding(100).apply { for (i in indices step 188) this[i + 2] = 0x10 }
        assertNull(peek(pat + other + frames))
    }

    @Test fun onlyFinishedEventsWithAnUnbrokenTimelineQualify() {
        val event = "#EXT-X-PLAYLIST-TYPE:EVENT\n"
        val segments = first + next
        assertNull(playlist(event + segments).vodClock)
        assertEquals(-1_400_000L, read(anchored(playlist(event + segments + end))))
        for (extra in listOf("#EXT-X-MEDIA-SEQUENCE:9", "#EXT-X-DISCONTINUITY-SEQUENCE:1",
            "#EXT-X-PROGRAM-DATE-TIME:2024-01-01T00:00:00Z")) {
            assertNull(playlist(event + extra + "\n" + segments + end).vodClock)
        }
    }

    @Test fun onlyTheInitialAndSoleVariantMayCreateAClock() {
        val owner = HlsEndList()
        val main = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=900000\nmedia.m3u8\n"
        fun master(extra: String = "") = owner.createPlaylistParser().parse(
            Uri.parse(base + "main.m3u8"), (main + extra).byteInputStream(),
        ) as HlsMultivariantPlaylist
        val data = header + first + next + end
        val uri = Uri.parse(base + "media.m3u8")
        val single = master()
        val previous = owner.createPlaylistParser(single, null).parse(uri, data.byteInputStream())
            as androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
        anchored(owner)
        owner.createPlaylistParser(single, previous).parse(uri, data.byteInputStream())
        assertNull(owner.vodClock)
        owner.createPlaylistParser(single, null).parse(Uri.parse(base + "alternate.m3u8"), data.byteInputStream())
        assertNull(owner.vodClock)
        val multiple = master("#EXT-X-STREAM-INF:BANDWIDTH=1900000\nalternate.m3u8\n")
        owner.createPlaylistParser(multiple, null).parse(uri, data.byteInputStream())
        assertNull(owner.vodClock)
    }

    @Test fun largeCraCanUseOnlyTheBoundedExtendedProbe() {
        val limit = 256 * 1024
        val packets = limit / 188
        val fits = cra + padding(packets - 3) + rasl + trail
        assertEquals(3_400_000L, requireNotNull(peek(fits, maxRead = limit)).decodeStartUs)
        assertNull(peek(cra + padding(packets - 2) + rasl + trail, maxRead = limit))
    }

    @Test fun variantOrPlaylistRefreshDropsPriorAnchor() {
        val owner = playlist()
        anchored(owner)
        owner.createPlaylistParser(HlsMultivariantPlaylist.EMPTY, null).parse(
            Uri.parse(base + "other.m3u8"), (header + first + next + end).byteInputStream(),
        )
        assertNull(owner.vodClock)
    }
}
