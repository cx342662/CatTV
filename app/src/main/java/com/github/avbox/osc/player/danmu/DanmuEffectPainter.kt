package com.github.avbox.osc.player.danmu

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Path
import com.github.avbox.osc.util.DanmuEffect
import com.github.avbox.osc.util.DanmuEffect.*
import kotlin.math.PI
import kotlin.math.sin

internal const val EFFECT_INSET = .46f
internal val DanmuEffect.leading: Float
    get() = when (this) {
        FILM -> 0.77f
        ARCADE -> 1.34f
        SCROLL -> 0.28f
        BUTTERFLY -> 1.04f
        KOI -> 1.24f
        FIREWORK -> 0.92f
        CAT -> .96f
        BLOSSOM, PAW, HEART, STAR, SNOW, ORBIT -> .76f
        else -> 0f
    }

internal val DanmuEffect.trailing: Float
    get() = when (this) {
        METEOR, FLAME, ROCKET -> 2.24f
        ARCADE -> 0.85f
        SCROLL -> 0.28f
        BUTTERFLY -> 0.78f
        KOI -> 0.61f
        FIREWORK -> 0.92f
        CAT -> 1.14f
        BEAT, BUBBLE, PRISM -> .91f
        else -> 0f
    }

internal class DanmuEffectPainter {
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    private val glow = DanmuGlow()
    private val kitty by lazy(LazyThreadSafetyMode.NONE) { DanmuKitty(glow) }
    private val scenes by lazy(LazyThreadSafetyMode.NONE) { DanmuScenes(glow) }
    private val arrival = DanmuArrival(glow)
    private val tails = mutableMapOf<Int, LinearGradient>()
    private val palette = intArrayOf(0xff91a4, 0x57efbb, 0x78dfff, 0x979bff, 0xffab78, 0xff69b5)
    private var opacity = 1f
    private var power = 1f
    private var phase = 0f
    var accent = 0xffffff
        private set

    private fun ink(rgb: Int, alpha: Float = 1f, stroke: Float = 0f): Paint {
        brush.color = rgb
        brush.alpha = (255 * alpha * opacity).toInt().coerceIn(0, 255)
        brush.style = if (stroke > 0) Paint.Style.STROKE else Paint.Style.FILL
        brush.strokeWidth = stroke
        return brush
    }

    private fun pulse(shift: Float = 0f) = .5f + .5f * sin((phase + shift) * (2 * PI).toFloat())

    fun paint(
        canvas: Canvas, mode: DanmuEffect, width: Float, height: Float, ageMs: Long,
        strength: Int, alpha: Float, variant: Int = 0, top: Float = height * .66f,
        fall: Boolean = mode == DROP || mode == BLOSSOM, pivot: Float = width / 2,
    ): Boolean {
        if (height <= 0 || width <= 0 || ageMs < 0) return false
        if (mode == OFF || mode == MIX) return true
        power = strength / 100f
        opacity = alpha
        phase = ((ageMs % 1600L) / 1600f + (variant % 31) / 31f) % 1f
        val color = when (mode) {
            NEON -> 0x48fff1
            AURORA -> blend(0x6bffcb, 0xcd89ff, pulse())
            PRISM -> 0xa9f966
            ORBIT -> 0x96a6ff
            METEOR -> palette[(variant + 5) % palette.size]
            FLAME -> 0xff873e
            LIGHTNING -> 0x84caff
            ROCKET -> 0x82aaff
            DROP -> palette[variant % palette.size]
            BLOSSOM -> 0xffabc9
            SNOW -> 0xb4edff
            BUBBLE -> 0x67ffcd
            FILM -> 0xffd07a
            ARCADE -> 0x55f5fa
            SCROLL -> 0xffcf75
            BUTTERFLY -> 0xe099ff
            KOI -> 0x68e6ff
            FIREWORK -> 0xff89cb
            CAT -> 0xff9f7a
            PAW -> 0xffc079
            HEART -> 0xff6788
            STAR -> 0xffdf72
            BEAT -> 0xc08aff
            else -> 0xffffff
        }
        accent = color
        val dropletColor = if (mode == AURORA) 0x6bffcb else color
        if (fall && !arrival.begin(canvas, pivot, height, top, ageMs, dropletColor, alpha, power, width)) return false
        val save = canvas.save()
        canvas.scale(height, height)
        val left = mode.leading + .1f
        val right = width / height - mode.trailing - .1f
        when (mode) {
            FILM, ARCADE, SCROLL, BUTTERFLY, KOI, FIREWORK -> {
                scenes.draw(canvas, mode, left, right, phase, power, alpha)
                canvas.restoreToCount(save)
                return true
            }
            else -> Unit
        }
        val radius = if (mode == PRISM || mode == BEAT) .16f else .44f
        val light = if (mode == AURORA) 0x9541ff else glowColor(color)
        canvas.drawRoundRect(left, .09f, right, .91f, radius, radius, ink(0x050710, .71f))
        glow.tint(canvas, left, right, radius, light, alpha * power)
        canvas.drawRoundRect(left, .09f, right, .91f, radius, radius, ink(light, power * .22f, .17f))
        canvas.drawRoundRect(left, .09f, right, .91f, radius, radius, ink(light, power * .52f, .078f))
        canvas.drawRoundRect(left, .09f, right, .91f, radius, radius, ink(color, .54f + power * .46f, .033f))
        opacity = alpha * (.31f + .69f * power)
        shimmer(canvas, left, right, light, mode)
        when (mode) {
            CAT -> kitty.draw(canvas, right, phase, power, alpha)
            NEON, AURORA, DROP -> Unit
            LIGHTNING -> lightning(canvas, left, right, color, ageMs)
            METEOR, FLAME, ROCKET -> exhaust(canvas, right, color, mode)
            BEAT, PRISM, BUBBLE -> signal(canvas, right, color, mode)
            else -> {
                glow.halo(canvas, .43f, .5f, .57f, .49f, light, opacity * (.56f + .36f * pulse()))
                emblem(canvas, mode, color)
                glow.gleam(canvas, 0f, 0f, .24f, .27f, opacity * pulse(.12f))
            }
        }
        canvas.restoreToCount(save)
        return true
    }

    private fun blend(a: Int, b: Int, t: Float): Int {
        fun part(bit: Int) = (((a shr bit) and 255) * (1 - t) + ((b shr bit) and 255) * t).toInt() shl bit
        return part(16) or part(8) or part(0)
    }

    private fun shimmer(c: Canvas, l: Float, r: Float, light: Int, mode: DanmuEffect) {
        val span = (r - l - .82f).coerceAtLeast(0f)
        val reach = minOf((r - l) * .45f, .44f + power)
        val second = when (mode) {
            CAT -> 0xff4a99
            NEON, BEAT -> 0xff23ad
            ORBIT, LIGHTNING -> 0x892cff
            AURORA, DROP, PRISM -> 0x09ecff
            METEOR, FLAME, STAR -> 0xffad20
            else -> light
        }
        for (i in 0..1) {
            val u = (phase + .41f * i) % 1f
            val x = l + .41f + span * if (i == 0) u else 1 - u
            val y = if (i == 0) .102f else .898f
            val rgb = if (i == 0) light else second
            val strength = opacity * (4 * u * (1 - u))
            val w = minOf(x, r + .1f - x, reach)
            glow.halo(c, x, y, w, .12f, rgb, strength)
            glow.halo(c, x, if (i == 0) .19f else .81f, w * .76f, .19f, rgb, strength * .68f)
            glow.gleam(c, x, y, w * .81f, .046f, strength)
            glow.gleam(c, x, y, .135f, .117f, strength)
        }
        if (power < .4f) return
        val count = (power * 9).toInt()
        for (i in 0 until count) {
            val u = (phase + i * .618f) % 1f
            val x = l + .41f + span * u
            val y = if (i % 2 == 0) .165f else .835f
            val size = pulse(.31f * i)
            val a = opacity * size * size * 4 * u * (1 - u)
            if (a > .06f) glow.gleam(c, x, y, .087f * size, .12f * size, a)
        }
    }

    private fun lightning(c: Canvas, l: Float, r: Float, color: Int, age: Long) {
        val flash = age % 1420L
        val burst = (1f - flash / 670f).coerceAtLeast(0f)
        val step = (age % 1600 / 80).toInt()
        val end = l + .45f + (r - l - .84f) * (.35f + .65f * pulse(.29f))
        val start = (end - 2.24f).coerceAtLeast(l + .13f)
        val intensity = .38f + .62f * burst
        glow.halo(c, end, .19f, minOf(.89f, r - end + .09f), .53f, 0x1751ff, opacity * intensity)
        path.rewind()
        path.moveTo(start, .12f)
        for (i in 1..12) {
            val noise = (step * 47 + i * 17 + i * i * 7) % 31
            val x = start + (end - start) * i / 12f
            val y = .1f - (.09f + .26f * burst) * noise / 31f
            path.lineTo(x, y)
            if ((i == 4 || i == 9) && power > .4f) {
                path.rLineTo(-.17f, -.13f)
                path.rLineTo(.07f, -.05f)
                path.lineTo(x - .22f, y - .16f - burst * .21f)
                path.moveTo(x, y)
            }
        }
        path.lineTo(end - .065f, .16f)
        path.lineTo(end + .074f, .11f)
        path.lineTo(end - .036f, .29f)
        c.drawPath(path, ink(0x5320ff, .25f * intensity, .23f))
        c.drawPath(path, ink(0x176cff, .55f * intensity, .123f))
        c.drawPath(path, ink(color, intensity, .065f))
        c.drawPath(path, ink(0xffffff, intensity, .029f))
        glow.gleam(c, end, .11f, .37f, .3f, intensity * opacity)
    }

    private fun exhaust(c: Canvas, x: Float, color: Int, mode: DanmuEffect) {
        c.translate(x, .5f)
        val length = (1.28f + power * .84f) * (.89f + .11f * pulse())
        val light = glowColor(color)
        val core = when (mode) {
            FLAME -> 0xffda34
            ROCKET -> 0x24eaff
            else -> color
        }
        glow.halo(c, length * .45f, 0f, length * .6f, .34f + power * .16f, light, opacity * .96f)
        for (i in -1..1) {
            val side = i.toFloat()
            val reach = if (i == 0) length else length * (.63f + .28f * pulse(side * .3f))
            val y = if (mode == ROCKET) side * .163f else side * .111f
            val bend = when (mode) {
                ROCKET -> y
                FLAME -> side * .27f + .25f * (pulse(.24f * side) - .5f)
                else -> side * .14f + .16f * (pulse(.38f * side) - .5f)
            }
            val radius = when {
                mode == ROCKET -> .052f
                i == 0 -> .147f
                else -> .063f
            }
            path.rewind()
            path.moveTo(0f, y - radius)
            when (mode) {
                FLAME -> {
                    val curl = .21f * side + .094f * sin(phase * 18.84956f + side)
                    path.cubicTo(.34f * reach, curl - .19f, .42f * reach, y + .1f, reach, bend)
                    path.quadTo(.66f * reach, bend + .12f, .38f * reach, y + .05f)
                    path.quadTo(.19f * reach, curl + .23f, 0f, y + radius)
                }
                ROCKET -> {
                    path.lineTo(reach * .84f, y - radius * .62f)
                    path.lineTo(reach, y)
                    path.lineTo(reach * .84f, y + radius * .62f)
                    path.lineTo(0f, y + radius)
                }
                else -> {
                    path.cubicTo(.29f * reach, y - radius * 1.4f, .59f * reach, bend - radius * .28f, reach, bend)
                    path.cubicTo(.6f * reach, bend + radius * .36f, .31f * reach, y + radius * 1.3f, 0f, y + radius)
                }
            }
            path.close()
            ink(0xffffff)
            brush.shader = tails.getOrPut(core) {
                LinearGradient(0f, 0f, 2.1f, 0f, intArrayOf(0xffffffff.toInt(), core or 0xff000000.toInt(),
                    light or 0xad000000.toInt(), light), floatArrayOf(0f, .28f, .67f, 1f), Shader.TileMode.CLAMP)
            }
            c.drawPath(path, brush)
            brush.shader = null
        }
        glow.halo(c, .12f, 0f, .64f, .42f, core, opacity)
        if (mode == ROCKET) {
            for (i in -1..1) glow.gleam(c, .3f, i * .163f, .53f, .062f, opacity)
        } else {
            glow.gleam(c, .14f, 0f, .63f, .312f, opacity)
            glow.gleam(c, .47f, 0f, .83f, .071f, opacity)
        }
        for (i in 0 until (4 + power * 16).toInt()) {
            val t = (phase * 3 + i * .618f) % 1f
            val xx = .19f + t * 1.91f
            val y = (.11f + (i % 7) * .024f + .21f * t) * if (i % 2 == 0) -1 else 1
            val a = (1 - t) * (1 + t)
            if (i % 4 == 0) glow.gleam(c, xx, y, .124f, .096f * a, opacity * a)
            else c.drawLine(xx - .119f * a, y, xx, y, ink(if (i % 3 == 0) 0xffffff else core, a, .038f * a))
        }
    }

    private fun signal(c: Canvas, x: Float, color: Int, mode: DanmuEffect) {
        glow.halo(c, x + .4f, .5f, .63f, .49f, glowColor(color), opacity * (.42f + .35f * pulse()))
        for (i in 0..3) {
            val at = x + .19f + i * .19f
            val p = pulse(.29f * i)
            when (mode) {
                BEAT -> {
                    val h = .07f + p * .32f
                    c.drawLine(at, .5f - h, at, .5f + h, ink(color, 1f, .105f))
                }
                PRISM -> c.drawLine(at - .06f, .74f, at + .08f, .26f, ink(color, .2f + .8f * p, .088f))
                else -> {
                    val t = (phase + .33f * i) % 1f
                    val y = .84f - t * .69f
                    val r = .056f + .082f * p
                    c.drawCircle(at, y, r, ink(color, .9f - .5f * t, .03f))
                    c.drawCircle(at - .025f, y - .025f, .022f, ink(0xffffff))
                }
            }
        }
    }

    private fun emblem(c: Canvas, mode: DanmuEffect, color: Int) {
        c.translate(.42f, .5f)
        val scale = .87f + .13f * pulse()
        c.scale(scale, scale)
        when (mode) {
            BLOSSOM, SNOW -> {
                val petals = if (mode == BLOSSOM) 5 else 6
                c.rotate(phase * 360 / petals)
                repeat(petals) {
                    if (mode == BLOSSOM) c.drawOval(-.135f, -.39f, .135f, -.015f, ink(color))
                    else {
                        c.drawLine(0f, 0f, 0f, -.39f, ink(color, 1f, .045f))
                        c.drawLine(-.099f, -.29f, 0f, -.185f, brush)
                        c.drawLine(.099f, -.29f, 0f, -.185f, brush)
                    }
                    c.rotate(360f / petals)
                }
                c.drawCircle(0f, 0f, .092f, ink(0xfff6cf))
            }
            HEART -> {
                path.rewind()
                path.moveTo(0f, .33f)
                path.cubicTo(-.74f, -.15f, -.2f, -.55f, 0f, -.19f)
                path.cubicTo(.2f, -.55f, .74f, -.15f, 0f, .33f)
                c.drawPath(path, ink(color))
                c.drawCircle(-.18f, -.17f, .049f, ink(0xfff2ee))
            }
            PAW -> {
                c.rotate(24 * pulse() - 12)
                c.drawOval(-.24f, -.036f, .24f, .29f, ink(color))
                for (i in 0..3) c.drawCircle(-.271f + .18f * i, if (i in 1..2) -.225f else -.104f, .08f, brush)
            }
            ORBIT -> {
                c.rotate(-28f)
                c.drawCircle(0f, 0f, .235f, ink(color))
                c.drawOval(-.43f, -.13f, .43f, .13f, ink(0xe2eeff, 1f, .037f))
                c.drawCircle(.8f * pulse() - .4f, .12f * (2 * pulse(.25f) - 1), .067f, ink(0xffd99a))
            }
            STAR -> {
                c.rotate(90f * phase)
                path.rewind()
                path.moveTo(0f, -.41f)
                path.quadTo(.046f, -.052f, .4f, 0f)
                path.quadTo(.046f, .052f, 0f, .41f)
                path.quadTo(-.046f, .052f, -.4f, 0f)
                path.quadTo(-.046f, -.052f, 0f, -.41f)
                c.drawPath(path, ink(color))
            }
            else -> Unit
        }
    }
}
