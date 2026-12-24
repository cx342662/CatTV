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
import com.github.avbox.osc.util.DanmuEffect
import com.github.avbox.osc.util.DanmuEffects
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

    @Test fun effectsAreOptInBoundedStableAndRebuildOnlyForLayout() {
        val base = DanmuStyle()
        val mix = DanmuEffects(DanmuEffect.MIX, 100)
        val active = base.copy(effects = mix)
        assertFalse(base.effects.enabled)
        assertEquals(DanmuEffect.OFF, DanmuEffect.stored("unknown"))
        assertEquals(DanmuEffects(chance = 5, strength = 100), DanmuEffects(chance = -1, strength = 900).normalized())
        assertTrue(active.requiresRebuild(base))
        assertFalse(active.copy(effects = mix.copy(strength = 30)).requiresRebuild(active))
        assertTrue(active.copy(effects = mix.copy(chance = 20)).requiresRebuild(active))
        val sequence = (0..1023).map { mix.select(1000L, it) }
        assertEquals(DanmuEffect.presets.toSet(), sequence.toSet())
        assertEquals(sequence, (0..1023).map { mix.select(1000L, it) })
        val few = mix.copy(chance = 20)
        assertTrue((0..1023).count { few.select(1000L, it) != DanmuEffect.OFF } in 150..260)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk = [35])
    fun allEffectsDrawInBoundsAndFollowTheCommentTimer() {
        val display = AndroidDisplayer()
        display.setSize(640, 144)
        display.setDensities(2f, 320, 2f)
        val bitmap = Bitmap.createBitmap(640, 144, Bitmap.Config.ARGB_8888)
        val frame = Canvas(bitmap)
        val sheet = Bitmap.createBitmap(1040, (DanmuEffect.presets.size + 1) / 2 * 102, Bitmap.Config.ARGB_8888)
        sheet.eraseColor(0xff101624.toInt())
        val canvas = Canvas(sheet)
        val snapshots = mutableSetOf<Int>()
        DanmuEffect.presets.forEachIndexed { i, mode ->
            val (item, _) = render(Danmu.fromXml(xml.replace("moving", "CatTV 这段好精彩")), DanmuColor.WHITE)
            display.setCacheStuffer(DanmuTextStuffer(0, false, DanmuEffects(mode, 100)))
            display.measure(item, true)
            val width = item.paintWidth
            display.measure(item, true)
            assertEquals(width, item.paintWidth, .01f)
            fun snapshot(age: Long): Int {
                item.timer.update(item.time + age)
                bitmap.eraseColor(Color.TRANSPARENT)
                display.drawDanmaku(item, frame, 8f, 8f, false)
                val pixels = IntArray(640 * 144)
                bitmap.getPixels(pixels, 0, 640, 0, 0, 640, 144)
                assertTrue(mode.name, pixels.any { Color.alpha(it) > 150 })
                assertFalse(mode.name, pixels.indices.any { Color.alpha(pixels[it]) > 0 &&
                    (it % 640 > 10 + item.paintWidth || it / 640 > 10 + item.paintHeight) })
                return pixels.contentHashCode()
            }
            val first = snapshot(115L)
            val second = snapshot(830L)
            assertNotEquals(mode.name, first, second)
            assertEquals(second, snapshot(830L))
            assertTrue(mode.name, snapshots.add(second))
            val x = (i % 2) * 520f + 42f
            val y = (i / 2) * 102f
            canvas.drawBitmap(bitmap, x, y + 11f, null)
        }
        System.getenv("CATTV_UI_SCREENSHOT_DIR")?.let { dir ->
            java.io.File(java.io.File(dir).apply { mkdirs() }, "danmu-effects.png").outputStream().use {
                sheet.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk = [35])
    fun dropFallsAboveTheLaneBeforeTheWholeCapsuleExpandsAroundIt() {
        val (moving, _) = render(Danmu.fromXml(xml), DanmuColor.WHITE)
        val display = AndroidDisplayer()
        display.setSize(1000, 300)
        display.setDensities(2f, 320, 2f)
        display.setCacheStuffer(DanmuTextStuffer(0, false, DanmuEffects(DanmuEffect.DROP, 100)))
        display.measure(moving, true)
        val bitmap = Bitmap.createBitmap(1000, 300, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val pixels = IntArray(1000 * 300)
        val h = moving.paintHeight
        val speed = (1000 + moving.paintWidth) / moving.getDuration()
        val delay = ((minOf(moving.paintWidth / 2, 180f) + .34f * h) / speed).toLong()
        fun bounds(ms: Long): android.graphics.Rect {
            bitmap.eraseColor(Color.TRANSPARENT)
            val age = delay + ms
            moving.timer.update(moving.time + age)
            display.drawDanmaku(moving, canvas, 1000f - age * speed, 120f, false)
            bitmap.getPixels(pixels, 0, 1000, 0, 0, 1000, 300)
            val rect = android.graphics.Rect()
            for (i in pixels.indices) {
                if (Color.alpha(pixels[i]) > 100) rect.union(i % 1000, i / 1000, i % 1000 + 1, i / 1000 + 1)
            }
            return rect
        }
        assertTrue(bounds(-50).isEmpty)
        val high = bounds(135)
        val low = bounds(285)
        assertTrue(high.width() in 1..h.toInt() && high.bottom < 120)
        assertTrue(low.centerY() > high.centerY() && low.centerX() < high.centerX())
        val impact = bounds(400)
        val expanded = bounds(850)
        assertTrue(expanded.top >= 120 && expanded.width() > impact.width())
        assertTrue(expanded.width() > moving.paintWidth * .85f)
        assertEquals(high, bounds(135))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk = [35])
    fun strengthLightsUpTheDropTrailAndMeteorWithoutLeavingLightOnTheNextFrame() {
        val painter = DanmuEffectPainter()
        val bitmap = Bitmap.createBitmap(300, 250, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.translate(0f, 200f)
        val pixels = IntArray(300 * 250)
        fun draw(mode: DanmuEffect, power: Int, opacity: Float = 1f): Int {
            bitmap.eraseColor(Color.TRANSPARENT)
            val save = canvas.save()
            painter.paint(canvas, mode, 300f, 50f, 265L, power, opacity, top = 200f)
            canvas.restoreToCount(save)
            bitmap.getPixels(pixels, 0, 300, 0, 0, 300, 250)
            return pixels.indices.count {
                val inEffect = if (mode == DanmuEffect.DROP) it / 300 < 65 else it % 300 > 192
                inEffect && Color.alpha(pixels[it]) > 36
            }
        }
        for (mode in listOf(DanmuEffect.DROP, DanmuEffect.METEOR)) {
            val low = draw(mode, 10)
            val previous = pixels.contentHashCode()
            assertTrue(mode.name, draw(mode, 100) > low + 60)
            draw(mode, 100, 0f)
            assertTrue(pixels.all { it == 0 })
            draw(mode, 10)
            assertEquals(previous, pixels.contentHashCode())
        }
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
