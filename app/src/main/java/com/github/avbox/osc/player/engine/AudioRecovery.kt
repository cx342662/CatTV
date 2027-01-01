package com.github.avbox.osc.player.engine

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererCapabilities

internal fun alternateAudioRank(selected: Format, candidate: Format): Int? {
    if (candidate.drmInitData != null || candidate.cryptoType != C.CRYPTO_TYPE_NONE) return null
    val roles = C.ROLE_FLAG_COMMENTARY or C.ROLE_FLAG_DESCRIBES_VIDEO or C.ROLE_FLAG_SUPPLEMENTARY
    if ((candidate.roleFlags and roles) != (selected.roleFlags and roles)) return null
    fun language(format: Format) = format.language?.substringBefore('-')?.lowercase()?.takeUnless {
        it.isBlank() || it == "und"
    }
    val from = language(selected)
    val to = language(candidate)
    val languageCost = when {
        from == to -> 0
        to == null || from == null -> 10
        else -> return null
    }
    val stereo = candidate.channelCount in 1..2
    val cost = when {
        candidate.sampleMimeType == MimeTypes.AUDIO_AAC && stereo -> 0
        candidate.sampleMimeType == MimeTypes.AUDIO_AAC -> 1
        stereo -> 2
        candidate.sampleMimeType != selected.sampleMimeType -> 3
        else -> 4
    }
    return languageCost + cost
}

internal class AudioRecovery {
    enum class Step { PCM, FFMPEG }

    @Volatile var forcePcm = false
        private set
    @Volatile private var extensionMime: String? = null
    private var triedPcm = false
    private var triedExtension = false

    fun reset() {
        extensionMime = null
        forcePcm = false
        triedPcm = false
        triedExtension = false
    }

    fun next(
        format: Format?,
        outputFailure: Boolean,
        pcmOnly: Boolean,
        decoder: String?,
        extensionSupports: (Format) -> Boolean,
    ): Step? {
        val mime = format?.sampleMimeType
        val canTryPcm = !pcmOnly && !triedPcm
        if (decoder?.startsWith("ffmpeg", true) == true) triedExtension = true
        if (!triedExtension && (!outputFailure || !canTryPcm) && format != null &&
            format.drmInitData == null && format.cryptoType == C.CRYPTO_TYPE_NONE &&
            mime != null && MimeTypes.isAudio(mime) && mime != MimeTypes.AUDIO_RAW && extensionSupports(format)
        ) {
            triedExtension = true
            forcePcm = true
            extensionMime = mime
            return Step.FFMPEG
        }
        if (!canTryPcm) return null
        triedPcm = true
        forcePcm = true
        extensionMime = null
        return Step.PCM
    }

    fun routeToExtension(format: Format, supports: () -> Boolean): Boolean =
        extensionMime?.let { mime ->
            mime == format.sampleMimeType && format.drmInitData == null && format.cryptoType == C.CRYPTO_TYPE_NONE && supports()
        } == true

    // Do not try an over-limit hardware path first when an installed audio
    // renderer explicitly supports the clear multi-channel stream.
    internal fun preferExtension(format: Format, primarySupport: Int, supported: () -> Boolean): Boolean {
        if (format.drmInitData != null || format.cryptoType != C.CRYPTO_TYPE_NONE) return false
        if (extensionMime == format.sampleMimeType && extensionMime != null) return supported()
        return primarySupport == C.FORMAT_EXCEEDS_CAPABILITIES && format.channelCount > 2 &&
            format.sampleMimeType?.let { MimeTypes.isAudio(it) && it != MimeTypes.AUDIO_RAW } == true && supported()
    }

    fun withFallback(primary: Renderer, extension: Renderer): Renderer = object : ForwardingRenderer(primary) {
        private val original = primary.capabilities
        private val routed = object : RendererCapabilities by original {
            override fun supportsFormat(format: Format): Int {
                val primarySupport = original.supportsFormat(format)
                val useExtension = preferExtension(format, RendererCapabilities.getFormatSupport(primarySupport)) {
                    RendererCapabilities.getFormatSupport(extension.capabilities.supportsFormat(format)) == C.FORMAT_HANDLED
                }
                return if (useExtension) RendererCapabilities.create(C.FORMAT_UNSUPPORTED_SUBTYPE)
                else primarySupport
            }
        }
        override fun getCapabilities(): RendererCapabilities = routed
    }
}
