package com.github.avbox.osc.player.engine.iso

import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ForwardingExtractor
import androidx.media3.extractor.ForwardingExtractorOutput
import androidx.media3.extractor.ForwardingSeekMap
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint

internal class BdavSeekExtractor(delegate: Extractor) : ForwardingExtractor(delegate) {
    private var seekMap: BdavSeekMap? = null
    private var binarySeekIssued = false

    override fun init(output: ExtractorOutput) {
        seekMap = null
        binarySeekIssued = false
        super.init(object : ForwardingExtractorOutput(output) {
            override fun seekMap(map: SeekMap) {
                val adjusted = BdavSeekMap(map)
                this@BdavSeekExtractor.seekMap = adjusted
                super.seekMap(adjusted)
            }
        })
    }

    override fun seek(position: Long, timeUs: Long) {
        val start = seekMap?.decodeStart(timeUs)
        val decodeUs = if (start?.position == position) start.timeUs else timeUs
        val replaceSearch = binarySeekIssued && position == 0L && decodeUs == 0L
        binarySeekIssued = seekMap?.isSeekable == true && decodeUs > 0L
        super.seek(position, if (replaceSearch) FIRST_NONZERO_SEEK_US else decodeUs)
    }

    private companion object {
        const val FIRST_NONZERO_SEEK_US = 1L
    }
}

internal class BdavSeekMap(private val source: SeekMap) : ForwardingSeekMap(source) {

    override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
        val start = decodeStart(timeUs) ?: return source.getSeekPoints(timeUs)
        return SeekMap.SeekPoints(SeekPoint(timeUs, start.position))
    }

    fun decodeStart(timeUs: Long): SeekPoint? {
        if (!source.isSeekable || timeUs <= 0L || timeUs > source.durationUs) return null
        val position = source.getSeekPoints(timeUs).first.position
        val fromUs = if (timeUs <= RESTART_WINDOW_US) 0L else timeUs - PREROLL_US
        val start = source.getSeekPoints(fromUs).first
        val distance = position - start.position
        if (distance < 0L) return null
        if (distance <= M2TS_MAX_READ) return start
        val boundedUs = timeUs - (timeUs - fromUs) * M2TS_MAX_READ / distance
        return source.getSeekPoints(boundedUs).first.takeIf {
            it.timeUs in 0L until timeUs && position - it.position in 0L..M2TS_MAX_READ
        }
    }

    private companion object {
        const val PREROLL_US = 2_200_000L
        const val RESTART_WINDOW_US = 2_500_000L
    }
}
