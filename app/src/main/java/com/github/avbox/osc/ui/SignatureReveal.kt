package com.github.avbox.osc.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import com.github.avbox.osc.player.state.OpeningStyle
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

// A mask only touches the composited opening poster. All geometry is local to the
// player, so a small preview and the full screen use exactly the same choreography.
internal fun Modifier.signatureReveal(
    style: OpeningStyle, accent: Color, progress: () -> Float,
) = drawWithCache {
    val paint = when (style) {
        OpeningStyle.Cat -> catSilhouette(size, accent)
        OpeningStyle.Aurora -> aurora(size, accent)
        OpeningStyle.Warp -> starFlight(size)
        OpeningStyle.Ink -> inkWash(size)
        OpeningStyle.Shutter -> aperture(size)
        else -> error("Not a signature opening")
    }
    onDrawWithContent {
        val t = progress()
        if (t >= 1f) return@onDrawWithContent
        drawContent()
        if (t > 0f && size.minDimension > 0f) paint(t)
    }
}

private typealias Reveal = DrawScope.(Float) -> Unit

private fun Float.pulse(rise: Float, fall: Float, end: Float = 1f) =
    openingEase(0f, rise) * (1f - openingEase(fall, end))

private fun catSilhouette(s: Size, accent: Color): Reveal {
    val cat = Path().apply {
        moveTo(0f, -.57f)
        cubicTo(.11f, -.57f, .24f, -.56f, .34f, -.53f)
        cubicTo(.50f, -.69f, .79f, -.96f, .87f, -.89f)
        cubicTo(.95f, -.82f, .89f, -.43f, .86f, -.28f)
        cubicTo(1.24f, .42f, .65f, .78f, 0f, .78f)
        cubicTo(-.65f, .78f, -1.24f, .42f, -.86f, -.28f)
        cubicTo(-.89f, -.43f, -.95f, -.82f, -.87f, -.89f)
        cubicTo(-.79f, -.96f, -.50f, -.69f, -.34f, -.53f)
        cubicTo(-.24f, -.56f, -.11f, -.57f, 0f, -.57f)
        close()
    }
    val whiskers = Path().apply {
        moveTo(1.01f, .04f)
        quadraticTo(1.21f, .01f, 1.43f, -.09f)
        moveTo(.99f, .18f)
        quadraticTo(1.24f, .20f, 1.35f, .27f)
    }
    val sparkle = Path().apply {
        moveTo(0f, -1f)
        quadraticTo(.08f, -.12f, .74f, 0f)
        quadraticTo(.08f, .12f, 0f, 1f)
        quadraticTo(-.08f, .12f, -.74f, 0f)
        quadraticTo(-.08f, -.12f, 0f, -1f)
    }
    val rim = Brush.linearGradient(
        listOf(Color(0xFFFF939D), Color(0xFFFFF5CD), lerp(accent, Color.White, .68f)),
        Offset(-.93f, -.45f), Offset(.93f, .45f),
    )
    val diagonal = hypot(s.width, s.height)
    val whiskerStroke = Stroke(.019f, cap = StrokeCap.Round)
    return { t ->
        val pop = t.openingEase(0f, .35f)
        val zoom = ((t - .32f) / .60f).coerceIn(0f, 1f)
        val radius = (s.minDimension * .34f * pop + diagonal * zoom * zoom).coerceAtLeast(.01f)
        val light = t.pulse(.16f, .50f, .81f)
        val width = min(.024f, s.minDimension * .0055f / radius)
        translate(center.x, s.height * (.65f - .13f * pop)) {
            rotate(-14f + 20f * pop - 7f * t.openingEase(.34f, .65f), Offset.Zero) {
                scale(radius, radius, Offset.Zero) {
                    drawPath(cat, Color.Black, blendMode = BlendMode.DstOut)
                    drawPath(cat, rim, alpha = light * .22f, style = Stroke(width * 4))
                    drawPath(cat, rim, alpha = light, style = Stroke(width))
                    val glint = t.pulse(.24f, .40f, .57f)
                    repeat(2) { i ->
                        scale(if (i == 0) 1f else -1f, 1f, Offset.Zero) {
                            drawPath(whiskers, Color(0xFFFFEACB), alpha = glint, style = whiskerStroke)
                            val star = glint * if (i == 0) .17f else .10f
                            translate(1.15f, if (i == 0) -.58f else .63f) {
                                if (star > 0f) scale(star, star, Offset.Zero) { drawPath(sparkle, Color(0xFFFFF3C7)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun aurora(s: Size, accent: Color): Reveal {
    val w = s.width
    val h = s.height
    val sheet = Path()
    val ribbon = Path()
    val colors = Brush.horizontalGradient(
        listOf(Color(0xFF6D98FA), Color(0xFF5AFFDA), Color(0xFFAEFFE5), Color(0xFF65CCFF),
            lerp(accent, Color(0xFFDDAAFF), .78f)), endX = w.coerceAtLeast(1f),
    )
    val fine = Stroke((s.minDimension * .0036f).coerceAtLeast(1f))
    val blur = Stroke(h * .034f)
    val bloom = Stroke(h * .081f)
    val trail = FloatArray(109)
    val random = Random(137)
    val lengths = FloatArray(100) { .045f + random.nextFloat() * .20f }
    return { t ->
        val height = h * (1.35f - 1.7f * t.openingEase(0f, .98f))
        val light = t.pulse(.23f, .72f, .94f)
        // The leading edge and two trailing waves change phase independently.
        for (layer in 2 downTo 0) {
            sheet.reset()
            // Keep the sides of the closed mask beyond the visible picture.
            for (i in -4..104) {
                val u = i * .01f
                val x = u * w
                val y = height + h * (
                    .114f * sin(u * 6.15f + 3.8f * t + layer * .62f) +
                    .042f * sin(u * 9.42f - 4f * t - layer * .36f) +
                    .14f * (u - .5f) - .047f * layer)
                if (i == -4) sheet.moveTo(x, y) else sheet.lineTo(x, y)
                if (layer == 1) trail[i + 4] = y
                if (layer == 0) {
                    if (i == -4) {
                        ribbon.reset()
                        ribbon.moveTo(x, y)
                    } else ribbon.lineTo(x, y)
                }
                if (layer == 0 && i in lengths.indices) {
                    val reach = h * lengths[i] * (.72f + .28f * sin(19f * u + 6f * t))
                    drawLine(colors, Offset(x, y), Offset(x + .032f * w, y - reach),
                        strokeWidth = w * .007f, alpha = .085f * light)
                }
            }
            if (layer == 0) {
                sheet.lineTo(w * 1.04f, h * 1.8f)
                sheet.lineTo(w * -.04f, h * 1.8f)
                sheet.close()
                drawPath(sheet, Color.Black, blendMode = BlendMode.DstOut)
                for (i in 104 downTo -4) ribbon.lineTo(i * .01f * w, trail[i + 4])
                ribbon.close()
                drawPath(ribbon, colors, alpha = .28f * light)
            }
            val strength = light / (1f + layer * .8f)
            drawPath(sheet, colors, alpha = .11f * strength, style = bloom)
            drawPath(sheet, colors, alpha = .29f * strength, style = blur)
            drawPath(sheet, colors, alpha = strength, style = fine)
        }
    }
}

private fun starFlight(s: Size): Reveal {
    val diagonal = hypot(s.width, s.height)
    val hole = Brush.radialGradient(
        0f to Color.White, .62f to Color.White, .83f to Color.White.copy(.60f),
        1f to Color.Transparent, center = Offset.Zero, radius = 1f,
    )
    val halo = Brush.radialGradient(
        0f to Color.Transparent, .57f to Color.Transparent, .72f to Color(0x7157B1FF),
        .88f to Color(0x355D55ED), 1f to Color.Transparent, center = Offset.Zero, radius = 1f,
    )
    val random = Random(501)
    val count = 124
    val rays = Array(count) {
        val angle = random.nextFloat() * 2f * PI.toFloat()
        Offset(cos(angle), sin(angle))
    }
    val depths = FloatArray(count) { random.nextFloat() }
    val palette = arrayOf(Color(0xFF96E5FF), Color(0xFFFEF1BB), Color(0xFFA5B8FF), Color.White)
    return { t ->
        val speed = t.pulse(.32f, .63f, .88f)
        val radius = (.92f * diagonal * t.openingEase(.035f, .99f)).coerceAtLeast(.01f)
        translate(center.x, center.y) {
            scale(radius, radius, Offset.Zero) {
                drawCircle(hole, 1f, Offset.Zero, blendMode = BlendMode.DstOut)
                drawCircle(halo, 1f, Offset.Zero, alpha = speed)
            }
            for (i in rays.indices) {
                val z = (depths[i] + t * .92f) % 1f
                val distance = diagonal * (.02f + .74f * z * z)
                if (distance > .66f * diagonal || distance < radius * .57f) continue
                val end = rays[i] * distance
                val start = end * (1f - (.04f + .42f * z) * speed)
                val tone = palette[i % palette.size]
                val width = (s.minDimension * (.0009f + .003f * z * z)).coerceAtLeast(.8f)
                val intensity = speed * (.25f + .75f * z) * z.openingEase(.04f, .22f) *
                    distance.openingEase(radius * .57f, radius * .95f)
                drawLine(tone, start, end, width * 3.6f, alpha = intensity * .18f)
                drawLine(tone, start, end, width, cap = StrokeCap.Round, alpha = intensity)
                drawCircle(Color.White, width * 1.12f, end, alpha = intensity)
            }
        }
    }
}

private fun inkWash(s: Size): Reveal {
    val w = s.width
    val h = s.height
    val random = Random(73)
    // Dry brush edges and drops stay fixed between frames. Mirrored strokes
    // travel in opposite directions and overlap like a single calligraphic line.
    val strokes = Array(3) { row ->
        val direction = if (row == 1) 1f else -1f
        val half = h * .31f
        fun slope(x: Float) = x * h * .17f * direction
        Path().apply {
            moveTo(-1.65f * w, slope(-1.65f) - half)
            for (n in 0..68) {
                val x = -1.65f + n * .021f
                lineTo(x * w, slope(x) - half + h * (.021f * random.nextFloat() + .022f * sin(x * 8f)))
            }
            for (n in 0..180) {
                val u = n / 90f - 1f
                val bristle = random.nextFloat()
                val x = -.20f * u * u + .028f * sin(u * 8f) - .012f * sin(u * 27f) -
                    bristle * bristle * bristle * .082f
                lineTo(x * w, slope(x) + u * half)
            }
            for (n in 68 downTo 0) {
                val x = -1.65f + n * .021f
                lineTo(x * w, slope(x) + half - h * (.022f * random.nextFloat() + .016f * cos(x * 11f)))
            }
            close()
        }
    }
    val drops = Array(54) { Offset(random.nextFloat(), random.nextFloat() * .58f - .29f) }
    val radii = FloatArray(drops.size) { .0015f + .017f * random.nextFloat().let { it * it } }
    val black = Color(0xFF101319)
    val gold = Color(0xFFFFD68F)
    val brush = Stroke(s.minDimension * .0017f)
    return { t ->
        for (i in strokes.indices) {
            val move = t.openingEase(i * .206f, .54f + i * .206f)
            if (move == 0f) continue
            val dir = if (i == 1) -1f else 1f
            val head = -.17f + 1.60f * move
            val y = h * (.11f + .39f * i)
            scale(dir, 1f, center) {
                for (n in drops.indices) {
                    val p = drops[(n + i * 7) % drops.size]
                    val onset = (head - p.x).openingEase(-.13f, -.015f)
                    if (onset <= 0f || head > p.x + .30f) continue
                    val at = Offset(p.x * w, y + h * (p.y - dir * .17f * (p.x - .5f)))
                    val r = radii[n] * s.minDimension * onset
                    drawCircle(if (n % 5 == 0) gold else black, r, at, alpha = onset * .85f)
                    if (n % 3 == 0) drawCircle(black, r * .78f, at, blendMode = BlendMode.DstOut)
                }
                translate(head * w, y - h * dir * .17f * (head - .5f)) {
                    val shape = strokes[i]
                    drawPath(shape, black, alpha = .83f)
                    translate(left = -.018f * w) {
                        drawPath(shape, gold, style = brush, alpha = .74f)
                    }
                    translate(left = -.033f * w) {
                        drawPath(shape, black, blendMode = BlendMode.DstOut)
                    }
                }
            }
        }
    }
}

private fun aperture(s: Size): Reveal {
    val reach = hypot(s.width, s.height).coerceAtLeast(1f)
    val edge = Path()
    val blade = Path()
    val turns = 8
    val step = PI.toFloat() * 2f / turns
    val normal = Offset(cos(step / 2), sin(step / 2))
    val left = Offset(normal.y, normal.x) * reach
    val right = Offset(-normal.y, normal.x) * reach
    val next = Offset(cos(step), sin(step))
    val sheen = Brush.linearGradient(
        0f to Color(0xCF091529), .025f to Color(0x930F1C31), .17f to Color(0x30305681),
        .46f to Color(0x203D4D66), 1f to Color(0x00091420),
        start = Offset.Zero, end = Offset(-normal.x, normal.y) * (reach * .66f),
    )
    val copper = Color(0xFFFFDAA4)
    val seam = (s.minDimension * .002f).coerceAtLeast(1f)
    return { t ->
        val open = t.openingEase(0f, .95f)
        val light = t.pulse(.19f, .62f, .93f)
        val radius = reach * .575f * open * (.72f + .28f * open)
        val side = Offset(radius, 0f)
        val tip = next * radius - side
        blade.reset()
        blade.moveTo(0f, 0f)
        blade.lineTo(left.x, left.y)
        blade.lineTo(tip.x + right.x, tip.y + right.y)
        blade.lineTo(tip.x, tip.y)
        blade.close()
        edge.reset()
        edge.moveTo(radius, 0f)
        for (i in 1 until turns) edge.lineTo(radius * cos(step * i), radius * sin(step * i))
        edge.close()
        translate(center.x, center.y) {
            rotate(59f * open - 28f, Offset.Zero) {
                drawPath(edge, Color.Black, blendMode = BlendMode.DstOut)
                repeat(turns) { i ->
                    rotate(360f * i / turns, Offset.Zero) {
                        translate(left = radius) {
                            drawPath(blade, sheen, alpha = light)
                            drawLine(Color.White, Offset.Zero, left, seam, alpha = .54f * light)
                            drawLine(copper, Offset.Zero, tip, seam * 5f, alpha = .13f * light)
                            drawLine(copper, Offset.Zero, tip, seam * 1.4f, alpha = .94f * light)
                        }
                    }
                }
            }
        }
    }
}
