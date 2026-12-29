package com.github.avbox.osc.player.engine

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererCapabilities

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

    fun withFallback(primary: Renderer, extension: Renderer): Renderer = object : ForwardingRenderer(primary) {
        private val original = primary.capabilities
        private val routed = object : RendererCapabilities by original {
            override fun supportsFormat(format: Format): Int {
                val useExtension = routeToExtension(format) {
                    RendererCapabilities.getFormatSupport(extension.capabilities.supportsFormat(format)) == C.FORMAT_HANDLED
                }
                return if (useExtension) RendererCapabilities.create(C.FORMAT_UNSUPPORTED_SUBTYPE)
                else original.supportsFormat(format)
            }
        }
        override fun getCapabilities(): RendererCapabilities = routed
    }
}
