package com.github.avbox.osc.player.engine

import java.io.ByteArrayOutputStream

internal object DolbyVisionAccessUnit {
    private const val MAX_SAMPLE_BYTES = 32 * 1024 * 1024

    fun convertProfile7(sample: ByteArray, convertRpu: (ByteArray) -> ByteArray?): ByteArray? {
        if (sample.size !in 6..MAX_SAMPLE_BYTES) return null
        val output = ByteArrayOutputStream(sample.size)
        if (!forEachNal(sample, sample.size) { start, payload, end, type ->
            when (type) {
                62 -> {
                    val converted = convertRpu(sample.copyOfRange(payload, end)) ?: return null
                    if (converted.size < 2 || converted.size > 1024 * 1024 ||
                        (converted[0].toInt() and 0x7e) shr 1 != 62) return null
                    output.write(sample, start, payload - start)
                    output.write(converted)
                }
                63 -> Unit
                else -> output.write(sample, start, end - start)
            }
        }) return null
        return output.toByteArray()
    }

    fun hdr10Base(sample: ByteArray): ByteArray? {
        if (sample.size !in 6..MAX_SAMPLE_BYTES) return null
        val copy = sample.copyOf()
        val length = retainBase(copy, copy.size)
        return if (length < 0) null else copy.copyOf(length)
    }

    // Compact in the renderer's reusable scratch buffer. Only inspect the written
    // prefix, as the remaining capacity can contain bytes from the preceding frame.
    fun retainBase(sample: ByteArray, size: Int): Int {
        var written = 0
        val valid = forEachNal(sample, size) { start, _, end, type ->
            if (type != 62 && type != 63) {
                if (written != start) sample.copyInto(sample, written, start, end)
                written += end - start
            }
        }
        return if (valid) written else -1
    }

    private inline fun forEachNal(
        sample: ByteArray, size: Int, visit: (Int, Int, Int, Int) -> Unit,
    ): Boolean {
        if (size !in 6..minOf(MAX_SAMPLE_BYTES, sample.size)) return false
        var start = 0
        while (start < size) {
            val prefix = startCodeLength(sample, start, size)
            val payload = start + prefix
            if (prefix == 0 || payload + 2 > size) return false
            var end = payload + 2
            while (end < size && startCodeLength(sample, end, size) == 0) end++
            visit(start, payload, end, (sample[payload].toInt() and 0x7e) shr 1)
            start = end
        }
        return true
    }

    private fun startCodeLength(data: ByteArray, offset: Int, size: Int): Int {
        if (offset + 3 > size || data[offset] != 0.toByte() || data[offset + 1] != 0.toByte()) return 0
        if (data[offset + 2] == 1.toByte()) return 3
        return if (offset + 4 <= size && data[offset + 2] == 0.toByte() && data[offset + 3] == 1.toByte()) 4 else 0
    }
}
