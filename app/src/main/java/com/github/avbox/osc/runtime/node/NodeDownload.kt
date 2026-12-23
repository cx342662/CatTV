package com.github.avbox.osc.runtime.node

import okhttp3.Response
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread

internal class NodeDownload(
    private val partial: File,
    private val payloadSize: Long,
    private val progress: (Int) -> Unit,
) {
    private val maxSize = payloadSize + 8192L

    // A .ctnode starts with a single JSON line. Signed size covers only the gzip payload.
    private fun lengthWithHeader(): Long? {
        if (partial.length() !in 1L..maxSize) return null
        partial.inputStream().buffered().use { input ->
            repeat(8192) { index ->
                when (input.read()) {
                    -1 -> return null
                    10 -> return payloadSize + index + 1L
                }
            }
        }
        return null
    }

    private fun fetchTail(open: (Long) -> Response, start: Long, length: Long, dest: File): Boolean {
        return try {
            dest.outputStream().buffered().use { out ->
                open(start).use { response ->
                    if (response.code != 206 || response.header("Content-Range") !=
                        "bytes " + start + "-" + (length - 1) + "/" + length) return false
                    val input = response.body.byteStream()
                    val buffer = ByteArray(65536)
                    var remaining = length - start
                    while (remaining > 0) {
                        if (Thread.currentThread().isInterrupted) return false
                        val count = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
                        if (count < 0) return false
                        out.write(buffer, 0, count)
                        remaining -= count
                    }
                }
                true
            }
        } catch (_: IOException) {
            false
        }
    }

    fun receive(open: (Long) -> Response) {
        val expected = lengthWithHeader()
        if (expected != null && partial.length() == expected) return
        val offset = partial.length().takeIf { expected != null && it < expected } ?: 0L
        open(offset).use { response ->
            val append = response.code == 206
            if (append && (expected == null || response.header("Content-Range") !=
                    "bytes " + offset + "-" + (expected - 1L) + "/" + expected)) {
                partial.delete()
                throw IOException("下载区间不匹配")
            }
            if (!append && response.code != 200) {
                if (response.code == 416) partial.delete()
                throw IOException("HTTP " + response.code)
            }
            val start = if (append) offset else 0L
            if (response.body.contentLength() > maxSize - start) throw IOException("组件超过声明大小")
            val target = start + response.body.contentLength()
            val split = !append && response.header("Accept-Ranges").equals("bytes", true) &&
                target in (payloadSize + 1)..maxSize && target >= 8L * 1024 * 1024
            val midpoint = target / 2
            val tail = if (split) File.createTempFile("download-", ".part", partial.parentFile) else null
            val task = tail?.let { FutureTask { fetchTail(open, midpoint, target, it) } }
            if (task != null) thread(name = "NodeRange", isDaemon = true) { task.run() }
            var total = start
            var last = -1
            try {
                RandomAccessFile(partial, "rw").use { file ->
                    file.setLength(start)
                    file.seek(start)
                    val input = response.body.byteStream()
                    val buffer = ByteArray(65536)
                    var racing = split
                    while (true) {
                        val limit = if (racing) minOf(midpoint - total, buffer.size.toLong()).toInt() else buffer.size
                        val n = input.read(buffer, 0, limit)
                        if (n < 0) break
                        total += n
                        if (total > maxSize) {
                            file.setLength(0)
                            throw IOException("组件超过声明大小")
                        }
                        file.write(buffer, 0, n)
                        val received = total + if (racing) tail?.length() ?: 0L else 0L
                        val done = (received * 100 / maxSize).toInt().coerceAtMost(99)
                        if (done > last) {
                            progress(done)
                            last = done
                        }
                        if (racing && total == midpoint && tail != null && task != null) {
                            val ready = try {
                                task.get(1500, TimeUnit.MILLISECONDS)
                            } catch (_: TimeoutException) {
                                false
                            } catch (_: java.util.concurrent.ExecutionException) {
                                false
                            }
                            if (ready && tail.length() == target - midpoint) {
                                tail.inputStream().use { second ->
                                    while (true) {
                                        val read = second.read(buffer)
                                        if (read < 0) break
                                        file.write(buffer, 0, read)
                                        total += read
                                    }
                                }
                                break
                            }
                            racing = false
                            task.cancel(true)
                        }
                    }
                }
            } finally {
                task?.cancel(true)
                tail?.delete()
            }
            val length = lengthWithHeader()
            if (length == null || total > length) {
                partial.delete()
                throw IOException("组件格式异常")
            }
            if (total < length) throw EOFException("下载中断，已保存进度")
        }
    }
}
