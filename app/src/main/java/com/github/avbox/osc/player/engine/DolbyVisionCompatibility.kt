package com.github.avbox.osc.player.engine

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.CodecSpecificDataUtil
import androidx.media3.container.NalUnitUtil
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import com.github.avbox.osc.util.AppLog

internal class DolbyVisionCompatibility(
    private val context: Context,
    private val nativeSupport: ((Format) -> Boolean)? = null,
    private val hevcSupport: ((Format) -> Boolean)? = null,
) {
    private val plans = LinkedHashMap<Format, Format?>()
    @Volatile private var retryBase = false
    private var cachedRetry = false

    fun useBaseOnRetry(enabled: Boolean) {
        retryBase = enabled
    }

    fun adaptedFormat(format: Format): Format? = synchronized(plans) {
        val retry = retryBase
        if (cachedRetry != retry) {
            plans.clear()
            cachedRetry = retry
        }
        if (plans.containsKey(format)) return@synchronized plans[format]
        val result = resolve(format, retry)
        if (plans.size >= 32) plans.clear()
        plans[format] = result
        result
    }

    private fun resolve(format: Format, retry: Boolean): Format? {
        if (format.sampleMimeType != MimeTypes.VIDEO_DOLBY_VISION || format.drmInitData != null ||
            format.cryptoType != C.CRYPTO_TYPE_NONE) return null
        val codecParts = format.codecs?.split(',')?.map { it.trim().lowercase() }
            ?.singleOrNull { it.startsWith("dvhe.") || it.startsWith("dvh1.") }?.split('.') ?: return null
        if (codecParts.size != 3 || codecParts[0] !in setOf("dvhe", "dvh1") || codecParts[1].toIntOrNull() != 7) return null
        val level = codecParts[2].toIntOrNull()?.takeIf { it in 1..13 } ?: return null
        if (!retry && supportsNative(format)) return null
        val initialization = format.initializationData
        val recordIndex = initialization.indexOfLast {
            it.size == 24 && it[0] == 1.toByte() && ((it[2].toInt() and 0xfe) shr 1) == 7
        }
        // MatroskaExtractor can report dvhe.07 but expose just the hvcC parameter
        // sets as initializationData. The separate Dolby configuration is optional.
        if (recordIndex < 0) {
            if (format.containerMimeType != MimeTypes.VIDEO_MATROSKA) return null
            val base = matroskaBase(format) ?: return null
            // Let the renderer report resolution/rate limits to track selection.
            // A 60 Hz stream may exceed a rated level even on a Main10 decoder.
            return base.takeIf { supportsHevc(it, checkPerformance = false) }
        }
        val record = CodecSpecificDataUtil.buildDolbyVisionInitializationData(8, level)
        record[4] = ((record[4].toInt() and 0x0f) or 0x10).toByte()
        val adapted = format.buildUpon()
            .setCodecs("${codecParts[0]}.08.${codecParts[2]}")
            .setInitializationData(initialization.mapIndexed { index, bytes -> if (index == recordIndex) record else bytes })
            .build()
        if (retry || !DolbyVisionRpu.available || !supportsNative(adapted)) {
            // Only use the HDR10 base layer when this stream actually carries one.
            val recordFlags = initialization[recordIndex][3].toInt()
            if (recordFlags and 1 == 0 || initialization.size <= 1) return null
            val base = format.buildUpon().setSampleMimeType(MimeTypes.VIDEO_H265)
                .setCodecs(null).setInitializationData(initialization.filterIndexed { i,_ -> i != recordIndex }).build()
            return base.takeIf { supportsHevc(it, checkPerformance = true) }
        }
        AppLog.i("echo-dovi-plan: profile=7 target=8.1 size=${format.width}x${format.height} level=$level")
        return adapted
    }

    private fun matroskaBase(format: Format): Format? {
        val params = ArrayList<ByteArray>()
        var codec: String? = null
        var types = 0
        for (data in format.initializationData) {
            if (data.size !in 6..1_048_576) return null
            for (nal in CodecSpecificDataUtil.splitNalUnits(data) ?: return null) {
                if (nal.size <= 6) return null
                val type = (nal[4].toInt() and 0x7e) shr 1
                if (type !in 32..34 || nal[4].toInt() and 0x81 != 0 || nal[5].toInt() != 1) continue
                if (type == 33) {
                    val sps = try {
                        NalUnitUtil.parseH265SpsNalUnit(nal, 4, nal.size, null)
                    } catch (_: RuntimeException) {
                        return null
                    }
                    if (sps.bitDepthLumaMinus8 != 2 || sps.bitDepthChromaMinus8 != 2 ||
                        sps.chromaFormatIdc != 1 || sps.width <= 0 || sps.height <= 0) return null
                    if (sps.colorTransfer != Format.NO_VALUE && sps.colorTransfer != C.COLOR_TRANSFER_ST2084) return null
                    val tier = sps.profileTierLevel ?: return null
                    codec = CodecSpecificDataUtil.buildHevcCodecString(tier.generalProfileSpace, tier.generalTierFlag,
                        tier.generalProfileIdc, tier.generalProfileCompatibilityFlags, tier.constraintBytes, tier.generalLevelIdc)
                }
                params.add(nal)
                types = types or (1 shl (type - 32))
            }
        }
        if (types != 7 || codec == null) return null
        // MediaCodec expects VPS/SPS/PPS in one csd-0 for HEVC.
        val csd = ByteArray(params.sumOf { it.size })
        var offset = 0
        for (nal in params) {
            nal.copyInto(csd, offset)
            offset += nal.size
        }
        return format.buildUpon().setSampleMimeType(MimeTypes.VIDEO_H265).setCodecs(codec)
            .setInitializationData(listOf(csd)).build()
    }

    private fun supportsHevc(format: Format, checkPerformance: Boolean): Boolean = hevcSupport?.invoke(format) ?: try {
        MediaCodecSelector.DEFAULT.getDecoderInfos(MimeTypes.VIDEO_H265, false, false)
            .any { decoder ->
                decoder.hardwareAccelerated && if (checkPerformance) decoder.isFormatSupported(context, format)
                else decoder.isFormatFunctionallySupported(context, format)
            }
    } catch (_: Exception) { false }

    private fun supportsNative(format: Format): Boolean = nativeSupport?.invoke(format) ?: try {
        val profile = CodecSpecificDataUtil.getCodecProfileAndLevel(format)?.first
        profile != null && MediaCodecSelector.DEFAULT.getDecoderInfos(MimeTypes.VIDEO_DOLBY_VISION, false, false).any {
            it.profileLevels.any { entry -> entry.profile == profile } && it.isFormatSupported(context, format)
        }
    } catch (error: Exception) {
        AppLog.e("echo-dovi-capability-query", error)
        false
    }
}
