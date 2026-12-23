package com.github.avbox.osc.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.util.posterMotionPreference
import com.github.avbox.osc.util.PosterEffect
import com.github.avbox.osc.util.PosterMotion
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal val LocalPosterEffect = staticCompositionLocalOf<PosterEffect?> { null }

@Composable
internal fun rememberPosterEntrance(
    automatic: PosterMotion,
    preference: PosterEffect = LocalPosterEffect.current ?: posterMotionPreference(),
): PosterEntrance {
    val played = rememberSaveable { mutableStateOf(false) }
    return remember(automatic, preference) {
        val style = if (preference.style == PosterMotion.Auto) automatic else preference.style
        PosterEntrance(style, preference.durationMs, played)
    }
}

internal class PosterEntrance(
    private val style: PosterMotion,
    private val durationMs: Int,
    private val played: MutableState<Boolean>,
) {
    // Keep the one-shot flag on the page, outside grids recreated by sorting or filtering.
    @Composable
    fun bind(grid: LazyGridState, count: Int, headers: Int = 1): PosterAnimation? {
        var pending by remember(grid) { mutableStateOf(style != PosterMotion.Off && !played.value) }
        if (!pending || count == 0) return null
        val animation = remember(grid) { PosterAnimation(grid, style, headers, count) }
        val scrolling = grid.isScrollInProgress
        LaunchedEffect(grid, scrolling) {
            played.value = true
            try {
                if (!scrolling && grid.firstVisibleItemIndex == 0 && grid.firstVisibleItemScrollOffset == 0 &&
                    coroutineContext[MotionDurationScale]?.scaleFactor != 0f
                ) {
                    animation.play(durationMs)
                }
            } finally {
                pending = false
            }
        }
        return animation
    }
}

private const val MAX_FLYING = 12

private fun Float.phase(from: Float, until: Float) = ((this - from) / (until - from)).coerceIn(0f, 1f)
private fun Float.smooth() = this * this * (3f - 2f * this)
private fun Float.out() = 1f - (1f - this) * (1f - this) * (1f - this)
private fun polar(angle: Float) = Offset(cos(angle), sin(angle))

internal class PosterAnimation(
    private val grid: LazyGridState,
    private val style: PosterMotion,
    private val headers: Int,
    private val count: Int,
) {
    private val clock = Animatable(0f)
    private val orbit get() = style == PosterMotion.Orbit
    private val stage by derivedStateOf {
        val layout = grid.layoutInfo
        val cards = layout.visibleItemsInfo.filter { it.index - headers in 0 until minOf(count, MAX_FLYING) }
        val top = ((cards.firstOrNull()?.offset?.y ?: 0) + layout.beforeContentPadding).toFloat()
        val area = (layout.viewportSize.height - top).coerceAtLeast(0f)
        Stage(
            top, layout.viewportSize.height.toFloat(), Offset(layout.viewportSize.width / 2f, top + area * .44f),
            minOf(layout.viewportSize.width.toFloat(), area), cards.map { card ->
                Offset(card.offset.x + card.size.width / 2f, card.offset.y + layout.beforeContentPadding.toFloat())
            },
        )
    }
    private data class Stage(val top: Float, val bottom: Float, val center: Offset, val span: Float, val cards: List<Offset>)

    suspend fun play(durationMs: Int) {
        clock.animateTo(1f, tween(durationMs, easing = LinearEasing))
    }

    private fun delay(index: Int) = index.coerceAtMost(MAX_FLYING - 1) / (stage.cards.size - 1).coerceAtLeast(1).toFloat()

    // Static cells on larger grids should never wait for the flying cards.
    fun card(index: Int): Modifier = if (index >= MAX_FLYING) Modifier else Modifier.drawWithContent {
        val card = stage.cards.getOrNull(index)
        if (card == null) drawContent()
        else {
            val left = size.width / 2f - card.x
            clipRect(left, stage.top - card.y, left + stage.center.x * 2f, stage.bottom - card.y) {
                this@drawWithContent.drawContent()
            }
        }
    }.graphicsLayer {
        val time = clock.value
        val origin = stage.cards.getOrNull(index)
        if (time >= 1f || stage.span <= 0f || origin == null) return@graphicsLayer
        val half = minOf(size.width * .75f, size.height / 2f)
        transformOrigin = TransformOrigin(.5f, half / size.height.coerceAtLeast(1f))
        val stagger = delay(index)
        if (style == PosterMotion.Flip || style == PosterMotion.Slide) {
            val progress = time.phase(.38f * stagger, .60f + .38f * stagger)
            val remaining = 1f - progress.out()
            alpha = progress.phase(0f, .22f).smooth()
            if (style == PosterMotion.Flip) {
                cameraDistance = maxOf(size.width * 4f, 8f)
                rotationY = -88f * remaining + 6f * sin(PI.toFloat() * progress)
                translationY = size.height * .18f * remaining
                scaleX = 1f - .15f * remaining
                scaleY = scaleX
            } else {
                val side = if (origin.x < stage.center.x) -1f else 1f
                val edge = if (side < 0) origin.x else 2f * stage.center.x - origin.x
                translationX = side * ((edge + size.width * .6f) * remaining -
                    size.width * .055f * sin(PI.toFloat() * progress))
                rotationZ = side * 8f * remaining
            }
            return@graphicsLayer
        }
        val start = .48f + .11f * stagger
        val release = time.phase(start, start + .4f)
        val angle = index * 2.39996f + .92f
        val side = if (index % 2 == 0) 1f else -1f
        val target = origin + Offset(0f, half)
        val distance = stage.center - target
        val tilt: Float
        val offset: Offset
        val scale: Float
        if (orbit) {
            val pull = time.phase(.17f * stagger, .46f + .015f * stagger)
            val radius = 1f - pull * pull
            offset = polar(angle + pull * 1.65f) * (stage.span * .74f * radius)
            tilt = side * (34f + 130f * pull)
            scale = .045f + .62f * (1f - pull.smooth())
            alpha = pull.phase(0f, .17f) * (1f - pull.phase(.86f, 1f)) + release.phase(0f, .16f)
        } else if (style == PosterMotion.Fan) {
            val open = time.phase(.14f * stagger, .43f).smooth()
            val arc = (stagger - .5f) * 1.9f
            offset = Offset(
                sin(arc) * stage.span * .41f * open,
                (stage.bottom - stage.center.y + size.height * .55f) * (1f - open) +
                    (1f - cos(arc)) * stage.span * .28f,
            )
            tilt = arc * 32f * open
            scale = .65f + .14f * open
            alpha = open.phase(0f, .26f)
        } else {
            val fall = time.phase(.27f * stagger, .31f + .21f * stagger)
            val drift = polar(angle) * (size.width * .28f)
            val travel = stage.center.y - stage.top + size.height * .5f
            val land = fall.phase(0f, .82f)
            val bounce = sin(PI.toFloat() * fall.phase(.82f, 1f))
            offset = drift + Offset(cos(angle) * stage.span * .34f * (1f - fall.smooth()),
                -travel * (1f - land * land) - bounce * size.width * .09f)
            tilt = sin(angle) * 24f + side * 48f * (1f - fall.smooth())
            scale = .7f + .08f * sin(angle)
            alpha = fall.phase(0f, .14f)
        }
        val spread = release.out() + .048f * sin(PI.toFloat() * release)
        val travel = (distance + offset) * (1f - spread)
        translationX = travel.x
        translationY = travel.y
        val zoom = scale + (1f - scale) * spread
        scaleX = zoom
        scaleY = zoom
        rotationZ = (if (orbit && release > 0f) side * 26f else tilt) * (1f - release).let { it * it }
        rotationY = side * 19f * sin(PI.toFloat() * release)
    }

    fun caption(index: Int) = if (index >= MAX_FLYING) Modifier else Modifier.graphicsLayer {
        val stagger = delay(index).coerceAtMost(1f)
        val start = if (style == PosterMotion.Flip || style == PosterMotion.Slide) .36f + .38f * stagger
            else .68f + .11f * stagger
        alpha = clock.value.phase(start, start + .17f).smooth()
    }

    @Composable
    fun backdrop(): Modifier {
        if (!orbit) return Modifier
        val colors = MaterialTheme.colorScheme
        val accent = lerp(colors.primary, colors.onSurface, .32f)
        return Modifier.drawBehind {
            val area = stage
            if (area.cards.isNotEmpty() && area.span > 0f) clipRect(top = area.top) {
                drawOrbit(clock.value, area.center, area.span, accent, colors.tertiary)
            }
        }
    }
}

private fun DrawScope.drawOrbit(time: Float, center: Offset, span: Float, ink: Color, light: Color) {
    if (time >= .87f) return
    val burst = time.phase(.445f, .87f)
    val strength = time.phase(0f, .1f) * (1f - burst.phase(.12f, .73f))
    val radius = span * (.092f - .046f * time.phase(.18f, .445f).smooth() + .18f * burst.out())
    val glow = radius * 2.7f
    drawCircle(Brush.radialGradient(listOf(ink.copy(.36f * strength), ink.copy(0f)), center, glow), glow, center)
    drawCircle(ink.copy(.88f * strength), radius * .57f, center)
    drawCircle(light.copy(.7f * strength), radius * .24f, center)
    repeat(3) { i ->
        val r = radius * (1f + i * .42f)
        val angle = (i * 113f + time * (if (i == 1) -510f else 640f))
        val tint = (if (i == 1) light else ink).copy(strength * (.9f - i * .2f))
        drawArc(tint, angle, 128f + 20f * i, false, center - Offset(r, r), Size(r * 2f, r * 2f),
            style = Stroke((2.2f - .5f * i).dp.toPx(), cap = StrokeCap.Round))
        drawCircle(tint, (3f - .5f * i).dp.toPx(), center + polar((angle - 16f) * PI.toFloat() / 180f) * r)
    }
    if (burst > 0f) {
        val r = span * (.06f + .59f * burst.out())
        drawCircle(ink.copy(.52f * (1f - burst)), r, center, style = Stroke(1.3.dp.toPx()))
        repeat(12) { i ->
            val ray = polar(i * PI.toFloat() / 6f + .18f)
            drawLine(light.copy(.62f * (1f - burst)), center + ray * r * .83f, center + ray * r * .94f,
                strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round)
        }
    }
}
