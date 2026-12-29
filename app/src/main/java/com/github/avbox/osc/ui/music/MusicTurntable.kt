package com.github.avbox.osc.ui.music

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import com.github.avbox.osc.ui.components.ImagePalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal fun musicBackdropTint(seed: Int?): Color {
    if (seed == null) return Color(0xFF464149)
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(seed, hsl)
    // Retain the cover hue, but keep white labels readable even over bright yellows.
    val saturation = hsl[1].coerceAtMost(.68f)
    var lightness = .29f + hsl[2] * .20f
    var tint = Color.hsl(hsl[0], saturation, lightness)
    while (tint.luminance() > .15f) {
        lightness -= .02f
        tint = Color.hsl(hsl[0], saturation, lightness)
    }
    return tint
}

@Composable
internal fun MusicBackdrop(
    cover: MusicCover?, wide: Boolean, expanded: Boolean, immersive: Boolean, angle: State<Float>,
) {
    val image = cover?.image
    val target by produceState(musicBackdropTint(null), image) {
        // Hold the last shade through a brief cache miss. Changing cover cancels stale work.
        if (image == null) delay(450)
        value = withContext(Dispatchers.Default) { musicBackdropTint(ImagePalette.seedOf(image)) }
    }
    val tint by animateColorAsState(target, tween(480), label = "coverTint")
    val glow = lerp(tint, Color.White, .33f)
    val edge = lerp(tint, Color.Black, .28f)
    Box(Modifier.fillMaxSize().background(glow)) {
        if (cover != null) {
            val area = if (wide) Modifier.fillMaxHeight().fillMaxWidth(.73f)
                else Modifier.fillMaxWidth().fillMaxHeight(.73f)
            val showPhoto = immersive && (!expanded || wide)
            Image(cover.painter, null, if (showPhoto) area else area.alpha(.68f).blur(9.dp),
                alignment = cover.cropAlignment, contentScale = ContentScale.Crop)
        }
        val shade = if (wide) Brush.horizontalGradient(
            0f to edge.copy(.20f), .28f to tint.copy(.03f), .53f to tint, 1f to edge,
        ) else Brush.verticalGradient(
            0f to edge.copy(.46f), .25f to glow.copy(.02f), .41f to tint.copy(.16f),
            .58f to tint, 1f to edge,
        )
        Spacer(Modifier.fillMaxSize().background(shade))
        // Rotate cached light pools on a separate layer. No artwork decode or composition per frame.
        Spacer(Modifier.fillMaxSize().graphicsLayer().drawWithCache {
            val radius = size.minDimension * .82f
            val pivot = if (wide) Offset(size.width * .58f, size.height / 2) else Offset(size.width / 2, size.height * .58f)
            val a = pivot + Offset(-radius * .53f, radius * .22f)
            val b = pivot + Offset(radius * .52f, -radius * .48f)
            val light = Brush.radialGradient(listOf(glow.copy(.28f), glow.copy(0f)), a, radius)
            val shadow = Brush.radialGradient(listOf(edge.copy(.40f), edge.copy(0f)), b, radius)
            onDrawBehind {
                rotate(angle.value, pivot) {
                    drawCircle(light, radius, a)
                    drawCircle(shadow, radius, b)
                }
            }
        })
        if (expanded) Spacer(Modifier.fillMaxSize().background(Color.Black.copy(.34f)))
    }
}

internal fun labelDiameterPx(coverWidth: Int, coverHeight: Int, disc: Int): Float =
    minOf(disc * .384f, minOf(coverWidth, coverHeight) * 1.35f).coerceAtLeast(0f)

@Composable
internal fun rememberRecordAngle(playing: Boolean): State<Float> {
    val angle = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playing) {
        if (playing) {
            var last = withInfiniteAnimationFrameNanos { it }
            while (true) {
                val now = withInfiniteAnimationFrameNanos { it }
                angle.floatValue = (angle.floatValue + (now - last).coerceAtMost(100_000_000L) * 360f / 24_000_000_000f) % 360f
                last = now
            }
        }
    }
    return angle
}

@Composable
internal fun MusicTurntable(cover: MusicCover?, playing: Boolean, angle: State<Float>, modifier: Modifier) {
    val arm = animateFloatAsState(if (playing) 13f else 0f, tween(480), label = "tonearm")
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val diameter = minOf(maxWidth * .775f, maxHeight * .86f, 460.dp)
        if (diameter < 68.dp) return@BoxWithConstraints
        Box(Modifier.size(diameter), contentAlignment = Alignment.Center) {
            GlassDisc()
            if (cover != null) {
                val density = androidx.compose.ui.platform.LocalDensity.current
                val edge = with(density) { labelDiameterPx(cover.width, cover.height, diameter.roundToPx()).toDp() }
                Image(cover.painter, null, Modifier.size(edge)
                    .graphicsLayer { rotationZ = angle.value }.clip(CircleShape)
                    .border(1.dp, Color.White.copy(.34f), CircleShape),
                    alignment = cover.cropAlignment, contentScale = ContentScale.Crop)
            }
            Tonearm(arm)
        }
    }
}

@Composable
private fun BoxScope.GlassDisc() {
    Spacer(Modifier.matchParentSize().drawWithCache {
        val r = size.minDimension / 2
        val shine = Color.White.copy(.52f)
        val light = Color.White.copy(.11f)
        val shadow = Color(0x20092E56)
        val sheen = Brush.sweepGradient(
            0f to light, .13f to shine, .22f to light, .37f to shadow, .51f to light,
            .62f to shine, .72f to light, .86f to shadow, 1f to light,
        )
        val centre = Brush.radialGradient(
            .39f to Color(0xFF0D1722), .49f to Color(0xFF10141D), .55f to Color.White.copy(.23f),
            .82f to Color.White.copy(.03f), 1f to Color(0x1864ABDC), radius = r,
        )
        val rim = Brush.sweepGradient(listOf(shadow, Color.White, light, Color.White, shadow))
        onDrawBehind {
            drawCircle(Color(0x10426386), r, center = center + Offset(0f, r * .024f))
            drawCircle(centre, r)
            drawCircle(sheen, r)
            val groove = Stroke(width = .35.dp.toPx())
            for (i in 52..99) {
                drawCircle(if (i % 4 == 0) Color.White.copy(.16f) else Color.White.copy(.08f),
                    r * i / 100f, style = groove)
            }
            drawCircle(rim, r - .5.dp.toPx(), style = Stroke(1.dp.toPx()))
            drawCircle(Color(0xFF11131D), r * .482f)
            for (i in 40..47) drawCircle(Color.White.copy(.09f), r * i / 100f, style = groove)
            drawCircle(Color(0xFF344358), r * .388f)
            drawCircle(light, r * .043f)
        }
    })
}

@Composable
private fun BoxScope.Tonearm(arm: State<Float>) {
    Canvas(Modifier.matchParentSize()) {
        val d = size.width
        val pivot = Offset(1.028f * d, .055f * d)
        val radius = d * .053f
        val metal = Brush.linearGradient(listOf(Color(0xFFB6CEE0), Color.White, Color(0xFFBDD5E4)),
            start = pivot - Offset(radius, radius), end = pivot + Offset(radius, radius))
        drawRoundRect(metal, pivot - Offset(.026f * d, .113f * d), Size(.052f * d, .214f * d), CornerRadius(.012f * d))
        rotate(arm.value, pivot) {
            val x = pivot.x
            val tip = Offset(x - d * .091f, d * .768f)
            val path = Path().apply {
                moveTo(x, pivot.y)
                lineTo(x, d * .61f)
                quadraticTo(x, d * .646f, x - d * .02f, d * .67f)
                lineTo(tip.x, tip.y)
            }
            drawPath(path, Color(0x300B3152), style = Stroke(.026f * d, cap = StrokeCap.Round))
            drawPath(path, Color(0xFFF2F8FF), style = Stroke(.017f * d, cap = StrokeCap.Round))
            rotate(35f, tip) {
                drawLine(Color.White, tip, tip + Offset(.060f * d, -.016f * d), .007f * d, StrokeCap.Round)
                drawRoundRect(Color(0xFFE4EEF7), tip - Offset(.023f * d, .064f * d),
                    Size(.046f * d, .114f * d), CornerRadius(.006f * d))
                drawRoundRect(Color.White, tip - Offset(.021f * d, .062f * d),
                    Size(.031f * d, .105f * d), CornerRadius(.005f * d))
            }
        }
        drawCircle(Color(0x23082543), radius * 1.13f, pivot + Offset(0f, .009f * d))
        drawCircle(metal, radius, pivot)
        drawCircle(Color.White, radius * .70f, pivot)
        drawCircle(Color(0xFFD9E7F2), radius * .6f, pivot, style = Stroke(.7.dp.toPx()))
    }
}
