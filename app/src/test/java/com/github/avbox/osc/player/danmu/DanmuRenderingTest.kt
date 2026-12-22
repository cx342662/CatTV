package com.github.avbox.osc.player.danmu

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.text.TextPaint
import android.view.View
import com.github.avbox.osc.bean.Danmu
import com.github.avbox.osc.player.commentTime
import com.github.avbox.osc.util.DanmuColor
import com.github.avbox.osc.util.DanmuStyle
import master.flame.danmaku.danmaku.model.BaseDanmaku
import master.flame.danmaku.danmaku.model.DanmakuTimer
import master.flame.danmaku.danmaku.model.android.AndroidDisplayer
import master.flame.danmaku.danmaku.model.android.DanmakuContext
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class DanmuRenderingTest {
    private val xml = """<i><d p="1.5,1,25,16711680">moving</d><d p="6,4,25,255">bottom</d></i>"""
    private val json = """{"comments":[{"p":"3.5,5,16777215,123","m":"top"}]}"""

    @Test fun positiveDelayHoldsBackCommentsWithoutMovingTheVideoClock() {
        assertEquals(0L, commentTime(250, 500))
        assertEquals(500L, commentTime(1000, 500))
        assertEquals(1500L, commentTime(1000, -500))
        assertEquals(2_500_000L, commentTime(2_500_000, 0))
    }

    @Test fun styleLimitsAndDefaultBottomVisibility() {
        val default = DanmuStyle()
        assertTrue(default.scrolling && default.top)
        assertFalse(default.bottom)
        val bounded = default.copy(
            maxLine = 50, speed = Float.NaN, sizeScale = -2f, alpha = 2f, stroke = 20,
            verticalGap = -3, horizontalGap = 900, reserve = 80,
        ).normalized()
        assertEquals(default.copy(maxLine = 15, sizeScale = 0.6f, stroke = 8, verticalGap = 0, horizontalGap = 80, reserve = 50), bounded)
        assertFalse(default.copy(top = false, bottom = true, alpha = 0.5f).requiresRebuild(default))
        assertTrue(default.copy(color = DanmuColor.GRADIENT).requiresRebuild(default))
        assertTrue(default.copy(horizontalGap = 8).requiresRebuild(default))
    }

    @Test fun typeFiltersAndSubtitleSpaceChangeTheDisplayer() {
        val view = PlayerDanmakuView(RuntimeEnvironment.getApplication())
        val context = DanmakuContext.create()
        val defaults = DanmuStyle()
        context.configureStyle(defaults, null, view, Typeface.DEFAULT)
        assertFalse(context.getFBDanmakuVisibility())
        val update = defaults.copy(top = false, bottom = true, scrolling = false, reserve = 20, merge = true)
        context.configureStyle(update, defaults, view, Typeface.DEFAULT)
        assertTrue(context.getFBDanmakuVisibility())
        assertFalse(context.getFTDanmakuVisibility())
        assertFalse(context.getR2LDanmakuVisibility())
        assertFalse(context.getL2RDanmakuVisibility())
        assertTrue(context.isDuplicateMergingEnabled)
        fun measure(): Int {
            view.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
            return view.measuredHeight
        }
        assertEquals(864, measure())
        context.configureStyle(defaults, update, view, Typeface.DEFAULT)
        assertEquals(1080, measure())
        assertTrue(context.getR2LDanmakuVisibility())
        assertFalse(context.getFBDanmakuVisibility())
    }

    private fun render(data: Danmu, color: DanmuColor): Pair<BaseDanmaku, BaseDanmaku> {
        val context = DanmakuContext.create()
        context.displayer.setSize(1920, 1080)
        context.displayer.setDensities(2f, 320, 2f)
        val parser = DanmakuXmlParser("invalid", cached = data, colorMode = color)
        val result = parser.setConfig(context).setDisplayer(context.displayer).setTimer(DanmakuTimer()).danmakus
        assertSame(data, parser.danmu)
        assertEquals(2, result.size())
        return result.first() to result.last()
    }

    @Test fun cachedRecolorRecreatesRenderObjectsAndPreservesOriginalData() {
        val feed = Danmu.fromXml(xml)
        val white = render(feed, DanmuColor.WHITE)
        assertEquals(Color.WHITE, white.first.textColor)
        assertEquals(Color.WHITE, white.second.textColor)
        val original = render(feed, DanmuColor.ORIGINAL)
        assertNotSame(white.first, original.first)
        assertEquals(Color.RED, original.first.textColor)
        assertEquals(Color.BLUE, original.second.textColor)
        assertEquals(1500L, original.first.time)
        assertEquals(6000L, original.second.time)
    }

    @Test fun extraWidthIsAppliedOnlyToMovingCommentsAndNeverAccumulates() {
        val (moving, pinned) = render(Danmu.fromXml(xml), DanmuColor.ORIGINAL)
        val paint = TextPaint().apply { textSize = 32f }
        val base = DanmuTextStuffer(0, false)
        val spaced = DanmuTextStuffer(40, true)
        base.measure(moving, paint, true)
        base.measure(pinned, paint, true)
        val width = moving.paintWidth
        val fixed = pinned.paintWidth
        repeat(2) {
            spaced.measure(moving, paint, true)
            spaced.measure(pinned, paint, true)
            assertEquals(width + 40f, moving.paintWidth, 0.01f)
            assertEquals(fixed, pinned.paintWidth, 0.01f)
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk = [35])
    fun gradientIsPaintedOnTheActualCommentCanvas() {
        val (moving, _) = render(Danmu.fromXml(xml), DanmuColor.GRADIENT)
        val stuffer = DanmuTextStuffer(0, true)
        val display = AndroidDisplayer()
        display.setCacheStuffer(stuffer)
        display.setSize(600, 130)
        display.setDensities(2f, 320, 2f)
        val bitmap = Bitmap.createBitmap(600, 130, Bitmap.Config.ARGB_8888)
        display.measure(moving, true)
        display.drawDanmaku(moving, Canvas(bitmap), 0f, 0f, true)
        val colors = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(colors, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        assertTrue(colors.any { Color.alpha(it) > 128 && Color.green(it) > Color.red(it) + 15 })
        assertTrue(colors.any { Color.alpha(it) > 128 && Color.red(it) > Color.green(it) + 15 })
    }

    @Test fun onlyBoundedInlineCommentFilesCanReplaceTheCurrentSource() {
        assertEquals(xml, DanmuFile.parse(("\uFEFF" + xml).byteInputStream()))
        assertEquals(json, DanmuFile.parse(json.byteInputStream()))
        assertNull(DanmuFile.parse("https://example.test/d.xml".byteInputStream()))
        assertNull(DanmuFile.parse("file:///data/file.xml".byteInputStream()))
        assertNull(DanmuFile.parse("<i><d p=\"bad\">x</d></i>".byteInputStream()))
        assertNull(DanmuFile.parse("""{"comments":[]}""".byteInputStream()))
        assertNull(DanmuFile.parse(ByteArray(8 * 1024 * 1024 + 1).inputStream()))
    }
}
