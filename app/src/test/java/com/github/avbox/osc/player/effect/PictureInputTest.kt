package com.github.avbox.osc.player.effect

import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.DrmInitData
import androidx.media3.common.Format
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.testing.TestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = TestApplication::class)
class PictureInputTest {
    private val sdr = Format.Builder().setSampleMimeType("video/avc").build()

    @Test fun standardVideoIsAdjustableUnlessTunneledOrProtected() {
        assertNull(pictureInputBlock(arrayOf(sdr), false))
        assertEquals(PictureEffectUnavailableReason.Tunneling, pictureInputBlock(arrayOf(sdr), true))
        val drm = sdr.buildUpon().setDrmInitData(DrmInitData(emptyList())).build()
        assertEquals(PictureEffectUnavailableReason.DecoderUnsupported, pictureInputBlock(arrayOf(sdr, drm), false))
        assertEquals(PictureEffectUnavailableReason.DecoderUnsupported, pictureInputBlock(emptyArray(), false))
    }

    @Test fun preventSdrAdjustmentsForHdrAndDolbyVisionEvenWithMissingTransferTag() {
        val pq = ColorInfo.Builder().setColorTransfer(C.COLOR_TRANSFER_ST2084).build()
        for (format in listOf(
            sdr.buildUpon().setColorInfo(pq).build(),
            sdr.buildUpon().setSampleMimeType("video/dolby-vision").build(),
            sdr.buildUpon().setCodecs("dvh1.08.06").build(),
        )) {
            assertEquals(PictureEffectUnavailableReason.Hdr, pictureInputBlock(arrayOf(sdr, format), false))
        }
    }
}
