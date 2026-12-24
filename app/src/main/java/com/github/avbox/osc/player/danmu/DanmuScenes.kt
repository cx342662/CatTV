package com.github.avbox.osc.player.danmu

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import com.github.avbox.osc.util.DanmuEffect
import com.github.avbox.osc.util.DanmuEffect.*
import kotlin.math.cos
import kotlin.math.sin

internal class DanmuScenes(private val glow: DanmuGlow) {
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private var phase = 0f
    private var intensity = 0f
    private var alpha = 1f

    private fun ink(rgb: Int, opacity: Float = 1f, stroke: Float = 0f): Paint {
        brush.color = rgb
        brush.alpha = (255 * alpha * opacity).toInt().coerceIn(0, 255)
        brush.style = if (stroke > 0) Paint.Style.STROKE else Paint.Style.FILL
        brush.strokeWidth = stroke
        return brush
    }

    fun draw(c: Canvas, mode: DanmuEffect, left: Float, right: Float, time: Float, power: Float, opacity: Float) {
        phase = time
        intensity = .23f + .77f * power
        alpha = opacity
        val l = left * 100
        val r = right * 100
        c.scale(.01f, .01f)
        when (mode) {
            FILM -> film(c, l, r)
            ARCADE -> arcade(c, l, r)
            SCROLL -> scroll(c, l, r)
            BUTTERFLY -> garden(c, l, r)
            KOI -> koi(c, l, r)
            FIREWORK -> festival(c, l, r)
            else -> Unit
        }
    }

    private fun film(c: Canvas, l: Float, r: Float) {
        c.drawRect(l - 14, 3f, r, 97f, ink(0x100e12, .87f))
        for (y in 0..1) {
            val top = 7f + 77 * y
            var x = l + 23 * (phase * 4 % 1)
            while (x < r - 15) {
                c.drawRoundRect(x, top, x + 14, top + 9, 1.7f, 1.7f, ink(0xffda97, .45f + intensity * .54f))
                x += 23
            }
        }
        val frame = c.save()
        c.translate(49f, 50f)
        c.rotate(-phase * 360)
        c.drawCircle(0f, 0f, 44f, ink(0x31232b))
        c.drawCircle(0f, 0f, 40f, ink(0xffce7d))
        c.drawCircle(0f, 0f, 35f, ink(0xfffae4, .95f, 2f))
        repeat(5) {
            c.drawCircle(0f, -22f, 10.4f, ink(0x352234))
            c.rotate(72f)
        }
        c.drawCircle(0f, 0f, 6f, ink(0x37253a))
        c.restoreToCount(frame)
        val x = l + (r - l) * phase
        glow.halo(c, x, 50f, minOf(33f, r - x), 48f, 0xffac42, alpha * intensity * .38f)
    }

    private fun arcade(c: Canvas, l: Float, r: Float) {
        val y = 49f + 7 * sin(TAU * phase)
        c.drawRect(l - 8, 13f, r + 4, 87f, ink(0x110e34, .76f))
        for (i in 0..1) {
            val edge = 9f + 82 * i
            val color = if (i == 0) 0x35f9ff else 0xf663e4
            c.drawRect(l, edge - 2, r, edge + 2, ink(color, intensity))
            val x = l + (r - l - 27) * ((phase + i * .5f) % 1)
            c.drawRect(x, edge - 5, x + 27, edge + 5, ink(color))
        }
        val flame = 12f + 21 * (phase * 7 % 1)
        c.drawRect(94f, y - 8, 94f + flame, y + 8, ink(0xff6940, intensity))
        c.drawRect(94f, y - 4, 102f + flame * .45f, y + 4, ink(0xfff893))
        for (row in SHIP.indices) {
            val line = SHIP[row]
            for (col in line.indices) {
                val rgb = when (line[col]) {
                    'x' -> 0xecfcff
                    'b' -> 0x47baff
                    'p' -> 0xee4aaa
                    else -> continue
                }
                val x = 5f + col * 9
                val top = y + (row - 4.5f) * 9
                c.drawRect(x, top, x + 9.2f, top + 9.2f, ink(rgb))
            }
        }
        for (i in 0..4) {
            val t = (phase * 2 + .21f * i) % 1
            val x = r + 12 + t * 71
            val top = 17f + (i * 37 % 67)
            c.drawRect(x, top, x + 8, top + 8, ink(if (i % 2 == 0) 0xff75bc else 0x58ffff, (1 - t) * intensity))
        }
    }

    private fun scroll(c: Canvas, l: Float, r: Float) {
        c.drawRect(l - 3, 8f, r + 3, 92f, ink(0x571823, .91f))
        c.drawRect(l, 10f, r, 90f, ink(0xffdb8d, .93f, 3f))
        for (i in 0..1) {
            val x = if (i == 0) l - 9 else r + 9
            c.drawRoundRect(x - 8, 1f, x + 8, 99f, 3f, 3f, ink(0xffc271))
            c.drawRect(x - 4, 6f, x, 94f, ink(0xfff3bb))
            for (end in 0..1) {
                val y = 11f + end * 78
                c.drawRect(x - 11, y - 6, x + 11, y + 6, ink(0xb03622))
                val side = if (i == 0) 1 else -1
                path.rewind()
                path.moveTo(x + side * 12, y)
                path.rLineTo(side * 22f, 0f)
                path.rLineTo(0f, if (end == 0) 9f else -9f)
                path.rLineTo(-side * 12f, 0f)
                path.rLineTo(0f, if (end == 0) 10f else -10f)
                c.drawPath(path, ink(0xffdf89, 1f, 3f))
            }
            val at = l + (r - l) * if (i == 0) phase else 1 - phase
            glow.halo(c, at, 11f + i * 78, 34f, 11f, 0xffb338, intensity * alpha)
            glow.gleam(c, at, 11f + i * 78, 21f, 10f, intensity * alpha)
        }
    }

    private fun garden(c: Canvas, l: Float, r: Float) {
        c.drawOval(l - 26, 7f, r + 23, 96f, ink(0x271436, .46f))
        path.rewind()
        path.moveTo(l - 22, 66f)
        path.cubicTo(l + 17, 123f, r - 14, 65f, r + 32, 78f)
        c.drawPath(path, ink(0xe19ffc, .85f, 3f))
        butterfly(c, 59f, 49f + 7 * sin(phase * TAU), 1f, phase)
        butterfly(c, r + 35, 39f + 13 * cos(phase * TAU), .62f, phase + .43f)
        for (i in 0..6) {
            val t = (phase + i * .618f) % 1
            val x = l + t * (r - l)
            val y = 83f + 6 * sin(t * TAU + i)
            glow.gleam(c, x, y, 6f, 8f, 4 * t * (1 - t) * alpha * intensity)
        }
    }

    private fun butterfly(c: Canvas, x: Float, y: Float, size: Float, t: Float) {
        val count = c.save()
        c.translate(x, y)
        c.scale(size, size)
        c.rotate(-12f + 7 * sin(t * TAU))
        val flap = .66f + .33f * sin(t * TAU * 3)
        for (sign in -1..1 step 2) {
            val side = c.save()
            c.scale(flap * sign, 1f)
            path.rewind()
            path.moveTo(0f, 6f)
            path.cubicTo(0f, -16f, 57f, -65f, 44f, -16f)
            path.quadTo(37f, 4f, 20f, 4f)
            path.cubicTo(54f, 14f, 14f, 53f, 0f, 6f)
            c.drawPath(path, ink(0x8a42f0))
            c.drawPath(path, ink(0xffc2ff, intensity, 3f))
            c.drawOval(13f, 6f, 27f, 21f, ink(0xff84c8))
            c.drawCircle(32f, -19f, 7f, ink(0x82faff))
            c.drawCircle(21f, -10f, 3.6f, ink(0xffffff))
            c.drawLine(0f, -8f, 12f, -24f, ink(0xffd9ec, 1f, 2f))
            c.restoreToCount(side)
        }
        c.drawOval(-4f, -12f, 4f, 21f, ink(0xffecda))
        c.restoreToCount(count)
    }

    private fun koi(c: Canvas, l: Float, r: Float) {
        c.drawRoundRect(l - 16, 14f, r + 9, 86f, 16f, 16f, ink(0x032f47, .62f))
        for (row in 0..1) {
            path.rewind()
            val start = l - 24
            val y = 83f + 7f * row
            for (i in 0..36) {
                val u = i / 36f
                val x = start + (r + 35 - start) * u
                val h = y + 5 * sin((3 * u - phase + row * .3f) * TAU)
                if (i == 0) path.moveTo(x, h) else path.lineTo(x, h)
            }
            c.drawPath(path, ink(if (row == 0) 0x58cfff else 0xb9ffff, intensity, 3f))
        }
        val y = 49f + 9 * sin(phase * TAU)
        val fin = 16 * cos(phase * TAU * 2)
        path.rewind()
        path.moveTo(68f, y)
        path.quadTo(91f, y - 5f, 120f, y + fin - 24f)
        path.quadTo(118f, y + fin, 102f, y + fin)
        path.quadTo(119f, y + fin, 122f, y + fin + 24f)
        path.close()
        c.drawPath(path, ink(0xff6536))
        c.drawOval(32f, y - 32, 68f, y + 32, ink(0xffac47))
        c.drawOval(7f, y - 23, 86f, y + 23, ink(0xfff5d9))
        c.drawOval(16f, y - 22, 46f, y + 8, ink(0xff451b))
        c.drawOval(52f, y - 8, 78f, y + 18, ink(0xff902e))
        c.drawCircle(21f, y, 5f, ink(0x1b2543))
        c.drawCircle(20f, y - 1, 1.9f, ink(0xffffff))
        for (i in 0..3) {
            val u = (phase + .25f * i) % 1
            val x = r + 20 + 10 * (i % 3) + 6 * sin(u * TAU)
            val h = 85 - 71 * u
            c.drawCircle(x, h, 4 + u * 7, ink(0xa7faff, (1 - u) * intensity, 2.5f))
        }
    }

    private fun festival(c: Canvas, l: Float, r: Float) {
        c.drawRoundRect(l - 16, 13f, r + 16, 87f, 7f, 7f, ink(0x1f1033, .59f))
        for (i in 0..1) {
            val t = (phase + .46f * i) % 1
            val x = if (i == 0) l - 50 else r + 50
            val rgb = if (i == 0) 0xff4188 else 0xffba23
            if (t < .2f) {
                val y = 89f - 210 * t
                glow.halo(c, x, y, 10f, 11f, rgb, alpha)
                c.drawLine(x, y, x, 96f, ink(rgb, intensity, 3f))
                glow.gleam(c, x, y, 8f, 9f, alpha)
                continue
            }
            val p = (t - .2f) / .8f
            val size = 43 * p * (2 - p)
            val fade = (1 - p * p) * intensity
            val y = 44 + 11 * p * p
            glow.halo(c, x, y, 45f, 44f, rgb, alpha * fade)
            val count = 8 + (intensity * 10).toInt()
            for (j in 0 until count) {
                val angle = j * TAU / count + i
                val radius = if (j % 2 == 0) size else size * .73f
                val dx = cos(angle) * radius
                val dy = sin(angle) * radius
                val tail = .4f + p * .59f
                c.drawLine(x + dx * tail, y + dy * tail, x + dx, y + dy, ink(rgb, fade, 3.4f))
                c.drawCircle(x + dx, y + dy, 2.7f, ink(0xfff5cb, fade))
            }
            glow.gleam(c, x, y, 26f, 24f, alpha * fade)
        }
    }

    private companion object {
        const val TAU = 6.2831855f
        val SHIP = arrayOf(
            ".......pp.", ".....xbb..", "....xbbxxx", "..xxxxxb..", "xxbbxxxbbx",
            "..xxxxxb..", "....xbbxxx", ".....xbb..", ".......pp.",
        )
    }
}
