package com.github.avbox.osc.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt

private const val InlineEntranceMillis = 260
private const val PosterHandoff = .14f
private const val PosterLanded = .92f
private const val SummaryReveal = .86f
internal val InlinePosterWidth = 104.dp
internal val InlinePosterInset = 16.dp
internal val InlinePosterCorner = 14.dp
internal const val InlinePosterRatio = 2f / 3f
internal const val InlineVideoRatio = 16f / 9f

internal class InlineEntrance(val progress: State<Float>, val scrollOffset: Int)

@Composable
internal fun rememberInlineEntrance(inline: Boolean, eligible: Boolean, list: LazyListState): InlineEntrance? {
    if (!eligible) return null
    val transition = updateTransition(inline, label = "detailInline")
    val progress = transition.animateFloat(
        transitionSpec = { if (targetState) tween(InlineEntranceMillis, easing = FastOutSlowInEasing) else snap() },
        label = "posterCollapse",
    ) { if (it) 1f else 0f }
    if (!inline || transition.currentState) return null
    return remember(progress) {
        if (list.firstVisibleItemIndex == 0) InlineEntrance(progress, list.firstVisibleItemScrollOffset) else null
    }
}

@Composable
internal fun DetailPlayRequest(request: Int, opening: Boolean, active: Boolean, play: () -> Unit) {
    val waiting by rememberUpdatedState(opening)
    val stillActive by rememberUpdatedState(active)
    val start by rememberUpdatedState(play)
    LaunchedEffect(request) {
        if (request <= 0) return@LaunchedEffect
        if (waiting) {
            snapshotFlow { waiting }.first { !it }
            if (!stillActive) return@LaunchedEffect
        }
        start()
    }
}

internal fun Modifier.inlineVideoFrame() = fillMaxWidth().background(Color.Black).statusBarsPadding().aspectRatio(InlineVideoRatio)

@Composable
internal fun InlinePlayerSpace(entrance: InlineEntrance?) {
    Spacer(Modifier.clipToBounds().layout { measurable, constraints ->
        val slot = measurable.measure(constraints)
        val height = lerp(0, slot.height, entrance?.progress?.value ?: 1f)
        layout(slot.width, height) { slot.place(0, 0) }
    }.inlineVideoFrame())
}

@Composable
internal fun DetailHeaderTransition(
    inline: Boolean,
    entrance: InlineEntrance?,
    artworkHeight: Dp,
    poster: Painter?,
    expanded: @Composable () -> Unit,
    compact: @Composable () -> Unit,
) {
    val moving = inline && entrance != null
    Layout(
        modifier = if (moving) Modifier.clipToBounds() else Modifier,
        content = {
            if (!inline || moving) Box { expanded() }
            if (inline) Column { compact() }
            if (moving && poster != null) {
                Image(poster, null, alignment = Alignment.TopCenter, contentScale = ContentScale.Crop)
            }
        },
    ) { children, constraints ->
        if (!moving) {
            val header = children.single().measure(constraints)
            layout(header.width, header.height) { header.place(0, 0) }
        } else {
            val original = children[0].measure(constraints)
            val summary = children[1].measure(constraints)
            val progress = entrance.progress.value
            val offset = entrance.scrollOffset.coerceAtMost(original.height)
            val height = lerp(original.height - offset, summary.height, progress)
            val handoff = (progress / PosterHandoff).coerceIn(0f, 1f)
            val shrink = ((progress - PosterHandoff) / (PosterLanded - PosterHandoff)).coerceIn(0f, 1f)
            val inset = lerp(0, InlinePosterInset.roundToPx(), shrink)
            val thumb = InlinePosterWidth.roundToPx()
            val cover = children.getOrNull(2)?.measure(Constraints.fixed(
                lerp(original.width, thumb, shrink),
                lerp(artworkHeight.roundToPx(), (thumb / InlinePosterRatio).roundToInt(), shrink),
            ))
            val lift = lerp(0, (original.height - offset - summary.height).coerceAtLeast(0), minOf(progress, PosterHandoff))
            val reveal = if (cover == null) .4f else SummaryReveal
            layout(original.width, height) {
                summary.placeWithLayer(0, 0) {
                    alpha = ((progress - reveal) / (1f - reveal)).coerceIn(0f, 1f)
                }
                cover?.placeRelativeWithLayer(inset, inset - lerp(offset + lift, 0, shrink)) {
                    clip = true
                    shape = RoundedCornerShape(InlinePosterCorner * shrink)
                    alpha = minOf(handoff, (1f - progress) / (1f - PosterLanded)).coerceIn(0f, 1f)
                }
                original.placeWithLayer(0, minOf(-offset, height - original.height)) {
                    alpha = if (cover != null) 1f - handoff else (1f - progress / .6f).coerceIn(0f, 1f)
                }
            }
        }
    }
}
