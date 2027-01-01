package com.github.avbox.osc.player.engine

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class AudioRecoveryTest {
    private val ac3 = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AC3).build()
    private val audio = AudioRecovery()

    @Test fun onlyClearMultichannelWithConfirmedFallbackBypassesOverLimitDecoder() {
        val six = ac3.buildUpon().setChannelCount(6).build()
        assertTrue(audio.preferExtension(six, C.FORMAT_EXCEEDS_CAPABILITIES) { true })
        assertFalse(audio.preferExtension(six, C.FORMAT_HANDLED) { error("unnecessary probe") })
        assertFalse(audio.preferExtension(six, C.FORMAT_EXCEEDS_CAPABILITIES) { false })
        assertFalse(audio.preferExtension(six.buildUpon().setChannelCount(2).build(), C.FORMAT_EXCEEDS_CAPABILITIES) { true })
        assertFalse(audio.preferExtension(six.buildUpon().setCryptoType(C.CRYPTO_TYPE_FRAMEWORK).build(),
            C.FORMAT_EXCEEDS_CAPABILITIES) { true })
    }

    @Test fun decodeFailureReroutesOnlyCompatibleAudioAndResetsOnNextEpisode() {
        assertEquals(AudioRecovery.Step.FFMPEG, audio.next(ac3, false, false, "platform") { true })
        assertTrue(audio.routeToExtension(ac3) { true })
        assertFalse(audio.routeToExtension(ac3) { false })
        assertFalse(audio.routeToExtension(ac3.buildUpon().setSampleMimeType(MimeTypes.AUDIO_AAC).build()) { true })
        assertFalse(audio.routeToExtension(ac3.buildUpon().setCryptoType(C.CRYPTO_TYPE_FRAMEWORK).build()) { true })
        assertEquals(AudioRecovery.Step.PCM, audio.next(ac3, false, false, "ffmpeg.ac3") { true })
        assertFalse(audio.routeToExtension(ac3) { true })
        assertNull(audio.next(ac3, false, false, "platform") { true })
        audio.reset()
        assertFalse(audio.forcePcm)
        assertEquals(AudioRecovery.Step.FFMPEG, audio.next(ac3, false, true, null) { true })
    }

    @Test fun outputFailureTriesPcmFirstThenOneSupportedDecoder() {
        assertEquals(AudioRecovery.Step.PCM, audio.next(ac3, true, false, null) { true })
        assertEquals(AudioRecovery.Step.FFMPEG, audio.next(ac3, true, false, null) { true })
        assertNull(audio.next(ac3, true, false, null) { true })
    }

    @Test fun alreadyActiveOrMissingRendererIsNotRetried() {
        assertNull(audio.next(ac3, false, true, "ffmpeg.ac3") { true })
        audio.reset()
        assertNull(audio.next(ac3, false, true, null) { false })
        assertNull(audio.next(ac3.buildUpon().setCryptoType(C.CRYPTO_TYPE_FRAMEWORK).build(), false, true, null) { true })
        assertNull(audio.next(Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H265).build(), false, true, null) { true })
    }

    @Test fun multichannelFallbackPrefersStereoAacWithoutSwitchingLanguageOrCommentary() {
        val selected = ac3.buildUpon().setSampleMimeType(MimeTypes.AUDIO_E_AC3_JOC)
            .setLanguage("zh-CN").setChannelCount(6).build()
        val stereo = selected.buildUpon().setSampleMimeType(MimeTypes.AUDIO_AAC)
            .setLanguage("zh").setChannelCount(2).build()
        fun rank(track: Format) = requireNotNull(alternateAudioRank(selected, track))
        assertTrue(rank(stereo) < rank(stereo.buildUpon().setChannelCount(6).build()))
        assertTrue(rank(stereo) < rank(stereo.buildUpon().setLanguage(null).build()))
        assertNull(alternateAudioRank(selected, stereo.buildUpon().setLanguage("en").build()))
        assertNull(alternateAudioRank(selected, stereo.buildUpon().setRoleFlags(C.ROLE_FLAG_COMMENTARY).build()))
        assertNull(alternateAudioRank(selected, stereo.buildUpon().setCryptoType(C.CRYPTO_TYPE_FRAMEWORK).build()))
    }
}
