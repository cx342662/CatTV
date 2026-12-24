package com.github.avbox.osc.player.danmu

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.sqrt

internal fun visibleAge(age: Long, roomPx: Float, distancePx: Float, durationMs: Long): Long {
    if (distancePx <= 0 || durationMs <= 0) return age
    return minOf(age, (roomPx / distancePx * durationMs).toLong())
}

internal class DanmuArrival(private val glow: DanmuGlow) {
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ribbon = Path()
    private val body = Path().apply {
        moveTo(0f, -.74f)
        cubicTo(-.048f, -.41f, -.312f, -.184f, -.302f, .026f)
        cubicTo(-.292f, .397f, .292f, .397f, .302f, .026f)
        cubicTo(.312f, -.184f, .048f, -.41f, 0f, -.74f)
        close()
    }
    private val fills = mutableMapOf<Int, RadialGradient>()

    fun begin(
        canvas: Canvas, x: Float, height: Float, top: Float, age: Long,
        color: Int, alpha: Float, strength: Float, width: Float,
    ): Boolean {
        if (age < 0) return false
        val distance = (top / height + .84f).coerceIn(1.05f, 6f)
        val duration = (sqrt(distance) * 197f).toLong()
        val after = age - duration
        if (after >= 480) return true
        val t = (age.toFloat() / duration).coerceAtMost(1f)
        val offset = distance * (1 - t * (.21f + .79f * t))
        val save = canvas.save()
        canvas.translate(x, .5f * height)
        canvas.scale(height, height)
        val light = glowColor(color)
        if (after < 130) {
            val fade = (after / 130f).coerceAtLeast(0f)
            val stretch = 1 + .16f * t - .93f * fade
            canvas.translate(0f, -offset)
            trail(canvas, light, alpha * (1 - fade), t, strength)
            drawDrop(canvas, color, alpha * (1 - fade), stretch, fade, strength)
        }
        if (after >= 0) {
            val room = minOf(x, width - x) / height
            splash(canvas, light, color, alpha, strength, after / 480f, room)
        }
        canvas.restoreToCount(save)
        if (after < 64) return false
        if (after < 280) {
            val p = after / 280f
            val ease = 1 - p
            val sx = 1 - ease * ease * (.92f - .45f * p)
            val sy = if (p < .54f) .56f + .88f * p else 1 + .08f * ease
            canvas.scale(sx, sy, x, height * .5f)
        }
        return true
    }

    private fun trail(c: Canvas, light: Int, alpha: Float, t: Float, power: Float) {
        val lightness = alpha * (.22f + .78f * power)
        val reach = .62f + t * (.55f + 1.24f * power)
        glow.halo(c, 0f, -.48f * reach, .29f, .54f * reach, light, .88f * lightness)
        glow.halo(c, 0f, -.05f, .43f + .42f * power, .55f, light, .98f * lightness)
        brush.style = Paint.Style.STROKE
        for (i in -1..1) {
            val dx = i * .16f
            ribbon.rewind()
            ribbon.moveTo(dx, -.16f)
            ribbon.cubicTo(dx * 1.65f, -.59f, -dx, -reach * .63f, dx * .88f, -reach)
            brush.color = light
            brush.alpha = (lightness * 94).toInt()
            brush.strokeWidth = if (i == 0) .078f else .036f
            c.drawPath(ribbon, brush)
            brush.color = 0xffffffff.toInt()
            brush.alpha = (lightness * 188).toInt()
            brush.strokeWidth = if (i == 0) .026f else .012f
            c.drawPath(ribbon, brush)
        }
        for (i in 0 until (13 * power).toInt()) {
            val u = (t * 1.6f + i * .618f) % 1f
            val xx = (.13f + .24f * u) * if (i % 2 == 0) -1 else 1
            val y = -.17f - reach * u
            val r = (.047f + (i % 3) * .033f) * (1 - u)
            glow.gleam(c, xx, y, r, r * 1.44f, lightness * (1 - u * u))
        }
    }

    private fun drawDrop(c: Canvas, color: Int, alpha: Float, stretch: Float, fade: Float, power: Float) {
        val save = c.save()
        c.scale(.96f + fade * .92f, stretch)
        brush.style = Paint.Style.FILL
        brush.color = color
        brush.alpha = (48f * power * alpha).toInt()
        c.drawCircle(0f, -.02f, .35f, brush)
        brush.shader = fills.getOrPut(color) {
            val base = color or 0xff000000.toInt()
            val edge = glowColor(color) or 0xff000000.toInt()
            RadialGradient(.015f, .057f, .319f, intArrayOf(
                0xfffcffff.toInt(), base, edge, base,
            ), floatArrayOf(0f, .46f, .78f, 1f), Shader.TileMode.CLAMP)
        }
        brush.alpha = (251 * alpha).toInt()
        c.drawPath(body, brush)
        brush.shader = null
        brush.color = 0xffffffff.toInt()
        brush.alpha = (238 * alpha).toInt()
        c.drawOval(-.22f, -.1f, -.16f, .034f, brush)
        c.drawCircle(.135f, .125f, .025f, brush)
        brush.style = Paint.Style.STROKE
        brush.strokeWidth = .022f
        brush.alpha = (193 * alpha).toInt()
        c.drawPath(body, brush)
        glow.gleam(c, -.19f, -.068f, .23f, .185f, alpha * power)
        c.restoreToCount(save)
    }

    private fun splash(
        c: Canvas, light: Int, color: Int, alpha: Float, power: Float, p: Float, room: Float,
    ) {
        val fade = alpha * (1 - p) * (.28f + .72f * power)
        val radius = (room - .14f).coerceIn(.25f, 2.6f)
        val wave = 1 - (1 - p) * (1 - p) * (1 - p)
        val spread = minOf(radius, .21f + wave * radius)
        val yRing = -.31f * wave
        glow.halo(c, 0f, yRing, spread + .12f, .49f, light, fade)
        glow.gleam(c, 0f, yRing, spread, .29f, fade)
        for (sign in -1..1 step 2) {
            val x = (spread - .1f) * sign
            val r = minOf(.48f, room - spread + .1f)
            glow.halo(c, x, yRing, r, .43f, light, fade)
            glow.gleam(c, x, yRing, r, .23f, fade)
        }
        brush.style = Paint.Style.STROKE
        brush.strokeWidth = .034f
        brush.color = color
        brush.alpha = (244 * fade).toInt()
        val h = .089f + .324f * wave
        c.drawOval(-spread, yRing - h, spread, yRing + h, brush)
        brush.alpha = (95 * fade).toInt()
        brush.strokeWidth = .099f
        c.drawOval(-spread, yRing - h, spread, yRing + h, brush)
        brush.style = Paint.Style.FILL
        for (i in 0 until (4 + power * 14).toInt()) {
            val sign = if (i % 2 == 0) -1 else 1
            val arc = (i / 2 * .618f) % 1f
            val reach = .31f + .68f * ((i * .379f) % 1f)
            val u = (p * (1f + .52f * reach)).coerceAtMost(1f)
            val x = sign * spread * reach
            val y = .05f - (2.04f + arc * 4.2f) * u * (1 - u)
            val a = fade * (1 - u)
            val r = .086f * (1 - u)
            if (i % 3 == 0) {
                glow.halo(c, x, y, .13f, .19f, light, a)
                glow.gleam(c, x, y, .13f, .16f, a)
            } else {
                brush.alpha = (255 * a).toInt()
                c.drawCircle(x, y, r, brush)
                glow.gleam(c, x, y, r, r * 1.4f, a)
            }
        }
    }
}
