package com.github.avbox.osc.ui

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.ViewGroup
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.testing.TestApplication
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = TestApplication::class, qualifiers = "zh-rCN-w360dp-h800dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class CatLaunchViewTest {
    private val main get() = shadowOf(Looper.getMainLooper())

    private fun launch(activity: Activity): CatLaunchView {
        val root = activity.window.decorView as ViewGroup
        CatLaunchView.show(activity)
        return (root.getChildAt(root.childCount - 1) as CatLaunchView).apply {
            layout(0, 0, 360, 800)
        }
    }

    private fun frame(view: CatLaunchView): Bitmap =
        Bitmap.createBitmap(360, 800, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }

    private fun sample(view: CatLaunchView, first: Bitmap) {
        val folder = System.getenv("CATTV_UI_SCREENSHOT_DIR")
        val started = SystemClock.uptimeMillis()
        val parent = view.parent
        for (index in 0 until 48) {
            if (folder == null && index != 6) continue
            val time = (index * 1000L + 29) / 30
            val remaining = started + time - SystemClock.uptimeMillis()
            if (remaining > 0) main.idleFor(remaining, TimeUnit.MILLISECONDS)
            if (index == 6) {
                assertSame(parent, view.parent)
                assertFalse(first.sameAs(frame(view)))
            }
            if (folder == null) continue
            val image = Bitmap.createBitmap(720, 1600, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(image)
            canvas.drawColor(0xff100e1d.toInt())
            canvas.scale(720f / view.width, 1600f / view.height)
            view.draw(canvas)
            File(folder, "launch-$index.png").outputStream().use {
                image.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            image.recycle()
        }
    }

    @Test
    fun rendersChangingArtworkAndRevealsHome() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val activity = controller.get()
            val view = launch(activity)
            assertFalse(view.isClickable)
            assertFalse(view.isFocusable)
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            var first = frame(view)
            while (first.getPixel(0, 0) == first.getPixel(180, 400) && System.nanoTime() < deadline) {
                Thread.sleep(10)
                main.idle()
                first = frame(view)
            }
            assertTrue(first.getPixel(0, 0) != first.getPixel(180, 400))
            assertSame(activity.window.decorView, view.parent)
            sample(view, first)
            main.idleFor(2000, TimeUnit.MILLISECONDS)
            assertNull(view.parent)
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w1024dp-h720dp-land-mdpi")
    fun dismissWhileLoadingDoesNotResurface() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val activity = controller.get()
            val view = launch(activity)
            CatLaunchView.dismiss(activity)
            main.idleFor(2500, TimeUnit.MILLISECONDS)
            assertNull(view.parent)
        }
    }
}
