package com.github.avbox.osc.player.engine

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.RendererConfiguration
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.source.SampleStream

internal class DolbyVisionRenderer(renderer: Renderer, private val compatibility: DolbyVisionCompatibility, private val baseActive:(Boolean)->Unit = {}, private val converted: (Boolean) -> Unit = {}) : ForwardingRenderer(renderer) {
    private var source: SampleStream? = null
    private val adaptedCapabilities = object : RendererCapabilities by renderer.capabilities {
        override fun supportsFormat(format: Format): Int = renderer.capabilities.supportsFormat(compatibility.adaptedFormat(format) ?: format)
    }

    override fun getCapabilities(): RendererCapabilities = adaptedCapabilities

    override fun enable(configuration: RendererConfiguration, formats: Array<Format>, stream: SampleStream, positionUs: Long,
        joining: Boolean, mayRenderStartOfStream: Boolean, startPositionUs: Long, offsetUs: Long, mediaPeriodId: MediaPeriodId) {
        converted(false)
        source = stream
        super.enable(configuration, adapt(formats), AdaptedStream(stream, formats.firstOrNull()), positionUs,
            joining, mayRenderStartOfStream, startPositionUs, offsetUs, mediaPeriodId)
    }

    override fun replaceStream(formats: Array<Format>, stream: SampleStream, startPositionUs: Long, offsetUs: Long, mediaPeriodId: MediaPeriodId) {
        converted(false)
        source = stream
        super.replaceStream(adapt(formats), AdaptedStream(stream, formats.firstOrNull()), startPositionUs, offsetUs, mediaPeriodId)
    }

    override fun getStream(): SampleStream? = source

    override fun disable() {
        try { super.disable() } finally { source = null; converted(false); baseActive(false) }
    }

    private fun adapt(formats: Array<Format>): Array<Format> = formats.map { compatibility.adaptedFormat(it) ?: it }.toTypedArray()

    private inner class AdaptedStream(private val delegate: SampleStream, initialFormat: Format?) : SampleStream by delegate {
        private var scratch = ByteArray(0)
        private var baseOnly = initialFormat?.let { compatibility.adaptedFormat(it)?.sampleMimeType == androidx.media3.common.MimeTypes.VIDEO_H265 } ?: false
        private var convert = initialFormat?.let { compatibility.adaptedFormat(it) != null } ?: false

        override fun readData(holder: FormatHolder, buffer: DecoderInputBuffer, readFlags: Int): Int {
            val result = delegate.readData(holder, buffer, readFlags)
            if (result == C.RESULT_FORMAT_READ) {
                val format = holder.format ?: return result
                val adapted = compatibility.adaptedFormat(format)
                converted(false)
                baseOnly = adapted?.sampleMimeType == androidx.media3.common.MimeTypes.VIDEO_H265
                baseActive(baseOnly)
                convert = adapted != null
                if (adapted != null) holder.format = adapted
            } else if (result == C.RESULT_BUFFER_READ && convert && !buffer.isEndOfStream &&
                readFlags and SampleStream.FLAG_OMIT_SAMPLE_DATA == 0) {
                if (buffer.isEncrypted) throw DolbyVisionSampleException("Encrypted Dolby Vision sample cannot be converted")
                val data = buffer.data ?: return result
                val sampleSize = data.position()
                if (sampleSize == 0) return result
                if (sampleSize > 32 * 1024 * 1024) throw DolbyVisionSampleException("Dolby Vision sample exceeds conversion limit")
                if (baseOnly) {
                    val bytes = if (sampleSize > 4 * 1024 * 1024) ByteArray(sampleSize) else {
                        if (scratch.size < sampleSize) scratch = ByteArray(Integer.highestOneBit(sampleSize - 1).coerceAtLeast(1) * 2)
                        scratch
                    }
                    data.flip()
                    data.get(bytes, 0, sampleSize)
                    val length = DolbyVisionAccessUnit.retainBase(bytes, sampleSize)
                    if (length < 0) throw DolbyVisionSampleException("Invalid HEVC access unit")
                    data.clear()
                    data.put(bytes, 0, length)
                    if (readFlags and SampleStream.FLAG_PEEK == 0) baseActive(true)
                    return result
                }
                val input = ByteArray(sampleSize)
                data.duplicate().apply { flip() }.get(input)
                val output = try {
                    DolbyVisionAccessUnit.convertProfile7(input) {
                        DolbyVisionRpu.convertProfile7(it, 0, it.size)
                    }
                } catch (error: LinkageError) {
                    throw DolbyVisionSampleException("Dolby Vision native conversion unavailable", error)
                } ?: throw DolbyVisionSampleException("Dolby Vision Profile 7 sample conversion failed")
                if (readFlags and SampleStream.FLAG_PEEK == 0) {
                    if (!input.contentEquals(output)) converted(true)
                }
                buffer.ensureSpaceForWrite(maxOf(0, output.size - sampleSize))
                requireNotNull(buffer.data).apply { position(0); put(output) }
            }
            return result
        }
    }
}
