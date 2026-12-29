package com.github.avbox.osc.player.engine

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.exoplayer.source.SampleStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class RtspStartupSourceTest {
    private val item = MediaItem.fromUri("rtsp://media.invalid/live")
    private val source = RtspStartupSource(item)

    private fun player(
        state: Int = Player.STATE_ENDED,
        current: MediaItem = item,
        playing: Boolean = true,
        count: Int = 1,
    ) = Proxy.newProxyInstance(ExoPlayer::class.java.classLoader, arrayOf(ExoPlayer::class.java)) { _, method, _ ->
        when (method.name) {
            "getPlaybackState" -> state
            "getCurrentMediaItem" -> current
            "getMediaItemCount" -> count
            "getPlayerError" -> null
            "getPlayWhenReady" -> playing
            else -> error(method.name)
        }
    } as ExoPlayer

    private fun stream(eos: Boolean) = source.StartupStream(object : SampleStream {
        override fun isReady() = true
        override fun maybeThrowError() = Unit
        override fun skipData(positionUs: Long) = if (eos) 0 else 1
        override fun readData(holder: FormatHolder, buffer: DecoderInputBuffer, readFlags: Int): Int {
            if (eos) buffer.addFlag(C.BUFFER_FLAG_END_OF_STREAM)
            return C.RESULT_BUFFER_READ
        }
    })

    @Test fun emptyStreamCanRetryTheSameItemOnlyOnce() {
        stream(true).readData(FormatHolder(), DecoderInputBuffer.newNoDataInstance(), 0)
        val retry = source.retryAtEnd(player())
        assertTrue(retry is RtspMediaSource)
        assertEquals(item, retry?.mediaItem)
        assertNull(source.retryAtEnd(player()))
    }

    @Test fun aSingleSampleRulesOutRestart() {
        stream(false).readData(FormatHolder(), DecoderInputBuffer.newNoDataInstance(), 0)
        stream(true).readData(FormatHolder(), DecoderInputBuffer.newNoDataInstance(), 0)
        assertNull(source.retryAtEnd(player()))
    }

    @Test fun aSkippedSampleRulesOutRestart() {
        assertEquals(1, stream(false).skipData(50000))
        assertNull(source.retryAtEnd(player()))
    }

    @Test fun cancelledSessionCannotReopen() {
        source.cancelRetry()
        assertNull(source.retryAtEnd(player()))
    }

    @Test fun pausedQueuedOrChangedPlaybackCannotReopen() {
        assertNull(source.retryAtEnd(player(playing = false)))
        assertNull(source.retryAtEnd(player(count = 2)))
        assertNull(source.retryAtEnd(player(state = Player.STATE_BUFFERING)))
        assertNull(source.retryAtEnd(player(current = MediaItem.fromUri("rtsp://media.invalid/other"))))
    }

    @Test fun onlyTheCandidateNeedsTheEmptyStreamGuard() {
        val sources = MediaSources(RuntimeEnvironment.getApplication())
        val initial = sources.getMediaSource("rtsp://media.invalid/live")
        assertEquals(RETRY_EMPTY_RTSP, initial is RtspStartupSource)
        assertEquals(!RETRY_EMPTY_RTSP, initial is RtspMediaSource)
    }
}
