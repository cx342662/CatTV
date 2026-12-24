package com.github.avbox.osc.player.danmu

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.SparseArray

internal class DanmuGlow {
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG)
    private val lights = SparseArray<RadialGradient>()
    private val glass = SparseArray<LinearGradient>()
    private val star = Path().apply {
        moveTo(0f, -1f)
        quadTo(.08f, -.08f, 1f, 0f)
        quadTo(.08f, .08f, 0f, 1f)
        quadTo(-.08f, .08f, -1f, 0f)
        quadTo(-.08f, -.08f, 0f, -1f)
        close()
    }

    fun halo(c: Canvas, x: Float, y: Float, rx: Float, ry: Float, rgb: Int, alpha: Float) {
        if (alpha < .004f || rx <= 0f || ry <= 0f) return
        brush.shader = lights[rgb] ?: RadialGradient(
            0f, 0f, 1f, intArrayOf(rgb or 0xff000000.toInt(), rgb or 0xb8000000.toInt(),
                rgb or 0x42000000, rgb), floatArrayOf(0f, .22f, .58f, 1f), Shader.TileMode.CLAMP,
        ).also { lights.put(rgb, it) }
        brush.alpha = (255 * alpha).toInt().coerceAtMost(255)
        val save = c.save()
        c.translate(x, y)
        c.scale(rx, ry)
        c.drawCircle(0f, 0f, 1f, brush)
        c.restoreToCount(save)
    }

    fun gleam(c: Canvas, x: Float, y: Float, rx: Float, ry: Float, alpha: Float) {
        if (alpha < .004f || rx <= 0f || ry <= 0f) return
        brush.shader = null
        brush.color = 0xffffffff.toInt()
        brush.alpha = (255 * alpha).toInt().coerceAtMost(255)
        val save = c.save()
        c.translate(x, y)
        c.scale(rx, ry)
        c.drawPath(star, brush)
        c.restoreToCount(save)
    }

    fun tint(c: Canvas, l: Float, r: Float, radius: Float, rgb: Int, alpha: Float) {
        brush.shader = glass[rgb] ?: LinearGradient(
            0f, .09f, 0f, .91f, intArrayOf(rgb or 0xae000000.toInt(), rgb or 0x16000000,
                0x12020314, rgb or 0x30000000, rgb or 0xc8000000.toInt()),
            floatArrayOf(0f, .23f, .55f, .84f, 1f), Shader.TileMode.CLAMP,
        ).also { glass.put(rgb, it) }
        brush.alpha = (255 * alpha).toInt().coerceIn(0, 255)
        c.drawRoundRect(l, .09f, r, .91f, radius, radius, brush)
    }
}

internal fun glowColor(rgb: Int): Int {
    val red = rgb shr 16
    val green = rgb shr 8 and 255
    val blue = rgb and 255
    val low = minOf(red, green, blue)
    val range = maxOf(red, green, blue) - low
    if (range == 0) return rgb
    fun channel(v: Int) = 12 + (v - low) * 243 / range
    return (channel(red) shl 16) or (channel(green) shl 8) or channel(blue)
}
