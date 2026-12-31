package com.github.avbox.osc.player.engine

import android.net.Uri
import com.github.avbox.osc.player.usecase.M3u8
import androidx.media3.common.C
import androidx.media3.common.FileTypes
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.TimestampAdjuster
import androidx.media3.common.util.UriUtil
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.hls.BundledHlsMediaChunkExtractor
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsDataSourceFactory
import androidx.media3.exoplayer.hls.HlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaChunkExtractor
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.hls.playlist.DefaultHlsPlaylistParserFactory
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParserFactory
import androidx.media3.exoplayer.upstream.ParsingLoadable
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleParser
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.extractor.ts.PesReader
import androidx.media3.extractor.ts.TsExtractor
import androidx.media3.extractor.ts.TsPayloadReader
import java.io.EOFException

internal fun hlsFactory(factory: DataSource.Factory, filterHls: Boolean = false): HlsMediaSource.Factory {
    val end = HlsEndList(filterHls)
    return HlsMediaSource.Factory(HlsDataSourceFactory { type ->
        val upstream = factory.createDataSource()
        if (type == C.DATA_TYPE_MEDIA) end.track(upstream) else upstream
    }).setPlaylistParserFactory(end).setExtractorFactory(HlsTsExtractorFactory(end))
}

internal class HlsEndList(private val filterHls: Boolean = false) : HlsPlaylistParserFactory {
    private val parsers = DefaultHlsPlaylistParserFactory()
    private val finalSegments = mutableMapOf<String, Uri>()
    private val loaderEnd = ThreadLocal<Pair<Uri, Long>>()
    @Volatile
    var vodClock: HlsVodClock? = null
        private set

    override fun createPlaylistParser() = observe(parsers.createPlaylistParser()) { true }

    override fun createPlaylistParser(master: HlsMultivariantPlaylist, previous: HlsMediaPlaylist?): ParsingLoadable.Parser<HlsPlaylist> {
        val variant = master.variants.singleOrNull()?.url
        val initial = previous == null && variant != null && master.mediaPlaylistUrls.singleOrNull() == variant
        return observe(parsers.createPlaylistParser(master, previous)) { uri -> initial && uri == variant }
    }

    private fun observe(parser: ParsingLoadable.Parser<HlsPlaylist>, standalone: (Uri) -> Boolean) =
        ParsingLoadable.Parser<HlsPlaylist> { uri, input ->
            val result = if (filterHls && standalone(uri)) parseVod(parser, uri, input) else parser.parse(uri, input)
            vodClock = if (result is HlsMediaPlaylist && standalone(uri)) HlsVodClock.create(result) else null
            if (result is HlsMediaPlaylist) update(result)
            if (result is HlsMultivariantPlaylist) result.probeUndeclaredAudio() else result
        }

    private fun HlsMultivariantPlaylist.probeUndeclaredAudio(): HlsMultivariantPlaylist {
        if (muxedAudioFormat?.sampleMimeType != null) return this
        val declared = audios.map { it.groupId }.toSet()
        fun needsProbe(variant: HlsMultivariantPlaylist.Variant): Boolean {
            val codecs = variant.format.codecs ?: return false
            return variant.format.roleFlags and C.ROLE_FLAG_TRICK_PLAY == 0 &&
                variant.audioGroupId !in declared &&
                MimeTypes.getAudioMediaMimeType(codecs) == null &&
                MimeTypes.getVideoMediaMimeType(codecs) != null
        }
        if (variants.none(::needsProbe)) return this
        val probe = variants.map {
            if (needsProbe(it)) it.copyWithFormat(it.format.buildUpon().setCodecs(null).build()) else it
        }
        return HlsMultivariantPlaylist(
            baseUri, tags, probe, videos, audios, subtitles, closedCaptions, muxedAudioFormat, muxedCaptionFormats,
            hasIndependentSegments, variableDefinitions, sessionKeyDrmInitData, contentSteeringInfo,
        )
    }

    private fun parseVod(parser: ParsingLoadable.Parser<HlsPlaylist>, uri: Uri, input: java.io.InputStream): HlsPlaylist {
        val stream = input.buffered()
        val limit = 2_000_000
        stream.mark(limit + 1)
        val buffer = ByteArray(8192)
        val bytes = java.io.ByteArrayOutputStream()
        while (bytes.size() <= limit) {
            val count = stream.read(buffer, 0, minOf(buffer.size, limit + 1 - bytes.size()))
            if (count < 0) break
            bytes.write(buffer, 0, count)
        }
        stream.reset()
        if (bytes.size() > limit) return parser.parse(uri, stream)
        val filtered = try {
            val content = bytes.toString("UTF-8")
            if (!content.contains("#EXT-X-ENDLIST") || content.contains("#EXT-X-DEFINE:")) null
            else M3u8.filteredPlaylist(uri.toString(), content)?.first?.let {
                parser.parse(uri, it.byteInputStream()) as? HlsMediaPlaylist
            }
        } catch (_: Exception) {
            null
        }
        return filtered?.takeIf { it.hasEndTag && it.segments.isNotEmpty() } ?: parser.parse(uri, stream)
    }

    @Synchronized
    private fun update(playlist: HlsMediaPlaylist) {
        val base = playlist.baseUri
        finalSegments.remove(base)
        if (!playlist.hasEndTag || playlist.trailingParts.isNotEmpty()) return
        val segments = playlist.segments
        val last = segments.lastOrNull() ?: return
        if (last.durationUs <= 0 || last.hasGapTag || last.initializationSegment != null || last.parts.isNotEmpty() ||
            last.fullSegmentEncryptionKeyUri != null || last.drmInitData != null ||
            last.byteRangeLength != C.LENGTH_UNSET.toLong() || last.byteRangeOffset != 0L
        ) return
        val uri = UriUtil.resolveToUri(base, last.url)
        for (i in 0 until segments.lastIndex) {
            if (UriUtil.resolveToUri(base, segments[i].url) == uri) return
        }
        finalSegments[base] = uri
    }

    @Synchronized
    private fun isLast(uri: Uri) = uri in finalSegments.values

    fun track(upstream: DataSource): DataSource = object : DataSource by upstream {
        override fun open(dataSpec: DataSpec): Long {
            loaderEnd.remove()
            val length = upstream.open(dataSpec)
            val end = dataSpec.position + length
            if (dataSpec.length == C.LENGTH_UNSET.toLong() && length > 0 && end > 0 &&
                end % TsExtractor.TS_PACKET_SIZE == 0L && isLast(dataSpec.uri)
            ) loaderEnd.set(dataSpec.uri to end)
            return length
        }

        override fun close() {
            loaderEnd.remove()
            upstream.close()
        }
    }

    fun reached(position: Long): Boolean {
        val (uri, end) = loaderEnd.get() ?: return false
        loaderEnd.remove()
        return position == end && isLast(uri)
    }
}

internal class HlsTsExtractorFactory(
    private val end: HlsEndList,
    private val fallback: DefaultHlsExtractorFactory = DefaultHlsExtractorFactory(),
) : HlsExtractorFactory {
    private var subtitles: SubtitleParser.Factory = DefaultSubtitleParserFactory()
    private var parseSubtitles = false

    override fun setSubtitleParserFactory(subtitleParserFactory: SubtitleParser.Factory) = apply {
        subtitles = subtitleParserFactory
        fallback.setSubtitleParserFactory(subtitleParserFactory)
    }

    override fun experimentalParseSubtitlesDuringExtraction(parse: Boolean) = apply {
        parseSubtitles = parse
        fallback.experimentalParseSubtitlesDuringExtraction(parse)
    }

    // The Java interface default returns the input format. The HLS track group must
    // instead advertise the same parsed cues that the extractor puts in the queue.
    override fun getOutputTextFormat(format: Format): Format = fallback.getOutputTextFormat(format)

    override fun createExtractor(
        uri: Uri,
        format: Format,
        muxedCaptionFormats: List<Format>?,
        timestampAdjuster: TimestampAdjuster,
        responseHeaders: Map<String, List<String>>,
        sniffingExtractorInput: ExtractorInput,
        playerId: PlayerId,
    ): HlsMediaChunkExtractor {
        fun defaultExtractor() = fallback.createExtractor(
            uri, format, muxedCaptionFormats, timestampAdjuster, responseHeaders, sniffingExtractorInput, playerId,
        )
        if (FileTypes.inferFileTypeFromUri(uri) != FileTypes.TS &&
            FileTypes.inferFileTypeFromResponseHeaders(responseHeaders) != FileTypes.TS
        ) return defaultExtractor()
        var flags = DefaultTsPayloadReaderFactory.FLAG_IGNORE_SPLICE_INFO_STREAM
        if (muxedCaptionFormats != null) flags = flags or DefaultTsPayloadReaderFactory.FLAG_OVERRIDE_CAPTION_DESCRIPTORS
        val codecs = format.codecs
        if (!codecs.isNullOrEmpty()) {
            if (!MimeTypes.containsCodecsCorrespondingToMimeType(codecs, MimeTypes.VIDEO_H264)) {
                if (!MimeTypes.containsCodecsCorrespondingToMimeType(codecs, MimeTypes.VIDEO_H265)) return defaultExtractor()
                flags = flags or DefaultTsPayloadReaderFactory.FLAG_IGNORE_H264_STREAM
            }
            if (!MimeTypes.containsCodecsCorrespondingToMimeType(codecs, MimeTypes.AUDIO_AAC)) {
                flags = flags or DefaultTsPayloadReaderFactory.FLAG_IGNORE_AAC_STREAM
            }
        }
        val captions = muxedCaptionFormats ?: listOf(Format.Builder().setSampleMimeType(MimeTypes.APPLICATION_CEA608).build())
        val readers = VideoReaders(DefaultTsPayloadReaderFactory(flags, captions), end.vodClock, uri, timestampAdjuster)
        val ts = TsExtractor(
            TsExtractor.MODE_HLS,
            if (parseSubtitles) 0 else TsExtractor.FLAG_EMIT_RAW_SUBTITLE_DATA,
            if (parseSubtitles) subtitles else SubtitleParser.Factory.UNSUPPORTED,
            timestampAdjuster, readers, TsExtractor.DEFAULT_TIMESTAMP_SEARCH_BYTES,
        )
        val matches = try {
            sniffingExtractorInput.resetPeekPosition()
            ts.sniff(sniffingExtractorInput)
        } catch (_: EOFException) {
            false
        } finally {
            sniffingExtractorInput.resetPeekPosition()
        }
        if (!matches) return defaultExtractor()
        if (codecs.isNullOrEmpty() || MimeTypes.containsCodecsCorrespondingToMimeType(codecs, MimeTypes.VIDEO_H265)) {
            readers.peekLeadingPictures(sniffingExtractorInput)
        }
        val chunk = BundledHlsMediaChunkExtractor(ts, format, timestampAdjuster)
        return object : HlsMediaChunkExtractor by chunk {
            override fun read(input: ExtractorInput): Boolean {
                val more = chunk.read(input)
                if (!more) readers.finish(end.reached(input.position))
                return more
            }
        }
    }
}

private class VideoReaders(
    private val factory: TsPayloadReader.Factory,
    private val vodClock: HlsVodClock?,
    private val uri: Uri,
    private val adjuster: TimestampAdjuster,
) : TsPayloadReader.Factory by factory {
    private val video = mutableListOf<PesReader>()
    private var wrappedHevc: PesReader? = null
    private var leading: HevcLeadingPictures? = null

    fun peekLeadingPictures(input: ExtractorInput) {
        if (!adjuster.isInitialized) leading = vodClock?.peek(uri, input)
    }

    override fun createPayloadReader(streamType: Int, esInfo: TsPayloadReader.EsInfo): TsPayloadReader? {
        val reader = factory.createPayloadReader(streamType, esInfo)
        if (reader is PesReader && (streamType == TsExtractor.TS_STREAM_TYPE_H264 || streamType == TsExtractor.TS_STREAM_TYPE_H265)) {
            video.add(reader)
            if (streamType == TsExtractor.TS_STREAM_TYPE_H265 && vodClock != null) {
                val aligned = vodClock.wrap(reader, uri, adjuster, leading)
                if (aligned !== reader) wrappedHevc = reader
                return aligned
            }
        }
        return reader
    }

    fun finish(last: Boolean) {
        wrappedHevc?.let { reader ->
            if (reader.canConsumeSynthesizedEmptyPusi(true)) {
                reader.consume(ParsableByteArray(), TsPayloadReader.FLAG_PAYLOAD_UNIT_START_INDICATOR)
            }
        }
        if (!last) return
        for (reader in video) {
            if (reader.canConsumeSynthesizedEmptyPusi(false) && !reader.canConsumeSynthesizedEmptyPusi(true)) {
                reader.consume(ParsableByteArray(), TsPayloadReader.FLAG_PAYLOAD_UNIT_START_INDICATOR)
            }
        }
    }
}
