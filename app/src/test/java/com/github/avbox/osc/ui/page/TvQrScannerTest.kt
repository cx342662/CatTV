package com.github.avbox.osc.ui.page

import com.google.zxing.BarcodeFormat
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TvQrScannerTest {
    private val size = 288

    private fun pixels(value: String): IntArray {
        val bits = QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, size, size)
        return IntArray(size * size) { if (bits[it % size, it / size]) 0xff000000.toInt() else -1 }
    }

    @Test fun cameraAndGalleryReturnOnlyTheOriginalPairingCode() {
        val text = "cattv://sync/v1/Example-123_A"
        val rgb = pixels(text)
        val y = ByteArray(rgb.size) { rgb[it].toByte() }
        val camera = PlanarYUVLuminanceSource(y, size, size, 0, 0, size, size, false)
        assertEquals(text, decodeTvSyncQr(camera))
        assertEquals(text, decodeTvSyncQr(RGBLuminanceSource(size, size, rgb)))
    }

    @Test fun bindingCodeIsRecognized() {
        val text = "cattv://sync/v2/192.168.1.15/39001/" + "a".repeat(64)
        assertEquals(text, decodeTvSyncQr(RGBLuminanceSource(size, size, pixels(text))))
    }

    @Test fun ignoresBlankUnrelatedOrUnsupportedCodes() {
        assertNull(decodeTvSyncQr(RGBLuminanceSource(size, size, IntArray(size * size))))
        for (text in listOf("cattv://sync/v1/", "cattv://sync/v2/other", "other:cattv://sync/v1/sample")) {
            assertNull(decodeTvSyncQr(RGBLuminanceSource(size, size, pixels(text))))
        }
    }
}
