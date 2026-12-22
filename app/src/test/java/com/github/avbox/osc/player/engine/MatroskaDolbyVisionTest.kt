package com.github.avbox.osc.player.engine

import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.DiscardingTrackOutput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mkv.MatroskaExtractor
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MatroskaDolbyVisionTest {
    // Minimal EBML track with a 3840x2160 60 Hz Main10 PQ hvcC generated from a
    // gray test pattern, and a separate Profile 7 BlockAdditionMapping (dvcC).
    private fun extracted(): Format {
        val bytes = (
            "1a45dfa3934282886d6174726f736b6142f78101428581021853806740e11549a966872ad7b1830f4240" +
            "1654ae6b40c7ae40c4d781018381018690565f4d504547482f49534f2f4845564323e3838400fe502be088b0820f00ba820870" +
            "63a2f201222000000090000000000099f000fcfdfafa00000f03a00001001840010c01ffff222000000300900000030000030099959409" +
            "a10001002e420101222000000300900000030000030099a001e020021c4d965654a4c2f016a040412080000003008000001e04a2000100064401c073c189" +
            "41e4a241e7846476634341ed9801000e4f60" + "00".repeat(19) + "1f43b67583e78100"
        ).chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val stream = bytes.inputStream()
        val input = DefaultExtractorInput(DataReader { b, off, len -> stream.read(b, off, len) }, 0, bytes.size.toLong())
        val extractor = MatroskaExtractor()
        var video: Format? = null
        extractor.init(object : ExtractorOutput {
            override fun track(id: Int, type: Int): TrackOutput = object : TrackOutput by DiscardingTrackOutput() {
                override fun format(format: Format) { video = format }
            }
            override fun endTracks() = Unit
            override fun seekMap(seekMap: SeekMap) = Unit
        })
        try {
            val seek = PositionHolder()
            while (video == null && extractor.read(input, seek) == Extractor.RESULT_CONTINUE) Unit
            return requireNotNull(video)
        } finally {
            extractor.release()
        }
    }

    private fun player(native: Boolean = false, hevc: Boolean = true) = DolbyVisionCompatibility(
        RuntimeEnvironment.getApplication(), nativeSupport = { native }, hevcSupport = { hevc },
    )

    @Test fun media3MatroskaTrackCanUseHardwareHevcWithoutAnExtraConfigurationRecord() {
        val original = extracted()
        assertEquals(MimeTypes.VIDEO_MATROSKA, original.containerMimeType)
        assertEquals("dvhe.07.09", original.codecs)
        assertEquals(1, original.initializationData.size)
        assertEquals(3840, original.width)
        assertEquals(2160, original.height)
        val base = requireNotNull(player().adaptedFormat(original))
        assertEquals(MimeTypes.VIDEO_H265, base.sampleMimeType)
        assertTrue(base.codecs.orEmpty().startsWith("hvc1.2."))
        assertEquals(original.colorInfo, base.colorInfo)
        assertArrayEquals(original.initializationData.single(), base.initializationData.single())
        assertEquals(MimeTypes.VIDEO_DOLBY_VISION, original.sampleMimeType)
    }

    @Test fun nativeDecoderHasPriorityUntilItActuallyFailsAndResetsForTheNextTitle() {
        val format = extracted()
        val policy = player(native = true)
        assertNull(policy.adaptedFormat(format))
        policy.useBaseOnRetry(true)
        assertEquals(MimeTypes.VIDEO_H265, policy.adaptedFormat(format)?.sampleMimeType)
        policy.useBaseOnRetry(false)
        assertNull(policy.adaptedFormat(format))
    }

    @Test fun refuseIncompatibleOrEncryptedTracksAndIncompleteParameterSets() {
        val format = extracted()
        val policy = player()
        assertNull(player(hevc = false).adaptedFormat(format))
        assertNull(policy.adaptedFormat(format.buildUpon().setCodecs("dvhe.05.09").build()))
        assertNull(policy.adaptedFormat(format.buildUpon().setCryptoType(C.CRYPTO_TYPE_FRAMEWORK).build()))
        assertNull(policy.adaptedFormat(format.buildUpon().setContainerMimeType(MimeTypes.VIDEO_MP4).build()))
        assertNull(policy.adaptedFormat(format.buildUpon().setInitializationData(emptyList()).build()))
        val csd = format.initializationData.single()
        assertNull(policy.adaptedFormat(format.buildUpon().setInitializationData(listOf(csd.copyOf(28))).build()))
    }

    @Test fun compactOnlyTheCurrentSampleAndStripEnhancementNalUnits() {
        val rpu = byteArrayOf(0, 0, 1, 124, 1, 3)
        val picture = byteArrayOf(0, 0, 0, 1, 2, 1, 13, 15)
        val el = byteArrayOf(0, 0, 1, 126, 1, 99)
        val sample = rpu + picture + el + picture
        val scratch = sample + el + picture
        val size = DolbyVisionAccessUnit.retainBase(scratch, sample.size)
        assertEquals(2 * picture.size, size)
        assertArrayEquals(picture + picture, scratch.copyOf(size))
        assertEquals(-1, DolbyVisionAccessUnit.retainBase(scratch, scratch.size + 1))
    }
}
