package com.github.avbox.osc.player.engine

import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.TimestampAdjuster
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ts.TsExtractor
import java.io.EOFException
import kotlin.math.abs

internal data class HevcPesTime(val pts: Long, val dts: Long) {
    val ptsUs get() = TimestampAdjuster.ptsToUs(pts)
    val dtsUs get() = TimestampAdjuster.ptsToUs(dts)

    companion object {
        fun read(data: ParsableByteArray, allowPtsOnly: Boolean = false): HevcPesTime? {
            val bytes = data.data
            val start = data.position
            fun byte(index: Int) = bytes[start + index].toInt() and 0xff
            if (data.bytesLeft() < 14 || byte(0) != 0 || byte(1) != 0 || byte(2) != 1 ||
                byte(3) !in 0xe0..0xef || byte(6) and 0xf0 != 0x80
            ) return null
            val flags = byte(7) and 0xc0
            val ptsOnly = flags == 0x80 && allowPtsOnly
            if (!ptsOnly && flags != 0xc0) return null
            val header = byte(8)
            if (header < (if (ptsOnly) 5 else 10) || header + 9 > data.bytesLeft()) return null
            val length = (byte(4) shl 8) or byte(5)
            if (length != 0 && length < header + 3) return null
            fun ticks(i: Int, prefix: Int): Long? {
                if (byte(i) and 0xf1 != prefix || byte(i + 2) and byte(i + 4) and 1 == 0) return null
                return ((byte(i) and 14).toLong() shl 29) or (byte(i + 1).toLong() shl 22) or
                    ((byte(i + 2) and 254).toLong() shl 14) or (byte(i + 3).toLong() shl 7) or (byte(i + 4).toLong() shr 1)
            }
            val pts = ticks(9, if (ptsOnly) 0x21 else 0x31) ?: return null
            val dts = if (ptsOnly) pts else ticks(14, 0x11) ?: return null
            return if (pts >= dts) HevcPesTime(pts, dts) else null
        }
    }
}

internal data class HevcLeadingPictures(val first: HevcPesTime, val decodeStartUs: Long) {
    companion object {
        private const val TS_SIZE = TsExtractor.TS_PACKET_SIZE
        private const val INITIAL_PACKETS = 96
        private const val NULL_PID = 0x1fff
        private const val MAX_PADDING_PACKETS = 128
        private const val MAX_CRA_PACKETS = 256 * 1024 / TS_SIZE
        private const val MAX_LEADING = 8
        private const val CRA_NUT = 21
        private const val RASL_N = 8
        private const val RASL_R = 9
        private const val TRAIL_N = 0
        private const val TRAIL_R = 1

        fun peek(input: ExtractorInput): HevcLeadingPictures? {
            if (input.position != 0L || input.length <= 0L || input.length % TS_SIZE != 0L) return null
            return try {
                scan(input)
            } catch (_: EOFException) {
                null
            } finally {
                input.resetPeekPosition()
            }
        }

        private fun scan(input: ExtractorInput): HevcLeadingPictures? {
            val packet = ParsableByteArray(TS_SIZE)
            val bytes = packet.data
            fun byte(i: Int) = bytes[i].toInt() and 0xff
            var pid = -1
            var sawPat = false
            var padding = 0
            var counter = -1
            var pending: HevcPesTime? = null
            var cra: HevcPesTime? = null
            var lastDts = 0L
            var step = 0L
            val leading = LongArray(MAX_LEADING)
            var count = 0
            repeat(MAX_CRA_PACKETS) { packetIndex ->
                if (packetIndex >= INITIAL_PACKETS + padding && cra == null) return null
                if (!input.peekFully(bytes, 0, TS_SIZE, true)) return null
                if (byte(0) != 0x47 || byte(1) and 0x80 != 0) return null
                val id = ((byte(1) and 0x1f) shl 8) or byte(2)
                if (pid >= 0 && id != pid) return@repeat
                if (id == NULL_PID) {
                    if (sawPat && padding < MAX_PADDING_PACKETS && byte(1) == 0x1f && byte(3) and 0xf0 == 0x10) padding++
                    return@repeat
                }
                if (byte(3) and 0x10 == 0) return@repeat
                val start = byte(1) and 0x40 != 0
                val adaptation = byte(3) and 0x20 != 0
                var pos = if (adaptation) byte(4) + 5 else 4
                if (pos >= TS_SIZE) return null
                if (pid < 0) {
                    if (id == 0 && start && byte(3) and 0xc0 == 0 && pos + 1 < TS_SIZE &&
                        byte(pos) == 0 && byte(pos + 1) == 0
                    ) sawPat = true
                    if (!start || pos + 4 > TS_SIZE || byte(pos) != 0 || byte(pos + 1) != 0 ||
                        byte(pos + 2) != 1 || byte(pos + 3) !in 0xe0..0xef
                    ) return@repeat
                    if (!adaptation || byte(4) == 0 || byte(5) and 0x40 == 0) return null
                    pid = id
                }
                if (byte(3) and 0xc0 != 0 || (adaptation && byte(4) > 0 && byte(5) and 0x80 != 0)) return null
                val cc = byte(3) and 15
                if (counter >= 0 && cc != (counter + 1) % 16) return null
                counter = cc
                if (start) {
                    if (pending != null) return null
                    packet.position = pos
                    pending = HevcPesTime.read(packet, allowPtsOnly = cra != null) ?: return null
                    pos += 9 + byte(pos + 8)
                }
                val current = pending ?: return@repeat
                val type = sliceType(bytes, pos) ?: return@repeat
                pending = null
                val first = cra
                if (first == null) {
                    if (type != CRA_NUT) return null
                    cra = current
                } else {
                    val duration = current.dts - lastDts
                    if (step == 0L) step = duration
                    if (duration <= 0 || abs(duration - step) > 1) return null
                    when (type) {
                        RASL_N, RASL_R -> {
                            if (count >= MAX_LEADING || current.pts >= first.pts) return null
                            leading[count++] = current.pts
                        }
                        TRAIL_N, TRAIL_R -> {
                            if (count == 0 || current.pts <= first.pts || lastDts >= first.pts) return null
                            leading.sort(0, count)
                            for (i in 0 until count) {
                                val next = if (i + 1 == count) first.pts else leading[i + 1]
                                if (next <= leading[i] || abs(next - leading[i] - step) > 1) return null
                            }
                            if (abs(first.pts - leading[0] - (lastDts - first.dts)) > 1) return null
                            return HevcLeadingPictures(first, TimestampAdjuster.ptsToUs(lastDts))
                        }
                        else -> return null
                    }
                }
                lastDts = current.dts
            }
            return null
        }

        private fun sliceType(data: ByteArray, start: Int): Int? {
            for (i in start until data.size - 5) {
                if (data[i].toInt() != 0 || data[i + 1].toInt() != 0 || data[i + 2].toInt() != 1) continue
                val header = data[i + 3].toInt() and 0xff
                val layer = data[i + 4].toInt() and 0xff
                if (header and 0x81 != 0 || layer !in 1..7) return -1
                val type = header shr 1
                if (type < 32) return if (data[i + 5].toInt() < 0) type else -1
            }
            return null
        }
    }
}
