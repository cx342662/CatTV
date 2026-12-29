package com.github.avbox.osc.player.engine

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.audio.AudioOffloadSupport
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink

/** Do not advertise compressed output in compatibility mode. Media3 still chooses the decoder. */
internal class PcmAudioSink(delegate: AudioSink, private val pcmOnly: () -> Boolean = { true }) : ForwardingAudioSink(delegate) {
    override fun supportsFormat(format: Format) = (!pcmOnly() || format.sampleMimeType == MimeTypes.AUDIO_RAW) &&
        super.supportsFormat(format)

    override fun getFormatSupport(format: Format): Int =
        if (!pcmOnly() || format.sampleMimeType == MimeTypes.AUDIO_RAW) super.getFormatSupport(format)
        else AudioSink.SINK_FORMAT_UNSUPPORTED

    override fun getFormatOffloadSupport(format: Format): AudioOffloadSupport =
        if (pcmOnly()) AudioOffloadSupport.DEFAULT_UNSUPPORTED else super.getFormatOffloadSupport(format)
}

/** Describes the actual Android AudioTrack input, never an inferred receiver format. */
internal object AudioOutput {
    fun selectTrack(builder: DefaultTrackSelector.Parameters.Builder, group: TrackGroup, index: Int) {
        // One audio override across both MediaCodec and FFmpeg, even after a route change.
        builder.setOverrideForType(TrackSelectionOverride(group, index))
    }

    fun describeMpv(read: (String) -> String?): String {
        fun value(key: String) = read(key)?.trim()?.takeUnless {
            it.isEmpty() || it == "-" || it == "no" || it.equals("unknown", true)
        }
        fun rate(prefix: String) = value("$prefix/samplerate")?.toIntOrNull()?.takeIf { it > 0 }?.let { "$it Hz" }
        val source = listOfNotNull(
            value("audio-codec-name"), value("audio-params/hr-channels"), rate("audio-params"),
        )
        val output = listOfNotNull(
            value("current-ao"), value("audio-out-params/format"),
            value("audio-out-params/hr-channels"), rate("audio-out-params"),
        )
        return listOfNotNull(
            output.takeIf { it.isNotEmpty() }?.joinToString(" · ", prefix = "输出 "),
            source.takeIf { it.isNotEmpty() }?.joinToString(" · ", prefix = "片源 "),
        ).joinToString(" · ").ifEmpty { "-" }
    }

    // Media3 creates separate config instances for initialization and asynchronous release.
    class Session {
        private val outputs = mutableListOf<AudioSink.AudioTrackConfig>()
        private var current: AudioSink.AudioTrackConfig? = null

        fun started(config: AudioSink.AudioTrackConfig): String {
            outputs.add(config)
            current = config
            return with(config) { describe(encoding, sampleRate, channelConfig, offload) }
        }

        fun released(config: AudioSink.AudioTrackConfig): String? {
            val index = outputs.indexOfFirst {
                it.encoding == config.encoding && it.sampleRate == config.sampleRate &&
                    it.channelConfig == config.channelConfig && it.offload == config.offload &&
                    it.tunneling == config.tunneling && it.bufferSize == config.bufferSize
            }
            if (index >= 0 && outputs.removeAt(index) === current) current = null
            return current?.run { describe(encoding, sampleRate, channelConfig, offload) }
        }

        fun clear() {
            outputs.clear()
            current = null
        }
    }

    fun describe(encoding: Int, rate: Int, mask: Int, offload: Boolean): String {
        val pcm = when (encoding) {
            C.ENCODING_PCM_8BIT -> "PCM 8-bit"
            C.ENCODING_PCM_16BIT, C.ENCODING_PCM_16BIT_BIG_ENDIAN -> "PCM 16-bit"
            C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> "PCM 24-bit"
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN -> "PCM 32-bit"
            C.ENCODING_PCM_FLOAT -> "PCM Float"
            else -> null
        }
        val codec = when (encoding) {
            C.ENCODING_AC3 -> "AC-3"
            C.ENCODING_E_AC3 -> "E-AC-3"
            C.ENCODING_E_AC3_JOC -> "E-AC-3 JOC"
            C.ENCODING_DTS -> "DTS"
            C.ENCODING_DTS_HD -> "DTS-HD"
            C.ENCODING_DTS_UHD_P2 -> "DTS-UHD"
            C.ENCODING_DOLBY_TRUEHD -> "TrueHD"
            C.ENCODING_OPUS -> "Opus"
            C.ENCODING_MP3 -> "MP3"
            C.ENCODING_AAC_LC -> "AAC-LC"
            else -> null
        }
        return buildString {
            append(pcm ?: when {
                codec == null -> "编码 " + encoding
                offload -> "$codec 硬件卸载"
                else -> "$codec 编码输出"
            })
            // A bitstream carrier channel mask does not describe its encoded channel layout.
            if (pcm != null && mask > 1) append(" · " + Integer.bitCount(mask) + "ch")
            if (rate > 0) append(" · " + rate + " Hz")
        }
    }
}
