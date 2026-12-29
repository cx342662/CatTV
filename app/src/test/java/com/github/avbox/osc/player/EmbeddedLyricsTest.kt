package com.github.avbox.osc.player

import androidx.media3.common.Metadata
import androidx.media3.extractor.metadata.id3.BinaryFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class EmbeddedLyricsTest {
    private val timed = "[00:01.25]第一行\n[00:04.00]第二行"

    @Test fun readsOnlyExplicitLyricMetadataAndNeverReusesAnotherTracksText() {
        val artist = VorbisComment("ARTIST", timed)
        val lyrics = VorbisComment("Unsynced_Lyrics", timed)
        assertEquals(timed, EmbeddedLyrics.read(Metadata(artist, lyrics)))
        assertNull(EmbeddedLyrics.read(Metadata(artist)))
        assertNull(EmbeddedLyrics.read(null))
        assertEquals(timed, EmbeddedLyrics.read(Metadata(VorbisComment("LYRICS", timed))))
    }

    @Test fun readsMp4UsltAndMultivalueId3LyricsWithTimeCodes() {
        val mp4 = TextInformationFrame("USLT", null, listOf(timed))
        assertEquals(timed, EmbeddedLyrics.read(Metadata(mp4)))
        val tagged = TextInformationFrame("TXXX", "Lyrics", timed.lines())
        assertEquals(timed, EmbeddedLyrics.read(Metadata(tagged)))
        assertNull(EmbeddedLyrics.read(Metadata(TextInformationFrame("TXXX", "NOTES", timed.lines()))))
        val repeated = "[offset:50]\n[00:01][00:02]行"
        assertEquals(repeated, EmbeddedLyrics.read(Metadata(VorbisComment("lrc", repeated))))
    }

    @Test fun skipsPlainTextMalformedTimestampsAndReferences() {
        for (raw in listOf(
            "第一行", "[ar:测试]", "[00:75.00]无效", "[00:00.00]  ", "[00:00:00][00:01]",
            "https://example.invalid/[00:02]file", "/tmp/[00:03]file", "data:text/plain,[00:01]file",
            "[00:01]https://example.invalid/file", "[00:01]C:\\Music\\file", "[00:01]data:text/plain,abc",
            "[00:01]\u0000bad", "[00:01]" + "甲".repeat(50_000),
        )) {
            assertNull(EmbeddedLyrics.read(Metadata(VorbisComment("lyrics", raw))))
        }
        assertEquals(timed, EmbeddedLyrics.read(Metadata(VorbisComment("lyrics", "plain"), VorbisComment("lrc", timed))))
    }

    @Test fun handlesBasicMp3UsltWithoutParsingSynchronizedBinaryFrames() {
        val utf8 = byteArrayOf(3) + "zhoLabel\u0000$timed\u0000".toByteArray()
        assertEquals(timed, EmbeddedLyrics.read(Metadata(BinaryFrame("USLT", utf8))))
        val utf16 = byteArrayOf(1) + "zho".toByteArray() + byteArrayOf(0, 0) + timed.toByteArray(Charsets.UTF_16)
        assertEquals(timed, EmbeddedLyrics.read(Metadata(BinaryFrame("USLT", utf16))))
        val utf16le = byteArrayOf(1) + "zho".toByteArray() + "\uFEFF说明\u0000$timed".toByteArray(Charsets.UTF_16LE)
        assertEquals(timed, EmbeddedLyrics.read(Metadata(BinaryFrame("USLT", utf16le))))
        assertNull(EmbeddedLyrics.read(Metadata(BinaryFrame("SYLT", utf8))))
        assertNull(EmbeddedLyrics.read(Metadata(BinaryFrame("USLT", byteArrayOf(3, 0)))))
        assertNull(EmbeddedLyrics.read(Metadata(BinaryFrame("USLT", byteArrayOf(3) + "eng$timed".toByteArray()))))
        assertNull(EmbeddedLyrics.read(Metadata(BinaryFrame("USLT", utf8 + 0xff.toByte()))))
        assertNull(EmbeddedLyrics.read(Metadata(BinaryFrame("USLT", utf8 + ByteArray(150_000)))))
    }
}
