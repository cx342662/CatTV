package com.github.avbox.osc.player.engine.iso

import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class IsoSliceHarnessTest {

    @Test
    fun realSlice_producesTracksAndSamples() {
        val path = System.getenv("ISO_SLICE")
        assumeTrue("ISO_SLICE not set", !path.isNullOrEmpty())
        ParsableByteArray.setShouldEnforceLimitOnLegacyMethods(false)
        val slice = File(requireNotNull(path)).readBytes()
        val report = StringBuilder()
        val output = RecordingOutput(report)
        val extractor = IsoExtractorsFactory(BdTsPayloadReaderFactory(lpcmEnabled = { true }))
            .createExtractors()[0]
        extractor.init(output)

        val logicalLength = slice.size / 192L * 188L
        fun readPass() {
            var input = DefaultExtractorInput(SliceReader(slice), 0, logicalLength)
            val holder = PositionHolder()
            var seeks = 0
            repeat(MAX_READS) { step ->
                when (extractor.read(input, holder)) {
                    Extractor.RESULT_END_OF_INPUT -> {
                        report.appendLine("reads=${step + 1} seeks=$seeks logical=$logicalLength")
                        return
                    }
                    Extractor.RESULT_SEEK -> {
                        check(++seeks <= MAX_SEEKS)
                        check(holder.position in 0L..logicalLength)
                        input = DefaultExtractorInput(SliceReader(slice, holder.position), holder.position, logicalLength)
                    }
                }
            }
            error("Read budget exhausted")
        }

        try {
            report.appendLine("First pass")
            readPass()
            output.dump(report)
            val active = output.tracks.filter { it.bytes > 0 }
            check(active.any { it.type == C.TRACK_TYPE_VIDEO && it.keyFrames > 0 })
            check(active.any { it.type == C.TRACK_TYPE_AUDIO && it.count > 0 })
            val first = active.associate { it.id to it.summary() }
            output.tracks.forEach { it.resetSamples() }
            extractor.seek(0, 0)
            report.appendLine("Replay from start")
            readPass()
            output.dump(report)
            check(first == output.tracks.filter { it.bytes > 0 }.associate { it.id to it.summary() }) {
                "Track samples changed on replay\n$report"
            }
        } finally {
            extractor.release()
        }
        File(System.getProperty("java.io.tmpdir"), "iso-harness-report.txt").writeText(report.toString())
    }

    @Test fun localContainersProduceMediaSamples() {
        val directory = System.getenv("CATTV_PROBES")
        val samples = System.getenv("CATTV_SAMPLES")
        assumeTrue(directory != null && samples != null)
        val files = mapOf(
            "720.mp4" to "video/avc", "1080.mp4" to "video/hevc", "av1.mp4" to "video/av01",
            "uhd60-hdr10.mp4" to "video/hevc", "hlg.mp4" to "video/hevc", "vp9.webm" to "video/x-vnd.on2.vp9",
            "mpeg2.mkv" to "video/mpeg2", "mpeg4.mp4" to "video/mp4v-es",
            "CatTV-1080p-7audio.mkv" to "video/avc", "CatTV-4K.mkv" to "video/hevc",
        )
        val report = StringBuilder()
        for ((name, mime) in files) {
            val file = File(if (name.startsWith("CatTV-")) samples else directory, name)
            val output = RecordingOutput(StringBuilder())
            val holder = PositionHolder()
            java.io.RandomAccessFile(file, "r").use { stream ->
                fun inputAt(pos: Long): DefaultExtractorInput {
                    stream.seek(pos)
                    return DefaultExtractorInput(DataReader { data, off, size -> stream.read(data, off, size) }, pos, stream.length())
                }
                val candidates = com.github.avbox.osc.player.engine.DiagnosticExtractorsFactory()
                    .createExtractors(android.net.Uri.fromFile(file), emptyMap())
                val chosen = candidates.firstOrNull { it.sniff(inputAt(0)) } ?: error("no extractor for $name")
                chosen.init(output)
                try {
                    var input = inputAt(0)
                    var remaining = 100000
                    while (--remaining > 0) {
                        when (chosen.read(input, holder)) {
                            Extractor.RESULT_END_OF_INPUT -> break
                            Extractor.RESULT_SEEK -> input = inputAt(holder.position)
                        }
                    }
                    check(remaining > 0) { "read budget exhausted for $name" }
                } finally {
                    chosen.release()
                }
            }
            val tracks = output.tracks.filter { it.count > 0 && it.bytes > 0 }
            val types = tracks.map { it.format?.sampleMimeType }
            val video = requireNotNull(tracks.firstOrNull { it.format?.sampleMimeType == mime }?.format) { "$name $types" }
            if (name == "CatTV-1080p-7audio.mkv") {
                check(types.containsAll(listOf("audio/mp4a-latm", "audio/ac3", "audio/eac3", "audio/vnd.dts",
                    "audio/true-hd", "audio/flac", "audio/opus"))) { "$name $types" }
            }
            if (name == "hlg.mp4") check(video.colorInfo?.colorTransfer == C.COLOR_TRANSFER_HLG)
            if (name == "uhd60-hdr10.mp4") {
                check(video.width == 3840 && video.height == 2160 && video.colorInfo?.colorTransfer == C.COLOR_TRANSFER_ST2084)
            }
            report.appendLine("$name ${video.width}x${video.height} ${video.frameRate}fps types=$types samples=${tracks.map { it.count }} color=${video.colorInfo}")
        }
        File(directory, "probe-results.txt").writeText(report.toString())
    }

    private class SliceReader(private val bytes: ByteArray, start: Long = 0) : DataReader {

        private var position = start
        private val length = bytes.size / 192L * 188L

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (position >= this.length) return C.RESULT_END_OF_INPUT
            var read = 0
            val target = minOf(length.toLong(), this.length - position).toInt()
            while (read < target) {
                val absolute = position + read
                val packet = absolute / 188L * 192L
                val inPacket = (absolute % 188L).toInt()
                val chunk = minOf(188 - inPacket, target - read)
                val raw = (packet + M2TS_ATS_SIZE + inPacket).toInt()
                if (raw + chunk > bytes.size) break
                System.arraycopy(bytes, raw, buffer, offset + read, chunk)
                read += chunk
            }
            position += read
            return if (read == 0) C.RESULT_END_OF_INPUT else read
        }
    }

    private class RecordingOutput(private val report: StringBuilder) : ExtractorOutput {

        val tracks = mutableListOf<RecordingTrack>()

        override fun track(id: Int, type: Int): TrackOutput = RecordingTrack(id, type).also {
            tracks.add(it)
            report.appendLine("track id=$id type=$type")
        }

        override fun endTracks() {
            report.appendLine("endTracks")
        }

        override fun seekMap(seekMap: SeekMap) {
            report.appendLine("seekMap durationUs=${seekMap.durationUs} seekable=${seekMap.isSeekable}")
        }

        fun dump(report: StringBuilder) {
            for (track in tracks) {
                report.appendLine(
                    "track#${track.id} type=${track.type} format=${track.format?.let { describe(it) }} " +
                        "samples=${track.count} bytes=${track.bytes}",
                )
                report.appendLine("  firstPts=${track.firstPtsUs} lastPts=${track.lastPtsUs}")
                report.appendLine("  keyFrames=${track.keyFrames} firstKeyPts=${track.firstKeyPtsUs}")
                if (track.nonMonotonic > 0) report.appendLine("  NON_MONOTONIC=${track.nonMonotonic}")
                if (track.sizes.isNotEmpty()) {
                    report.appendLine(
                        "  size min=${track.sizes.min()} max=${track.sizes.max()} " +
                            "distinct=${track.sizes.toSet().take(6)}",
                    )
                }
                if (track.deltas.isNotEmpty()) {
                    report.appendLine(
                        "  deltaUs min=${track.deltas.min()} max=${track.deltas.max()} " +
                            "distinct=${track.deltas.toSet().take(6)}",
                    )
                }
            }
        }

        private fun describe(format: Format): String =
            "${format.sampleMimeType} ${format.sampleRate}Hz ch=${format.channelCount} " +
                "pcm=${format.pcmEncoding} bitrate=${format.averageBitrate}"
    }

    private class RecordingTrack(val id: Int, val type: Int) : TrackOutput {

        var format: Format? = null
            private set
        var count = 0
            private set
        var bytes = 0L
            private set
        var firstPtsUs = C.TIME_UNSET
            private set
        var lastPtsUs = C.TIME_UNSET
            private set
        var nonMonotonic = 0
            private set
        var keyFrames = 0
            private set
        var firstKeyPtsUs = C.TIME_UNSET
            private set
        val sizes = mutableListOf<Int>()
        val deltas = mutableListOf<Long>()

        fun summary() = listOf(count.toLong(), bytes, firstPtsUs, lastPtsUs, keyFrames.toLong(), firstKeyPtsUs)

        fun resetSamples() {
            count = 0
            bytes = 0L
            firstPtsUs = C.TIME_UNSET
            lastPtsUs = C.TIME_UNSET
            nonMonotonic = 0
            keyFrames = 0
            firstKeyPtsUs = C.TIME_UNSET
            sizes.clear()
            deltas.clear()
        }

        override fun format(format: Format) {
            this.format = format
        }

        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            data.skipBytes(length)
        }

        private val scratch = ByteArray(8192)

        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
            val n = input.read(scratch, 0, minOf(length, scratch.size))
            if (n == C.RESULT_END_OF_INPUT && !allowEndOfInput) throw java.io.EOFException()
            return n
        }

        override fun sampleMetadata(
            timeUs: Long,
            flags: Int,
            size: Int,
            offset: Int,
            cryptoData: TrackOutput.CryptoData?,
        ) {
            count++
            bytes += size
            if (flags and C.BUFFER_FLAG_KEY_FRAME != 0) {
                keyFrames++
                if (firstKeyPtsUs == C.TIME_UNSET) firstKeyPtsUs = timeUs
            }
            if (sizes.size < MAX_RECORDED) sizes.add(size)
            if (firstPtsUs == C.TIME_UNSET) {
                firstPtsUs = timeUs
            } else {
                val delta = timeUs - lastPtsUs
                if (delta <= 0) nonMonotonic++
                if (deltas.size < MAX_RECORDED) deltas.add(delta)
            }
            lastPtsUs = timeUs
        }
    }

    private companion object {
        const val MAX_READS = 60000
        const val MAX_SEEKS = 4
        const val MAX_RECORDED = 400
    }
}
