package com.github.avbox.osc.player.engine

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SampleStream
import androidx.media3.exoplayer.source.WrappingMediaSource
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator
import java.util.concurrent.atomic.AtomicBoolean

internal class RtspStartupSource(item: MediaItem) : WrappingMediaSource(RtspMediaSource.Factory().createMediaSource(item)) {
    private val waiting = AtomicBoolean(true)

    fun cancelRetry() {
        waiting.set(false)
    }

    fun retryAtEnd(player: ExoPlayer): MediaSource? {
        if (!waiting.get() || player.playbackState != Player.STATE_ENDED || player.playerError != null ||
            player.mediaItemCount != 1 || player.currentMediaItem != mediaItem || !player.playWhenReady
        ) return null
        if (!waiting.compareAndSet(true, false)) return null
        return RtspMediaSource.Factory().setForceUseRtpTcp(true).createMediaSource(mediaItem)
    }

    override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: Allocator, startPositionUs: Long): MediaPeriod =
        StartupPeriod(super.createPeriod(id, allocator, startPositionUs))

    override fun releasePeriod(mediaPeriod: MediaPeriod) {
        super.releasePeriod((mediaPeriod as StartupPeriod).child)
    }

    private inner class StartupPeriod(val child: MediaPeriod) : MediaPeriod by child {
        override fun prepare(callback: MediaPeriod.Callback, positionUs: Long) {
            child.prepare(object : MediaPeriod.Callback {
                override fun onPrepared(mediaPeriod: MediaPeriod) = callback.onPrepared(this@StartupPeriod)
                override fun onContinueLoadingRequested(source: MediaPeriod) =
                    callback.onContinueLoadingRequested(this@StartupPeriod)
            }, positionUs)
        }

        override fun selectTracks(
            selections: Array<out ExoTrackSelection?>,
            mayRetainStreamFlags: BooleanArray,
            streams: Array<SampleStream?>,
            streamResetFlags: BooleanArray,
            positionUs: Long,
        ): Long {
            val inputs = Array<SampleStream?>(streams.size) { (streams[it] as? StartupStream)?.child }
            val position = child.selectTracks(selections, mayRetainStreamFlags, inputs, streamResetFlags, positionUs)
            for (i in inputs.indices) {
                val input = inputs[i]
                if (input !== (streams[i] as? StartupStream)?.child) streams[i] = input?.let { StartupStream(it) }
            }
            return position
        }
    }

    internal inner class StartupStream(val child: SampleStream) : SampleStream by child {
        override fun readData(holder: FormatHolder, buffer: DecoderInputBuffer, readFlags: Int): Int {
            val result = child.readData(holder, buffer, readFlags)
            if (waiting.get() && result == C.RESULT_BUFFER_READ && !buffer.isEndOfStream) cancelRetry()
            return result
        }

        override fun skipData(positionUs: Long): Int = child.skipData(positionUs).also {
            if (it > 0 && waiting.get()) cancelRetry()
        }
    }
}
