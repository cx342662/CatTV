package com.github.avbox.osc.player.engine

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.TimestampAdjuster
import androidx.media3.common.util.UriUtil
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ts.TsPayloadReader
import kotlin.math.abs

internal class HlsVodClock private constructor(private val playlist: HlsMediaPlaylist) {
    private val firstUri = UriUtil.resolveToUri(playlist.baseUri, playlist.segments.first().url)

    @Volatile
    private var origin: HevcPesTime? = null

    fun peek(uri: Uri, input: ExtractorInput): HevcLeadingPictures? =
        if (origin == null && uri != firstUri) HevcLeadingPictures.peek(input) else null

    fun wrap(
        reader: TsPayloadReader,
        uri: Uri,
        adjuster: TimestampAdjuster,
        leading: HevcLeadingPictures? = null,
    ): TsPayloadReader {
        if (adjuster.isInitialized) return reader
        val startUs = if (uri == firstUri) {
            0L
        } else {
            if (origin == null && leading == null) return reader
            playlist.segments.singleOrNull { UriUtil.resolveToUri(playlist.baseUri, it.url) == uri }
                ?.relativeStartTimeUs ?: return reader
        }
        return object : TsPayloadReader by reader {
            private var first = true

            override fun consume(data: ParsableByteArray, flags: Int) {
                if (!first) return reader.consume(data, flags)
                first = false
                val times = if (!adjuster.isInitialized && flags and TsPayloadReader.FLAG_PAYLOAD_UNIT_START_INDICATOR != 0) {
                    HevcPesTime.read(data)
                } else null
                if (times != null && startUs > 0L) align(adjuster, times, startUs, leading)
                reader.consume(data, flags)
                if (startUs == 0L && times != null && adjuster.timestampOffsetUs == -times.dtsUs) {
                    origin = times
                }
            }
        }
    }

    private fun align(adjuster: TimestampAdjuster, times: HevcPesTime, startUs: Long, leading: HevcLeadingPictures?) {
        val first = origin
        val expectedDtsUs = if (first != null) {
            if (times.dtsUs <= first.dtsUs || abs(times.ptsUs - first.ptsUs - startUs) > PTS_TOLERANCE_US) return
            first.dtsUs + startUs
        } else {
            if (leading == null || times != leading.first) return
            leading.decodeStartUs
        }
        if (expectedDtsUs - times.dtsUs !in (PTS_TOLERANCE_US + 1)..MAX_REORDER_US) return
        adjuster.adjustSampleTimestamp(expectedDtsUs)
    }

    companion object {
        private const val PTS_TOLERANCE_US = 1_000L
        private const val MAX_REORDER_US = 250_000L

        fun create(playlist: HlsMediaPlaylist): HlsVodClock? {
            if (!playlist.hasEndTag || playlist.trailingParts.isNotEmpty() || playlist.segments.size < 2) return null
            if (playlist.playlistType == HlsMediaPlaylist.PLAYLIST_TYPE_EVENT &&
                (playlist.mediaSequence != 0L || playlist.hasDiscontinuitySequence || playlist.hasProgramDateTime)
            ) return null
            if (playlist.segments.any {
                    it.relativeDiscontinuitySequence != 0 || it.durationUs <= 0 || it.hasGapTag ||
                        it.initializationSegment != null || it.parts.isNotEmpty() || it.fullSegmentEncryptionKeyUri != null ||
                        it.drmInitData != null || it.byteRangeLength != C.LENGTH_UNSET.toLong() || it.byteRangeOffset != 0L
                }
            ) return null
            return HlsVodClock(playlist)
        }
    }
}
