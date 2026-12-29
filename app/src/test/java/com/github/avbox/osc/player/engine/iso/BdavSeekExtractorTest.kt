package com.github.avbox.osc.player.engine.iso

import androidx.media3.common.C
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import androidx.media3.extractor.TrackOutput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BdavSeekExtractorTest {

    @Test
    fun standaloneOnly() {
        assertTrue(IsoExtractorsFactory().createExtractors().single() is PrimaryVideoExtractor)
        val factory = IsoExtractorsFactory(standaloneBdav = true)
        assertTrue(factory.createExtractors().single() is BdavSeekExtractor)
    }

    @Test
    fun readsFirstGopWithoutMovingPresentationTarget() {
        val map = BdavSeekMap(LinearMap())
        for (target in listOf(250_000L, 850_000L, 2_250_000L, 2_500_000L)) {
            assertEquals(SeekPoint(target, 0L), map.getSeekPoints(target).first)
            assertEquals(SeekPoint.START, map.decodeStart(target))
        }
    }

    @Test
    fun preservesPositionAndClockForNonUserSeeks() {
        val original = StubExtractor()
        val extractor = BdavSeekExtractor(original)
        extractor.seek(3L, 4_750_000L)
        assertEquals(SeekPoint(4_750_000L, 3L), original.last)
        val output = MapOutput()
        extractor.init(output)
        val point = output.map.getSeekPoints(4_750_000L).first
        assertEquals(SeekPoint(4_750_000L, 5_100_000L), point)
        extractor.seek(point.position, point.timeUs)
        assertEquals(SeekPoint(2_550_000L, point.position), original.last)
        extractor.seek(33L, point.timeUs)
        assertEquals(SeekPoint(4_750_000L, 33L), original.last)
    }

    @Test
    fun returnToStartReplacesPendingTsBinarySearch() {
        val original = StubExtractor()
        val extractor = BdavSeekExtractor(original)
        val output = MapOutput()
        extractor.init(output)
        extractor.seek(0L, 0L)
        assertEquals(SeekPoint.START, original.last)
        for (target in listOf(850_000L, 0L)) {
            val far = output.map.getSeekPoints(13_100_000L).first
            extractor.seek(far.position, far.timeUs)
            val near = output.map.getSeekPoints(target).first
            extractor.seek(near.position, near.timeUs)
            assertEquals(SeekPoint(1L, 0L), original.last)
        }
        extractor.init(output)
        extractor.seek(0L, 0L)
        assertEquals(SeekPoint.START, original.last)
    }

    @Test
    fun capsEstimatedPrerollOnHighBitrateStream() {
        val source = LinearMap(20L)
        val target = 7_380_000L
        val start = requireNotNull(BdavSeekMap(source).decodeStart(target))
        val delta = source.getSeekPoints(target).first.position - start.position
        assertTrue(delta in 1L..M2TS_MAX_READ)
        assertEquals(target - M2TS_MAX_READ / 20L, start.timeUs)
    }

    @Test
    fun passesThroughUnavailableAndOutOfRangeTimes() {
        val source = LinearMap()
        val map = BdavSeekMap(source)
        assertNull(map.decodeStart(C.TIME_UNSET))
        assertNull(map.decodeStart(0L))
        assertNull(map.decodeStart(map.durationUs + 1))
        val unseekable = SeekMap.Unseekable(C.TIME_UNSET)
        assertEquals(unseekable.getSeekPoints(850_000L), BdavSeekMap(unseekable).getSeekPoints(850_000L))
    }

    private class LinearMap(val scale: Long = 2L) : SeekMap {
        override fun isSeekable() = true
        override fun getDurationUs() = 18_000_000L
        override fun getSeekPoints(timeUs: Long) = SeekMap.SeekPoints(SeekPoint(timeUs, timeUs * scale))
    }

    private class StubExtractor : Extractor {
        var last: SeekPoint? = null
        override fun sniff(input: ExtractorInput) = false
        override fun init(output: ExtractorOutput) = output.seekMap(LinearMap())
        override fun read(input: ExtractorInput, seekPosition: PositionHolder) = Extractor.RESULT_END_OF_INPUT
        override fun seek(position: Long, timeUs: Long) {
            last = SeekPoint(timeUs, position)
        }
        override fun release() = Unit
    }

    private class MapOutput : ExtractorOutput {
        lateinit var map: SeekMap
        override fun track(id: Int, type: Int): TrackOutput = error("Unexpected track")
        override fun endTracks() = Unit
        override fun seekMap(seekMap: SeekMap) {
            map = seekMap
        }
    }
}
