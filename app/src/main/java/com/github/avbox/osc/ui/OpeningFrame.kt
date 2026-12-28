package com.github.avbox.osc.ui

import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.github.avbox.osc.player.state.OpeningStyle
import kotlin.math.roundToInt

private val Pearl = Color(0xFFFFF7E9)
private val Gold = Color(0xFFFFD399)

/** All foreground elements share the same clock, both here and in the settings preview. */
@Composable
internal fun OpeningFrame(
    style: OpeningStyle, title: String, episode: String, logo: Painter?, message: String,
    elapsedMs: () -> Float, reveal: () -> Float, artwork: @Composable () -> Unit,
) {
    if (style == OpeningStyle.Original) return
    val focus = style == OpeningStyle.Focus
    val density = LocalDensity.current.density
    val blur = remember(density, focus) {
        if (focus && Build.VERSION.SDK_INT >= 31) {
            List(12) { i ->
                val radius = (i + 1) * density
                BlurEffect(radius, radius, TileMode.Clamp)
            }
        } else emptyList()
    }
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().filmMask(style.id, MaterialTheme.colorScheme.primary, reveal)
        .background(Brush.linearGradient(listOf(Color(0xFF212837), Color(0xFF090D16))))) {
        Box(Modifier.matchParentSize().graphicsLayer {
            val ms = elapsedMs()
            val opening = reveal().openingEase()
            val drift = 1f - 1f / (1f + ms * .00055f)
            val scale = 1f + .084f * drift + (if (focus) .115f else .032f) * opening
            scaleX = scale
            scaleY = scale
            translationX = -size.width * .012f * drift
            if (blur.isNotEmpty()) {
                val strength = reveal().openingEase(.02f, .79f)
                renderEffect = blur.getOrNull((strength * blur.size).roundToInt() - 1)
            }
        }) { artwork() }
        Box(Modifier.matchParentSize().graphicsLayer {
            alpha = if (style.posterMotion) 1f - reveal().openingEase(0f, .21f) else 1f
        }.openingShade())
        val compact = maxHeight < 245.dp
        val portrait = maxHeight > maxWidth
        val base = minOf(maxHeight.value * .119f, maxWidth.value * .084f).coerceIn(18f, 52f)
        val line = remember(episode, title) { episode.trim().takeUnless { it == title }.orEmpty() }
        val typeShadow = remember { Shadow(Color.Black.copy(.68f), Offset(0f, 2f), 8f) }
        Column(
            Modifier.align(Alignment.BottomStart).displayCutoutPadding()
                .padding(start = maxWidth * .069f, bottom = maxHeight * (if (portrait) .125f else .115f))
                .fillMaxWidth(if (portrait) .89f else .69f)
                .graphicsLayer {
                    val ms = elapsedMs()
                    val fade = reveal().openingEase(.01f, if (style.posterMotion) .18f else .45f)
                    val settle = ms.openingEase(0f, 610f)
                    translationY = size.height * (.075f * (1f - settle) - .085f * fade)
                    alpha = (1f - fade) * (.73f + .27f * settle)
                },
            verticalArrangement = Arrangement.spacedBy((base * .29f).dp),
        ) {
            if (line.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width((base * .67f).dp).height(1.dp).background(Gold))
                    Spacer(Modifier.width((base * .26f).dp))
                    Text(line, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = Gold, style = TextStyle(fontSize = (base * .38f).coerceIn(10f, 16f).sp,
                            fontWeight = FontWeight.Medium, letterSpacing = .13.em, shadow = typeShadow))
                }
            }
            if (logo != null) {
                Image(logo, title, contentScale = ContentScale.Fit, alignment = Alignment.CenterStart,
                    modifier = Modifier.fillMaxWidth(.76f).height((base * 2.05f).dp))
            } else if (title.isNotBlank()) {
                Text(title, color = Pearl, maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis,
                    style = TextStyle(fontWeight = FontWeight.Bold, fontSize = base.sp, lineHeight = (base * 1.13f).sp,
                        letterSpacing = .055.em, shadow = typeShadow))
            }
            OpeningLight(elapsedMs, Modifier.width((base * 4.35f).dp).height(7.dp))
            if (message.isNotBlank()) {
                Text(message, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.graphicsLayer { alpha = elapsedMs().openingEase(760f, 1120f) },
                    style = TextStyle(fontSize = (base * .32f).coerceIn(10f, 14f).sp,
                        letterSpacing = .055.em, shadow = typeShadow), color = Pearl.copy(.82f))
            }
        }
    }
}

private fun Modifier.openingShade() = drawWithCache {
    val corner = Brush.radialGradient(
        0f to Color(0xD10A0C11), .38f to Color(0x930A0C11), 1f to Color(0x000A0C11),
        center = Offset(0f, size.height * .87f), radius = (size.width * .73f).coerceAtLeast(1f),
    )
    val shading = Brush.verticalGradient(
        0f to Color(0x4D02040A), .35f to Color(0x0602040A), .68f to Color(0x2702040A),
        1f to Color(0xB303050A),
    )
    onDrawBehind {
        drawRect(shading)
        drawRect(corner)
    }
}

@Composable
private fun OpeningLight(elapsedMs: () -> Float, modifier: Modifier) {
    Canvas(modifier) {
        val phase = elapsedMs() % 2150f / 2150f
        val x = size.width * phase.openingEase()
        val strength = phase.openingEase(.01f, .21f) * (1f - phase.openingEase(.73f, .98f))
        val y = center.y
        val start = Offset(x, y)
        val radius = size.width * .23f
        val width = 1.dp.toPx()
        drawLine(Pearl.copy(.28f), Offset(0f, y), Offset(size.width, y), strokeWidth = width)
        if (strength > 0f && radius > 0f) {
            val a = Offset((x - radius * 1.55f).coerceAtLeast(0f), y)
            val b = Offset((x + radius * .55f).coerceAtMost(size.width), y)
            val light = Brush.horizontalGradient(listOf(Gold.copy(0f), Pearl, Gold.copy(0f)), a.x, b.x)
            drawLine(light, a, b, strokeWidth = width, alpha = strength)
            val halo = Brush.radialGradient(listOf(Gold.copy(.7f), Gold.copy(0f)), start, size.height)
            drawCircle(halo, size.height, start, alpha = strength)
            drawCircle(Pearl, width * 1.45f, start, alpha = strength)
        }
    }
}
