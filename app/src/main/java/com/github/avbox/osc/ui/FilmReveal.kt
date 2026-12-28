package com.github.avbox.osc.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import com.github.avbox.osc.player.state.OpeningStyle
import kotlin.math.PI
import kotlin.math.sin

internal fun Float.openingEase(from: Float = 0f, to: Float = 1f): Float {
    val t = ((this - from) / (to - from)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

internal fun Modifier.filmMask(
    style: Int, accent: Color = Color(0xFFA89BF4), progress: () -> Float,
): Modifier = when (val effect = OpeningStyle.stored(style)) {
    OpeningStyle.Original -> this
    OpeningStyle.Disc, OpeningStyle.Card, OpeningStyle.Reel -> posterTransition(effect, progress)
    OpeningStyle.Cinema -> isolateReveal(progress).screenAperture(progress)
    OpeningStyle.Leak -> isolateReveal(progress).filmLeak(progress)
    OpeningStyle.Focus -> graphicsLayer { alpha = 1f - progress().openingEase(.05f, .94f) }
    OpeningStyle.Curtain, OpeningStyle.Tiles, OpeningStyle.Iris, OpeningStyle.Blinds ->
        legacyMask(style) { FastOutSlowInEasing.transform(progress()) }
    else -> isolateReveal(progress).signatureReveal(effect, accent, progress)
}

// Use an isolated layer only during the reveal. Erasing affects the poster, never the player surface.
private fun Modifier.isolateReveal(progress: () -> Float) = graphicsLayer {
    val t = progress()
    compositingStrategy = if (t > 0f && t < 1f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    alpha = 1f - t.openingEase(.76f, 1f)
}

// The opening grows from the optical centre, with a soft edge rather than a hard rectangle.
private fun Modifier.screenAperture(progress: () -> Float) = drawWithCache {
    val h = size.height
    val w = size.width
    val feather = (h * .135f).coerceAtLeast(1f)
    val cut = Brush.verticalGradient(listOf(Color.Transparent, Color.White), endY = feather)
    val glow = Brush.verticalGradient(
        0f to Color(0x00FFCD8B), .42f to Color(0x55FFE0BA), .52f to Color(0x91FFF6DA),
        .61f to Color(0x33FBC680), 1f to Color(0x00FFD59E), endY = feather,
    )
    val ray = Brush.horizontalGradient(
        listOf(Color.Transparent, Color(0x70FDD4A2), Color(0xEDFFF9DC), Color(0x70FDD4A2), Color.Transparent)
    )
    onDrawWithContent {
        val t = progress()
        if (t >= 1f) return@onDrawWithContent
        drawContent()
        if (t <= 0f) return@onDrawWithContent
        val opening = t.openingEase(.02f, .92f)
        val radius = opening * (h / 2f + feather)
        val light = t.openingEase(0f, .18f) * (1f - t.openingEase(.18f, .64f))
        fun DrawScope.edge() {
            translate(top = h * .5f - radius) {
                drawRect(cut, size = Size(w, radius), blendMode = BlendMode.DstOut)
                if (light > 0f) {
                    drawRect(glow, size = Size(w, minOf(radius, feather)), alpha = .52f * light)
                    val y = minOf(radius, feather * .52f)
                    drawRect(ray, Offset(0f, y), Size(w, (h * .002f).coerceAtLeast(1f)), alpha = light * .76f)
                }
            }
        }
        edge()
        scale(1f, -1f, center) { edge() }
    }
}

private fun Modifier.filmLeak(progress: () -> Float) = drawWithCache {
    val w = size.width
    val h = size.height
    val band = (w * .68f).coerceAtLeast(1f)
    val start = Offset(0f, .5f * h)
    val end = start + Offset(band, .13f * band)
    val dissolve = Brush.linearGradient(
        0f to Color.White, .20f to Color.White.copy(.95f), .72f to Color.White.copy(.2f),
        1f to Color.Transparent, start = start, end = end,
    )
    val tint = Brush.linearGradient(
        0f to Color(0x00FFE2AC), .21f to Color(0x30FFE9B6), .46f to Color(0x7CFDA544),
        .62f to Color(0x6CED5A2B), 1f to Color(0x00A40D05), start = start, end = end,
    )
    val radius = maxOf(w * .46f, h * .62f).coerceAtLeast(1f)
    val flare = Brush.radialGradient(
        0f to Color(0xEBFFFAD8), .19f to Color(0xB7FFCE78), .5f to Color(0x66F87335),
        1f to Color(0x00F4411E), center = Offset.Zero, radius = radius,
    )
    onDrawWithContent {
        val t = progress()
        if (t >= 1f) return@onDrawWithContent
        drawContent()
        if (t <= 0f) return@onDrawWithContent
        val slope = h * .085f
        val x = -band * 1.04f - slope + (w + band * 1.04f + slope * 2f) * t.openingEase(0f, .96f)
        val strength = sin(PI.toFloat() * t)
        translate(left = x) {
            drawRect(dissolve, Offset(-x, 0f), size, blendMode = BlendMode.DstOut)
            drawRect(tint, Offset(-x, 0f), size, alpha = strength)
        }
        translate(left = x + band * .43f, top = h * (.88f - .87f * t)) {
            scale(.68f, 1.35f, Offset.Zero) {
                drawRect(flare, Offset(-radius, -radius), Size(radius * 2f, radius * 2f), alpha = strength * .82f)
            }
        }
    }
}

private fun Modifier.legacyMask(style: Int, progress: () -> Float) = drawWithCache {
    val mask = Path()
    val w = size.width
    val h = size.height
    val cols = if (w > h) 16 else 10
    val rows = if (w > h) 10 else 16
    val dx = w / cols
    val dy = h / rows
    onDrawWithContent {
        val t = progress()
        if (t <= 0f) drawContent()
        else if (t < 1f) {
            mask.reset()
            if (style == 1) {
                val edge = .64f * t
                mask.moveTo(0f, 0f)
                mask.lineTo(w * (.64f - edge), 0f)
                mask.lineTo(w * (.36f - edge), h)
                mask.lineTo(0f, h)
                mask.close()
                mask.moveTo(w, 0f)
                mask.lineTo(w * (.64f + edge), 0f)
                mask.lineTo(w * (.36f + edge), h)
                mask.lineTo(w, h)
                mask.close()
            } else if (style == 3) {
                mask.fillType = PathFillType.EvenOdd
                mask.addRect(Rect(0f, 0f, w, h))
                mask.addOval(Rect(Offset(w * .5f, h * .5f), kotlin.math.hypot(w, h) * .505f * t))
            } else if (style == 4) {
                for (index in 0 until rows) {
                    val delay = index * .32f / rows
                    val opening = ((t - delay) / .68f).coerceIn(0f, 1f)
                    if (opening >= 1f) continue
                    val inset = dy * opening * .5f
                    mask.addRect(Rect(0f, index * dy + inset, w, (index + 1) * dy - inset))
                }
            } else {
                for (y in 0 until rows) for (x in 0 until cols) {
                    val offset = x.toFloat() / cols * .45f + ((x * 37 + y * 13) % 19) * .012f
                    val fade = ((t - offset) / .32f).coerceIn(0f, 1f)
                    if (fade == 1f) continue
                    val rx = dx * fade * .5f
                    val ry = dy * fade * .5f
                    mask.addRoundRect(RoundRect(x * dx + rx, y * dy + ry, (x + 1) * dx - rx,
                        (y + 1) * dy - ry, CornerRadius(minOf(rx, ry) * .55f)))
                }
            }
            clipPath(mask) { this@onDrawWithContent.drawContent() }
        }
    }
}
