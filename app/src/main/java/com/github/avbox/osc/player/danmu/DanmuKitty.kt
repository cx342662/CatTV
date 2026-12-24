package com.github.avbox.osc.player.danmu

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.abs
import kotlin.math.sin

internal class DanmuKitty(private val glow: DanmuGlow) {
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val face = Path().apply {
        moveTo(-40f, -5f)
        quadTo(-45f, -51f, -34f, -43f)
        lineTo(-13f, -29f)
        quadTo(0f, -32f, 13f, -29f)
        lineTo(34f, -43f)
        quadTo(45f, -51f, 40f, -5f)
        cubicTo(62f, 48f, -62f, 48f, -40f, -5f)
        close()
    }
    private val patch = Path().apply {
        moveTo(5f, -28f)
        quadTo(11f, -28f, 14f, -27f)
        lineTo(34f, -41f)
        quadTo(41f, -46f, 38f, -5f)
        quadTo(7f, -7f, 5f, -28f)
    }
    private val ear = Path().apply {
        moveTo(23f, -24f)
        lineTo(34f, -34f)
        lineTo(35f, -15f)
        close()
    }
    private val curve = Path()
    private var opacity = 1f

    private fun ink(rgb: Int, stroke: Float = 0f): Paint {
        brush.color = rgb
        brush.alpha = (opacity * 255).toInt().coerceIn(0, 255)
        brush.style = if (stroke > 0) Paint.Style.STROKE else Paint.Style.FILL
        brush.strokeWidth = stroke
        return brush
    }

    fun draw(c: Canvas, right: Float, phase: Float, power: Float, alpha: Float) {
        opacity = alpha * (.77f + .23f * power)
        val sway = sin(phase * 6.2831855f)
        val blink = ((abs(phase - .66f) - .016f) * 28f).coerceIn(0f, 1f)
        val save = c.save()
        c.scale(.01f, .01f)
        tail(c, right * 100f, sway, phase, power)
        glow.halo(c, 56f, 50f, 56f, 50f, 0xff6484, opacity * power)
        c.translate(56f, 51f + 2f * sway)
        val head = c.save()
        c.rotate(4f * sway)
        c.drawPath(face, ink(0xff9e60, 5f))
        c.drawPath(face, ink(CREAM))
        for (side in -1..1 step 2) {
            val half = c.save()
            c.scale(side.toFloat(), 1f)
            c.drawPath(patch, ink(if (side < 0) ORANGE else 0x665061))
            c.drawPath(ear, ink(0xff99a8))
            c.drawOval(22f, 9f, 36f, 16f, ink(0xffafb2))
            val h = 1.7f + 6.4f * blink
            c.drawOval(10.5f, 3f - h, 23f, 3f + h, ink(INK))
            if (blink > .55f) c.drawCircle(16f - 2f * side, 0f, 2.35f, ink(0xffffff))
            c.drawArc(-.8f, 5f, 10f, 16f, 0f, 180f, false, ink(INK, 2.7f))
            c.drawLine(34f, 6f, 49f, 3f, ink(INK, 2.3f))
            c.drawLine(35f, 12f, 48f, 16f, brush)
            c.restoreToCount(half)
        }
        c.drawOval(-3.5f, 6f, 3.5f, 11f, ink(0xdb6370))
        c.restoreToCount(head)
        for (side in -1..1 step 2) {
            val x = side * 23f
            val y = 31f + 4f * side * sway
            c.drawCircle(x, y, 10f, ink(ORANGE, 3f))
            c.drawCircle(x, y, 10f, ink(CREAM))
            c.drawOval(x - 5f, y - 2f, x + 5f, y + 5f, ink(0xff97a5))
        }
        c.restoreToCount(save)
    }

    private fun tail(c: Canvas, right: Float, sway: Float, phase: Float, power: Float) {
        c.translate(right, 0f)
        val tip = 53f + 16f * sway
        val y = 23f + 5f * sway
        curve.rewind()
        curve.moveTo(-2f, 63f)
        curve.cubicTo(35f, 97f, 75f + 20f * sway, 67f, tip + 20f, y + 16f)
        curve.quadTo(tip + 16f, y - 4f, tip, y)
        c.drawPath(curve, ink(0x9c5048, 23f))
        c.drawPath(curve, ink(ORANGE, 18f))
        c.drawLine(tip + 1f, y, tip + 7f, y, ink(CREAM, 18f))
        val light = opacity * (.32f + .68f * power)
        glow.halo(c, tip - 9f, y, 32f, 22f, 0xffaa21, light)
        glow.gleam(c, tip - 10f, y, 19f, 17f, light)
        for (i in 0..2) {
            val t = (phase * 2 + i / 3f) % 1f
            val x = 82f + 32f * t
            val sy = 58f - t * 43f + i * 9f
            val r = (4f + power * 6f) * 4f * t * (1f - t)
            glow.halo(c, x, sy, r * 1.65f, r * 1.65f, 0xff5785, light)
            glow.gleam(c, x, sy, r, r * 1.17f, light)
        }
        c.translate(-right, 0f)
    }

    private companion object {
        const val INK = 0x362236
        const val CREAM = 0xfff6e9
        const val ORANGE = 0xffa237
    }
}
