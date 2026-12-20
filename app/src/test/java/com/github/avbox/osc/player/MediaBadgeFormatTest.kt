package com.github.avbox.osc.player

import androidx.media3.common.Format
import org.junit.Assert.*
import org.junit.Test

class MediaBadgeFormatTest {
    @Test fun wideScreenKeepsResolution() {
        fun tags(w:Int,h:Int)=mediaBadgeFormatTokens(Format.Builder().setWidth(w).setHeight(h).build(),null)
        assertEquals("4K",tags(3840,1640))
        assertEquals("4K",tags(1640,3840))
        assertEquals("1440p",tags(2560,1440))
        assertEquals("1080p",tags(1920,1080))
        assertEquals("8K",tags(7680,3240))
    }
    @Test fun ordinaryEac3IsNotReportedAsAtmos() {
        val audio = Format.Builder().setSampleMimeType("audio/eac3").setChannelCount(6).build()
        val tags = mediaBadgeFormatTokens(null, audio)
        assertTrue(tags.contains("DDP"))
        assertTrue(tags.contains("6ch"))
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
        assertFalse(tags.contains("Atmos"))
        assertTrue(tags.contains("JOC"))
        assertTrue(tags.contains("8ch"))
    }
}
