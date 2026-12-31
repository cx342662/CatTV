package com.github.avbox.osc.ui.page

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** A looping show. Each cue marks the burst, with the rocket starting a little earlier. */
internal class HolidayFireworks(seed: Int = Random.nextInt(), compact: Boolean = false) {
    companion object {
        const val PERIOD_SECONDS = 36
    }

    private enum class Bloom(val life: Float, val fall: Float, val trail: Float, val count: Int) {
        PEONY(1.76f, .32f, .34f, 58),
        WILLOW(2.38f, .75f, .50f, 52),
        RING(1.52f, .21f, .22f, 42),
        POP(1.22f, .24f, .30f, 26)
    }

    private enum class Palette(val outer: Int, val inner: Int) {
        HONEY(0xffffb344.toInt(), 0xffffefad.toInt()),
        ROSE(0xffff547b.toInt(), 0xffffce66.toInt()),
        ICE(0xff4fdffc.toInt(), 0xffc6fff2.toInt()),
        IRIS(0xffb593ff.toInt(), 0xffff9fcc.toInt()),
        MINT(0xff4af5bd.toInt(), 0xffffe58e.toInt())
    }

    private class Cue(
        val time: Float, val x: Float, val y: Float, val scale: Float, val bloom: Bloom, val color: Palette,
        random: Random
    ) {
        val lead = .33f + scale * .23f + random.nextFloat() * .18f
        val drift = random.nextFloat() * .64f - .32f
        val breeze = random.nextFloat() * .40f - .2f
        val stretch = .91f + .18f * random.nextFloat()
    }

    // Fix the variation at scene creation so a shell never changes course mid-flight.
    private val random = Random(seed)
    private val cues = buildList {
        fun at(t: Float, x: Float, y: Float, scale: Float, bloom: Bloom, color: Palette) {
            add(Cue(t, x, y, scale, bloom, color, random))
            val second = when (color) {
                Palette.HONEY -> Palette.HONEY
                Palette.ICE -> Palette.ROSE
                Palette.ROSE -> Palette.IRIS
                Palette.IRIS -> Palette.MINT
                Palette.MINT -> Palette.ICE
            }
            add(Cue(t + PERIOD_SECONDS / 2f + random.nextFloat() * .22f - .11f,
                (1f - x + random.nextFloat() * .14f - .07f).coerceIn(.08f, .92f),
                y + random.nextFloat() * .04f - .02f, scale * (.90f + .12f * random.nextFloat()),
                bloom, second, random))
        }
        at(.10f, .78f, .31f, .78f, Bloom.PEONY, Palette.ROSE)
        at(.62f, .61f, .19f, .47f, Bloom.POP, Palette.HONEY)
        at(1.08f, .13f, .18f, .45f, Bloom.POP, Palette.IRIS)
        at(1.48f, .28f, .28f, 1.04f, Bloom.WILLOW, Palette.HONEY)
        at(2.06f, .78f, .36f, .54f, Bloom.RING, Palette.MINT)
        at(2.37f, .87f, .20f, .40f, Bloom.POP, Palette.HONEY)
        at(2.85f, .60f, .24f, .94f, Bloom.PEONY, Palette.IRIS)
        at(3.43f, .16f, .36f, .52f, Bloom.POP, Palette.ROSE)
        at(3.70f, .37f, .28f, .66f, Bloom.POP, Palette.HONEY)
        at(4.12f, .80f, .26f, .84f, Bloom.RING, Palette.ICE)
        at(4.66f, .21f, .24f, .48f, Bloom.POP, Palette.ROSE)
        at(5.02f, .48f, .21f, 1.13f, Bloom.WILLOW, Palette.HONEY)
        at(5.76f, .15f, .32f, .59f, Bloom.PEONY, Palette.MINT)
        at(6.05f, .88f, .35f, .54f, Bloom.POP, Palette.ROSE)
        at(6.43f, .32f, .22f, .47f, Bloom.POP, Palette.ICE)
        at(6.90f, .67f, .24f, 1.01f, Bloom.PEONY, Palette.ROSE)
        at(7.48f, .25f, .26f, .86f, Bloom.RING, Palette.HONEY)
        at(7.82f, .85f, .18f, .43f, Bloom.POP, Palette.MINT)
        at(8.22f, .54f, .35f, .56f, Bloom.POP, Palette.ICE)
        at(8.73f, .82f, .25f, .95f, Bloom.WILLOW, Palette.HONEY)
        at(8.93f, .36f, .18f, .46f, Bloom.POP, Palette.ROSE)
        at(9.30f, .18f, .33f, .72f, Bloom.PEONY, Palette.IRIS)
        at(9.96f, .42f, .21f, .93f, Bloom.PEONY, Palette.ICE)
        at(10.29f, .14f, .22f, .41f, Bloom.POP, Palette.HONEY)
        at(10.68f, .69f, .33f, .63f, Bloom.POP, Palette.HONEY)
        at(11.02f, .87f, .23f, .57f, Bloom.POP, Palette.ROSE)
        at(11.60f, .26f, .27f, 1.12f, Bloom.WILLOW, Palette.HONEY)
        at(11.98f, .73f, .35f, .56f, Bloom.POP, Palette.ICE)
        at(12.54f, .69f, .24f, .96f, Bloom.RING, Palette.IRIS)
        at(12.87f, .18f, .19f, .47f, Bloom.POP, Palette.ROSE)
        at(13.24f, .42f, .36f, .67f, Bloom.PEONY, Palette.MINT)
        at(13.77f, .13f, .24f, .49f, Bloom.POP, Palette.HONEY)
        at(14.30f, .84f, .30f, .77f, Bloom.PEONY, Palette.ROSE)
        at(14.75f, .56f, .21f, .65f, Bloom.RING, Palette.ICE)
        at(15.32f, .33f, .29f, .53f, Bloom.POP, Palette.ROSE)
        at(15.58f, .76f, .18f, .42f, Bloom.POP, Palette.HONEY)
        at(16.04f, .50f, .22f, 1.10f, Bloom.WILLOW, Palette.HONEY)
        at(16.12f, .12f, .36f, .48f, Bloom.POP, Palette.IRIS)
        at(16.21f, .90f, .35f, .44f, Bloom.POP, Palette.MINT)
        at(16.32f, .23f, .22f, .74f, Bloom.PEONY, Palette.ROSE)
        at(16.42f, .78f, .21f, .76f, Bloom.PEONY, Palette.ICE)
        at(16.56f, .67f, .37f, .40f, Bloom.POP, Palette.ROSE)
        at(16.82f, .26f, .38f, .49f, Bloom.POP, Palette.HONEY)
        at(17.46f, .70f, .27f, .82f, Bloom.RING, Palette.MINT)
    }

    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(0f, 0f, 1f,
            intArrayOf(0xfffffff0.toInt(), 0x99ffe19b.toInt(), 0x30ff942e, 0x00ff9329),
            floatArrayOf(0f, .09f, .38f, 1f), Shader.TileMode.CLAMP)
    }

    // Precompute the directions and reuse the native drawing buffers across every frame.
    private class Spray(bloom: Bloom, inner: Boolean, random: Random, compact: Boolean) {
        private val count = (if (inner) bloom.count / 2 else bloom.count) / (if (compact) 2 else 1)
        private val dx = FloatArray(count)
        private val dy = FloatArray(count)
        private val life = FloatArray(count)
        private val tail = Array(if (compact) 2 else 4) { FloatArray(count * 4) }
        private val distances = FloatArray(tail.size)
        private val drops = FloatArray(tail.size)
        private val heads = FloatArray(count * 2)
        private val glints = FloatArray(count * 8)
        private val dust = FloatArray(count * tail.size * 2)
        private val variation = FloatArray(count * tail.size)

        init {
            repeat(count) { i ->
                val ring = bloom == Bloom.RING
                val angle = (i + random.nextFloat() * if (ring) .16f else .75f) * 2 * PI / count
                val speed = when {
                    ring -> .97f + .04f * random.nextFloat()
                    bloom == Bloom.WILLOW -> .66f + .39f * random.nextFloat()
                    else -> .54f + .50f * random.nextFloat()
                } * if (inner) .49f else 1f
                dx[i] = cos(angle).toFloat() * speed
                val vertical = sin(angle).toFloat()
                dy[i] = if (bloom == Bloom.WILLOW) vertical * speed * .84f - .11f else vertical * speed
                life[i] = .62f + random.nextFloat() * .38f
            }
            for (i in variation.indices) variation[i] = random.nextFloat()
        }

        // Fast expansion decelerates, then gravity pulls the embers into arcs.
        private fun expansion(t: Float): Float {
            val s = 1f - t
            return 1f - s * s * s * s
        }

        fun draw(canvas: Canvas, paint: Paint, bloom: Bloom, color: Int, t: Float, unit: Float) {
            var live = 0
            var glitter = 0
            var dustSize = 0
            val fade = min(1f, (1f - t) * 2.6f)
            val radius = expansion(t)
            val drop = t * t * bloom.fall
            val span = min(t, bloom.trail * (.54f + .46f * t))
            for (k in tail.indices) {
                val time = t - span * (k + 1) / tail.size
                distances[k] = expansion(time)
                drops[k] = bloom.fall * time * time
            }
            for (i in 0 until count) {
                if (t >= life[i]) continue
                var x = dx[i] * radius
                var y = dy[i] * radius + drop
                heads[2 * live] = x
                heads[2 * live + 1] = y
                if (t > .17f && (i * 37 + (t * 23).toInt()) % 17 == 0) {
                    val size = unit * (1.7f + (i % 4) * .62f)
                    glints[glitter++] = x - size
                    glints[glitter++] = y
                    glints[glitter++] = x + size
                    glints[glitter++] = y
                    glints[glitter++] = x
                    glints[glitter++] = y - size
                    glints[glitter++] = x
                    glints[glitter++] = y + size
                }
                val offset = 4 * live++
                for (k in tail.indices) {
                    val line = tail[k]
                    line[offset] = x
                    line[offset + 1] = y
                    x = dx[i] * distances[k]
                    y = dy[i] * distances[k] + drops[k]
                    line[offset + 2] = x
                    line[offset + 3] = y
                    // Tiny detached embers drift down more slowly than the bright tips.
                    val jitter = variation[i * tail.size + k]
                    if (t > .07f && t < .78f && jitter > .15f) {
                        val q = jitter * .32f + .52f
                        dust[dustSize++] = x * q + (jitter - .5f) * .08f
                        dust[dustSize++] = y * q + t * jitter * .12f
                    }
                }
            }
            if (live == 0) return
            paint.color = color
            paint.alpha = (fade * 65).toInt()
            paint.strokeWidth = 3.9f * unit
            canvas.drawLines(tail[0], 0, live * 4, paint)
            for (k in tail.indices) {
                paint.alpha = ((206 - 54 * k) * fade).toInt()
                paint.strokeWidth = (1.02f - .17f * k) * unit
                canvas.drawLines(tail[k], 0, live * 4, paint)
            }
            paint.strokeWidth = 4.1f * unit
            paint.alpha = (102 * fade).toInt()
            canvas.drawPoints(heads, 0, live * 2, paint)
            if (dustSize > 0) {
                paint.color = 0xffffe398.toInt()
                paint.alpha = (144 * min(1f, (.78f - t) * 3f)).toInt()
                paint.strokeWidth = unit * .95f
                canvas.drawPoints(dust, 0, dustSize, paint)
            }
            paint.color = 0xfffffae4.toInt()
            paint.alpha = (248 * fade).toInt()
            paint.strokeWidth = unit * 1.58f
            canvas.drawPoints(heads, 0, live * 2, paint)
            paint.strokeWidth = unit * .76f
            canvas.drawLines(glints, 0, glitter, paint)
        }
    }

    private val outer = Bloom.entries.map { Spray(it, false, random, compact) }
    private val inner = Bloom.entries.map { Spray(it, true, random, compact) }

    private fun light(canvas: Canvas, x: Float, y: Float, radius: Float, alpha: Int) {
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(radius, radius)
        glow.alpha = alpha
        canvas.drawCircle(0f, 0f, 1f, glow)
        canvas.restore()
    }

    private fun launch(canvas: Canvas, cue: Cue, t: Float, unit: Float) {
        val fade = min(1f, t * 5f)
        val left = 1f - t
        val x = cue.drift * left * left
        val y = (.85f + .46f * left) * left
        stroke.color = 0xffffb951.toInt()
        repeat(10) { k ->
            val past = left + .028f * k
            val a = cue.drift * past * past
            val b = (.85f + .46f * past) * past
            stroke.alpha = ((210 - k * 20) * fade).toInt()
            stroke.strokeWidth = unit * (1.35f - .1f * k)
            canvas.drawLine(a, b, a + cue.drift * .057f * past, b + .028f * (.85f + .92f * past), stroke)
            canvas.drawPoint(a + unit * ((k * 7) % 9 - 4), b, stroke)
        }
        light(canvas, x, y, .12f, (233 * fade).toInt())
        stroke.color = 0xfffff4cf.toInt()
        stroke.alpha = (255 * fade).toInt()
        canvas.drawCircle(x, y, unit * 1.5f, stroke)
    }

    fun draw(canvas: Canvas, width: Float, height: Float, density: Float, seconds: Float) {
        if (width <= 0f || height <= 0f) return
        val base = min(width * .255f, height * .19f)
        val weight = (base * .012f).coerceIn(.82f * density, 1.65f * density)
        // Start inside the fan of small shells, including on the very first home frame.
        val clock = (seconds % PERIOD_SECONDS + 16.74f) % PERIOD_SECONDS
        for (i in cues.indices) {
            val cue = cues[i]
            val age = (clock + PERIOD_SECONDS - cue.time + cue.lead) % PERIOD_SECONDS - cue.lead
            if (age >= cue.bloom.life) continue
            val nearTitle = width > height && cue.x < .30f
            val radius = base * cue.scale * if (nearTitle) .9f else 1f
            val x = (width * cue.x).coerceIn(.84f * radius, width - .84f * radius)
            val y = maxOf(height * (if (nearTitle) min(cue.y, .28f) else cue.y), height * .048f + .86f * radius)
            val unit = weight * (.62f + .38f * cue.scale) / radius
            canvas.save()
            canvas.translate(x, y)
            canvas.scale(radius, radius)
            if (age < 0f) {
                launch(canvas, cue, 1f + age / cue.lead, unit)
            } else {
                val t = age / cue.bloom.life
                canvas.translate(cue.breeze * t * t, 0f)
                canvas.scale(cue.stretch, 1f)
                if (t < .52f) light(canvas, 0f, 0f, .26f + t, (172 * (1f - t / .52f)).toInt())
                outer[cue.bloom.ordinal].draw(canvas, stroke, cue.bloom, cue.color.outer, t, unit)
                if (t < .74f && cue.bloom != Bloom.POP) {
                    inner[cue.bloom.ordinal].draw(canvas, stroke, cue.bloom, cue.color.inner, t / .74f, unit * .88f)
                }
            }
            canvas.restore()
        }
    }
}
