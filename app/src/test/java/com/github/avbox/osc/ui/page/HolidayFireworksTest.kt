package com.github.avbox.osc.ui.page

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, manifest = Config.NONE, sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HolidayFireworksTest {
    @Test fun loopsSeamlesslyAndReusesBuffersWithoutResidue() {
        val show = HolidayFireworks(300)
        val first = Bitmap.createBitmap(360, 720, Bitmap.Config.ARGB_8888)
        val next = Bitmap.createBitmap(360, 720, Bitmap.Config.ARGB_8888)
        show.draw(Canvas(first), 360f, 720f, 1f, 0f)
        show.draw(Canvas(next), 360f, 720f, 1f, 16.7f)
        next.eraseColor(Color.TRANSPARENT)
        show.draw(Canvas(next), 360f, 720f, 1f, 36f)
        assertTrue(first.sameAs(next))
    }

    @Test fun visibleFromEntryAndThroughoutShowWithoutCoveringLowerControls() {
        for (compact in listOf(false, true)) checkShow(HolidayFireworks(301, compact))
    }

    private fun checkShow(show: HolidayFireworks) {
        for ((width, height) in listOf(360 to 800, 800 to 450)) {
            val frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(frame)
            val pixels = IntArray(width * height)
            val bottom = (height * .69f).toInt() * width
            for (step in 0 until 144) {
                frame.eraseColor(Color.TRANSPARENT)
                show.draw(canvas, width.toFloat(), height.toFloat(), 1.5f, step * .25f)
                frame.getPixels(pixels, 0, width, 0, 0, width, height)
                var lit = 0
                for (i in pixels.indices) {
                    if (Color.alpha(pixels[i]) > 32) {
                        assertTrue("Overlaps bottom at step $step", i < bottom)
                        lit++
                    }
                }
                assertTrue("Empty scene at step $step", lit > 40)
                assertTrue("Too much of the screen is covered at step $step", lit < pixels.size / 8)
            }
            frame.recycle()
        }
    }
}
