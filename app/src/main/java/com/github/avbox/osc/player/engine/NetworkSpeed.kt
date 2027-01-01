package com.github.avbox.osc.player.engine

import android.os.SystemClock
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener

internal class NetworkSpeed(private val clock: () -> Long = SystemClock::elapsedRealtime) : TransferListener {
    private val bytes = LongArray(20)
    private val times = LongArray(bytes.size) { -1L }

    override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit

    @Volatile var isoResponse = false
        private set

    override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
        if (!isNetwork || dataSpec.position != 0L || isoResponse) return
        val mime = source.responseHeaders.entries.firstOrNull { it.key.equals("Content-Type", true) }
            ?.value?.firstOrNull()
        if (MediaSources.isoResponseHint(source.uri?.path, mime)) isoResponse = true
    }

    override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit

    override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
        if (isNetwork && bytesTransferred > 0) record(bytesTransferred)
    }

    @Synchronized
    internal fun record(count: Int) {
        val tick = clock() / 50
        val index = (tick % bytes.size).toInt()
        if (times[index] != tick) {
            times[index] = tick
            bytes[index] = 0
        }
        bytes[index] += count
    }

    @Synchronized
    fun bytesPerSecond(): Long {
        val tick = clock() / 50
        var total = 0L
        for (i in times.indices) {
            if (tick - times[i] in 0L until bytes.size.toLong()) total += bytes[i]
        }
        return total
    }
}
