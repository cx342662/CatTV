package com.github.avbox.osc.player

import androidx.media3.common.Format
import org.junit.Assert.*
import org.junit.Test

class MediaBadgeFormatTest {
    @Test fun ordinaryEac3IsNotReportedAsAtmos() {
        val audio = Format.Builder().setSampleMimeType("audio/eac3").setChannelCount(6).build()
        val tags = mediaBadgeFormatTokens(null, audio)
        assertTrue(tags.contains("DDP"))
        assertTrue(tags.contains("5.1"))
        assertFalse(tags.contains("Atmos"))
    }

    @Test fun unknownTrackDoesNotInventMediaProperties() {
        assertEquals("", mediaBadgeFormatTokens(null, null))
    }

    @Test fun jocAndHevcProvideSeparateAudioAndVideoTags() {
        val video = Format.Builder().setSampleMimeType("video/hevc").build()
        val audio = Format.Builder().setSampleMimeType("audio/eac3-joc").setChannelCount(8).build()
        val tags = mediaBadgeFormatTokens(video, audio)
        assertTrue(tags.contains("HEVC"))
        assertTrue(tags.contains("Atmos"))
        assertTrue(tags.contains("7.1"))
    }
}
