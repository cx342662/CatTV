package com.github.avbox.osc.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import com.github.avbox.osc.player.state.OpeningStyle
import kotlin.math.ceil

internal fun Modifier.posterTransition(style: OpeningStyle, progress: () -> Float): Modifier {
    if (style == OpeningStyle.Card) return turningCard(progress)
    if (style == OpeningStyle.Disc) return discMotion(progress)
    return graphicsLayer {
        alpha = 1f - progress().openingEase(.82f, .995f)
    }.drawWithCache {
        onDrawWithContent {
            val time = progress().coerceIn(0f, 1f)
            if (time <= 0f) drawContent()
            else if (time < 1f && size.minDimension > 0f) posterReel(time)
        }
    }
}

internal const val DiscHandoff = .30f

internal fun Modifier.discMotion(
    progress: () -> Float,
    source: Rect? = null,
    painter: Painter? = null,
    spin: (() -> Float)? = null,
    topAligned: Boolean = true,
): Modifier = drawWithCache {
    val mask = Path()
    val sheen = Brush.sweepGradient(
        0f to Color.Transparent, .10f to Color.Transparent, .14f to Color.White.copy(.19f),
        .18f to Color.Transparent, .60f to Color.Transparent, .65f to Color.White.copy(.17f),
        .69f to Color.Transparent, 1f to Color.Transparent,
    )
    val radius = size.minDimension * .23f
    val disc = Rect(Offset(size.width / 2f, size.height / 2f), radius)
    val start = source ?: Rect(Offset.Zero, size)
    onDrawWithContent {
        val t = progress().coerceIn(0f, 1f)
        if (t >= 1f || radius <= 0f) return@onDrawWithContent
        if (t <= 0f) {
            drawContent()
            return@onDrawWithContent
        }
        val gather = t.openingEase(0f, DiscHandoff)
        val frame = if (t >= DiscHandoff) disc else lerp(start, disc, gather)
        val corner = CornerRadius(frame.minDimension * .5f * gather)
        val dim = if (painter == null) 1f else t.openingEase(0f, .23f)
        drawRect(Color.Black, alpha = dim * (1f - t.openingEase(.34f, .52f)))
        val nearEdge = (center.x - radius - size.width * .045f).coerceAtLeast(0f)
        val distance = nearEdge * t.openingEase(.55f, .84f) +
            (center.x + radius + 2f - nearEdge) * t.openingEase(.82f, 1f)
        val turn = 18f * t.openingEase(.19f, DiscHandoff) +
            (spin?.invoke() ?: (t - DiscHandoff).coerceAtLeast(0f) * 175f)
        mask.reset()
        mask.addRoundRect(RoundRect(frame, corner))
        withTransform({ translate(-distance, 0f) }) {
            clipPath(mask) {
                if (painter != null) {
                    val intrinsic = painter.intrinsicSize
                    val original = if (intrinsic == Size.Unspecified || intrinsic.minDimension <= 0f) start.size else intrinsic
                    val zoom = maxOf(frame.width / original.width, frame.height / original.height)
                    val scaled = original * zoom
                    val y = if (topAligned) gather * .5f else .5f
                    withTransform({
                        rotate(turn, frame.center)
                        translate(frame.center.x - scaled.width / 2f, frame.top + (frame.height - scaled.height) * y)
                    }) {
                        with(painter) { draw(scaled, alpha = t.openingEase(0f, .075f)) }
                    }
                } else {
                    val zoom = maxOf(frame.width / size.width, frame.height / size.height)
                    withTransform({
                        rotate(turn, center)
                        scale(zoom, zoom, center)
                    }) { this@onDrawWithContent.drawContent() }
                }
                val vinyl = t.openingEase(.22f, DiscHandoff)
                if (vinyl > 0f) {
                    val lip = radius * .033f
                    drawCircle(Color.Black, radius - lip, alpha = .68f * vinyl, style = Stroke(width = 2f * lip))
                    repeat(5) {
                        drawCircle(Color.White, radius * (.77f + .036f * it), alpha = .13f * vinyl,
                            style = Stroke(width = (radius * .004f).coerceAtLeast(.7f)))
                    }
                    drawCircle(sheen, radius, alpha = vinyl)
                    drawCircle(Color.Black, radius * .164f, alpha = .47f * vinyl)
                    drawCircle(Color.White, radius * .128f, alpha = .65f * vinyl, style = Stroke(radius * .013f))
                    drawCircle(Color(0xFF08090C), radius * .114f, alpha = vinyl)
                }
            }
            drawRoundRect(Color.White, frame.topLeft, frame.size, corner,
                alpha = .42f * gather, style = Stroke((radius * .012f).coerceAtLeast(1f)))
        }
    }
}

private fun Modifier.turningCard(progress: () -> Float) = graphicsLayer {
    val t = progress()
    val shrink = t.openingEase(0f, .47f)
    val flip = t.openingEase(.31f, .94f)
    val scale = 1f - shrink * .34f - flip * .43f
    cameraDistance = size.width * 2.6f
    rotationY = -17f * shrink - 72f * flip
    rotationZ = -5f * shrink + 14f * flip
    translationX = size.width * (.41f * flip - .035f * shrink)
    translationY = -size.height * (.06f * shrink + .24f * flip)
    scaleX = scale
    scaleY = scale
    alpha = 1f - t.openingEase(.68f, .96f)
}.drawWithCache {
    val path = Path()
    val glint = Brush.linearGradient(
        listOf(Color.Transparent, Color.White.copy(.4f), Color.Transparent),
        Offset.Zero, Offset(size.width * .34f, size.width * .09f),
    )
    onDrawWithContent {
        val t = progress()
        if (t <= 0f) {
            drawContent()
            return@onDrawWithContent
        }
        if (t >= .96f || size.minDimension <= 0f) return@onDrawWithContent
        val edge = t.openingEase(0f, .24f)
        val radius = CornerRadius(size.minDimension * .062f * edge)
        path.reset()
        path.addRoundRect(RoundRect(Rect(Offset.Zero, size), radius))
        clipPath(path) {
            this@onDrawWithContent.drawContent()
            val x = (1.8f * t.openingEase(.1f, .78f) - .56f) * size.width
            withTransform({ translate(x, 0f) }) { drawRect(glint, size = Size(size.width * 2f, size.height)) }
        }
        drawRoundRect(Color(0xFFFFE6BD), cornerRadius = radius, alpha = .8f * edge,
            style = Stroke(size.minDimension * .008f))
    }
}

private fun ContentDrawScope.posterReel(t: Float) {
    val gather = t.openingEase(0f, .39f)
    val advance = t.openingEase(.22f, .68f)
    val exit = t.openingEase(.60f, 1f)
    val zoom = 1f - .47f * gather
    val width = size.width * zoom
    val height = size.height * zoom
    val band = size.minDimension * .07f * gather
    val pitch = width + band * .44f
    val slide = -pitch * (advance + .36f * exit)
    val stripTop = center.y - height / 2f
    val stripBottom = stripTop + height
    val shift = (size.height + height + 3f * band) * .5f * exit
    withTransform({
        translate(0f, shift)
        rotate(-4f * gather - 6f * exit, center)
    }) {
        drawRect(Color(0xFF09090C), Offset(-size.width, stripTop - band),
            Size(3f * size.width, height + 2f * band))
        for (cell in -1..3) {
            val offset = slide + cell * pitch
            if (kotlin.math.abs(offset) > size.width * 1.14f) continue
            val left = center.x + offset - width * .5f
            clipRect(left, stripTop, left + width, stripBottom) {
                withTransform({
                    translate(offset, 0f)
                    scale(zoom, zoom, center)
                }) {
                    this@posterReel.drawContent()
                }
                if (cell != 0) drawRect(Color(0xFF12131B), alpha = .32f * gather)
            }
        }
        if (gather > .01f) {
            val step = size.minDimension * .085f
            val hole = Size(step * .55f, band * .50f)
            val start = slide % step
            val count = ceil(size.width / step).toInt()
            for (i in -2..count + 2) {
                val x = start + step * i
                drawRoundRect(Color(0xFFFFEEDD), Offset(x, stripTop - band * .75f), hole, CornerRadius(band * .09f))
                drawRoundRect(Color(0xFFFFEEDD), Offset(x, stripBottom + band * .25f), hole, CornerRadius(band * .09f))
            }
        }
    }
}
