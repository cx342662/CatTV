package com.github.avbox.osc.player.engine

import android.graphics.SurfaceTexture
import android.view.Surface
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class UhdRecoveryTest {
    private val dolby = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION).build()
    private val uhd = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H265).setWidth(3840).setHeight(1608).build()
    private fun group(format: Format, support: Int, selected: Boolean = false) =
        Tracks.Group(TrackGroup(format), false, intArrayOf(support), booleanArrayOf(selected))

    @Test fun unselectedMatroskaTrackOverCodecLimitsDoesNotStrandThePlayerInAudioOnly() {
        val audio = group(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC).build(), C.FORMAT_HANDLED, true)
        val mkv = uhd.buildUpon().setContainerMimeType(MimeTypes.VIDEO_MATROSKA).build()
        val video = group(mkv, C.FORMAT_EXCEEDS_CAPABILITIES)
        assertEquals(mkv, UhdRecovery.unsupportedVideo(Tracks(listOf(audio, video)), true))
        assertNull(UhdRecovery.unsupportedVideo(Tracks(listOf(audio, video)), false))
        assertNull(UhdRecovery.unsupportedVideo(Tracks(listOf(audio, group(mkv, C.FORMAT_HANDLED))), true))
        assertNull(UhdRecovery.unsupportedVideo(Tracks(listOf(audio, group(mkv, C.FORMAT_EXCEEDS_CAPABILITIES, true))), true))
    }

    @Test fun onlyRefreshCompatibleHighResolutionVideo() {
        fun dv(codecs: String) = dolby.buildUpon().setWidth(3840).setHeight(2160).setCodecs(codecs).build()
        assertTrue(UhdRecovery.canRefreshDecoder(uhd))
        assertTrue(UhdRecovery.canRefreshDecoder(dv("dvhe.07.09")))
        assertTrue(UhdRecovery.canRefreshDecoder(dv("dvh1.08.06")))
        assertFalse(UhdRecovery.canRefreshDecoder(dv("dvhe.05.06")))
        assertFalse(UhdRecovery.canRefreshDecoder(uhd.buildUpon().setWidth(1920).setHeight(1080).build()))
        assertFalse(UhdRecovery.canRefreshDecoder(uhd.buildUpon().setCryptoType(C.CRYPTO_TYPE_FRAMEWORK).build()))
    }

    @Test fun engineExposesOriginalResumeOrSeekBeforeDispatchingTheDecodeError() {
        val engine = PlayerEngine(RuntimeEnvironment.getApplication())
        val texture = SurfaceTexture(0)
        val surface = Surface(texture)
        try {
            val retries = mutableListOf<Long?>()
            engine.addErrorListener { _, kind ->
                assertEquals(PlayerEngine.ERROR_KIND_DECODE, kind)
                assertEquals(PlayerEngine.ERROR_TRACK_VIDEO, engine.lastErrorTrackKind)
                retries.add(engine.videoRecoveryPositionMs)
            }
            engine.setVideoSurface(surface)
            engine.setStartPosition(12_000)
            engine.reportVideoFailure(FirstFrameTimeoutException(), dolby)
            engine.seekTo(130_000)
            engine.reportVideoFailure(FirstFrameTimeoutException(), uhd)
            engine.detachVideoSurface()
            engine.reportVideoFailure(FirstFrameTimeoutException(), uhd)
            assertEquals(listOf(12000L, 130000L, null), retries)
        } finally {
            engine.release()
            surface.release()
            texture.release()
        }
    }

    @Test fun disabledVideoProtectionDoesNotOfferCompatibilityPlayback() {
        val engine = PlayerEngine(RuntimeEnvironment.getApplication(), PlayerEngineConfig(uhdRecovery = false))
        val texture = SurfaceTexture(0)
        val surface = Surface(texture)
        try {
            engine.setVideoSurface(surface)
            engine.reportVideoFailure(FirstFrameTimeoutException(), uhd)
            assertNull(engine.videoRecoveryPositionMs)
        } finally {
            engine.release()
            surface.release()
            texture.release()
        }
    }

    @Test fun rejectedDolbyTrackDoesNotRequireKnownDimensions() {
        val audio = group(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC).build(), C.FORMAT_HANDLED, true)
        val video = group(dolby, C.FORMAT_UNSUPPORTED_SUBTYPE)
        val tracks = Tracks(listOf(audio, video))
        assertEquals(dolby, UhdRecovery.unsupportedVideo(tracks, true))
        assertNull(UhdRecovery.unsupportedVideo(tracks, false))
        assertNull(UhdRecovery.unsupportedVideo(Tracks(listOf(video)), true))
        assertNull(UhdRecovery.unsupportedVideo(Tracks(listOf(audio)), true))
        assertNull(UhdRecovery.unsupportedVideo(Tracks(listOf(audio, group(dolby, C.FORMAT_UNSUPPORTED_DRM))), true))
        assertNull(UhdRecovery.unsupportedVideo(Tracks(listOf(audio, video, group(uhd, C.FORMAT_HANDLED, true))), true))
    }

    @Test fun recoveryUsesStreamFormatAndExcludesTrickPlayEncryptedAndRegularHd() {
        assertTrue(UhdRecovery.isRecoveryCandidate(uhd))
        assertTrue(UhdRecovery.isRecoveryCandidate(dolby))
        assertFalse(UhdRecovery.isRecoveryCandidate(uhd.buildUpon().setWidth(1920).setHeight(1080).build()))
        assertFalse(UhdRecovery.isRecoveryCandidate(dolby.buildUpon().setRoleFlags(C.ROLE_FLAG_TRICK_PLAY).build()))
        assertFalse(UhdRecovery.isRecoveryCandidate(uhd.buildUpon().setCryptoType(C.CRYPTO_TYPE_FRAMEWORK).build()))
    }
}
