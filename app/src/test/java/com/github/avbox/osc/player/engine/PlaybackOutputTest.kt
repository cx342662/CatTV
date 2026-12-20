package com.github.avbox.osc.player.engine

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.AudioOffloadSupport
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PlaybackOutputTest {
    private fun format(type: String) = Format.Builder().setSampleMimeType(type).build()

    @Test fun audioSwitchReplacesOnlyAudioOverride() {
        val aac = TrackGroup(format(MimeTypes.AUDIO_AAC))
        val dts = TrackGroup(format(MimeTypes.AUDIO_DTS))
        val video = TrackGroup(format(MimeTypes.VIDEO_H265))
        val builder = DefaultTrackSelector.Parameters.Builder()
        builder.setOverrideForType(TrackSelectionOverride(video, 0))
        AudioOutput.selectTrack(builder, aac, 0)
        AudioOutput.selectTrack(builder, dts, 0)
        assertEquals(setOf(video, dts), builder.build().overrides.keys)
        builder.clearOverridesOfType(C.TRACK_TYPE_AUDIO)
        assertEquals(setOf(video), builder.build().overrides.keys)
    }

    @Test fun mpvOnlyReportsAvailableProperties() {
        val props = mutableMapOf("audio-out-params/samplerate" to "0")
        assertEquals("-", AudioOutput.describeMpv(props::get))
        props["audio-codec-name"] = "eac3"
        assertEquals("片源 eac3", AudioOutput.describeMpv(props::get))
        props["current-ao"] = "audiotrack"
        props["audio-out-params/samplerate"] = "48000"
        props["audio-out-params/format"] = "s16"
        assertEquals("输出 audiotrack · s16 · 48000 Hz · 片源 eac3", AudioOutput.describeMpv(props::get))
    }

    private fun track(f: Format, support: Int, selected: Boolean) =
        Tracks.Group(TrackGroup(f), false, intArrayOf(support), booleanArrayOf(selected))

    @Test fun onlyUnsupportedUhdWithSelectedAudioCanTriggerRecovery() {
        val audio = track(format(MimeTypes.AUDIO_AAC), C.FORMAT_HANDLED, true)
        val video = format(MimeTypes.VIDEO_H265).buildUpon().setWidth(3840).setHeight(1608).build()
        val bad = track(video, C.FORMAT_UNSUPPORTED_SUBTYPE, false)
        fun check(vararg groups: Tracks.Group, enabled: Boolean = true) =
            UhdRecovery.unsupportedVideo(Tracks(groups.toList()), enabled)
        assertEquals(video, check(audio, bad))
        assertNull(check(audio))
        assertNull(check(bad))
        assertNull(check(audio, bad, enabled = false))
        assertNull(check(audio, bad, track(video, C.FORMAT_HANDLED, true)))
        assertNull(check(audio, track(video, C.FORMAT_UNSUPPORTED_DRM, false)))
        assertNull(check(audio, track(video, C.FORMAT_EXCEEDS_CAPABILITIES, false)))
        assertNull(check(audio, track(video.buildUpon().setWidth(640).setHeight(480).build(),
            C.FORMAT_UNSUPPORTED_TYPE, false)))
    }

    @Test fun pcmModeRejectsBitstreamAndOffloadEvenWithCapableSink() {
        val delegate = Proxy.newProxyInstance(AudioSink::class.java.classLoader, arrayOf(AudioSink::class.java)) { _, m, _ ->
            when (m.name) {
                "supportsFormat" -> true
                "getFormatSupport" -> AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
                else -> fail(m.name)
            }
        } as AudioSink
        val sink = PcmAudioSink(delegate)
        val pcm = format(MimeTypes.AUDIO_RAW)
        assertTrue(sink.supportsFormat(pcm))
        assertEquals(AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY, sink.getFormatSupport(pcm))
        for (mime in listOf(MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_TRUEHD)) {
            val encoded = format(mime)
            assertFalse(sink.supportsFormat(encoded))
            assertEquals(AudioSink.SINK_FORMAT_UNSUPPORTED, sink.getFormatSupport(encoded))
            assertSame(AudioOffloadSupport.DEFAULT_UNSUPPORTED, sink.getFormatOffloadSupport(encoded))
        }
    }

    @Test fun asynchronousTrackReleaseUsesValuesAndPreservesNewerOutput() {
        val session = AudioOutput.Session()
        fun pcm() = AudioSink.AudioTrackConfig(C.ENCODING_PCM_16BIT, 48000, 12, false, false, 8192)
        fun dts() = AudioSink.AudioTrackConfig(C.ENCODING_DTS, 48000, 12, false, false, 8192)
        session.started(dts())
        session.started(pcm())
        val current = session.started(pcm())
        assertEquals(current, session.released(dts()))
        assertEquals(current, session.released(pcm()))
        assertNull(session.released(pcm()))
    }
}
