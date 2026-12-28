package com.github.avbox.osc.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.ui.homePosterWidth
import com.github.avbox.osc.util.PosterMotion
import com.github.avbox.osc.util.posterMotionPreference
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlin.math.abs

internal val homeShelfGap = 12.dp
private const val FullPosters = 3
private const val NextPosterFraction = .35f

internal fun shelfPosterWidth(viewport: Dp, inset: Dp, count: Int, tabletWidth: Dp?): Dp = when {
    count > 0 -> homePosterWidth(viewport.value, inset.value, homeShelfGap.value, count).dp
    tabletWidth != null -> tabletWidth
    else -> ((viewport - inset - homeShelfGap * FullPosters) / (FullPosters + NextPosterFraction)).coerceAtLeast(1.dp)
}

private fun LazyListState.entryDirection() = when {
    !isScrollInProgress -> 0f
    lastScrolledForward -> 1f
    lastScrolledBackward -> -1f
    else -> 0f
}

private val shelfEntryEasing = CubicBezierEasing(.30f, .29f, .24f, 1f)

private fun LazyListState.exposure(index: Int): Float {
    val layout = layoutInfo
    val item = layout.visibleItemsInfo.firstOrNull { it.index == index } ?: return 0f
    val start = maxOf(item.offset, layout.viewportStartOffset)
    val end = minOf(item.offset + item.size, layout.viewportEndOffset)
    return (end - start).coerceAtLeast(0).toFloat() / item.size.coerceAtLeast(1)
}

@Composable
internal fun Modifier.shelfPosterMotion(state: LazyListState, index: Int): Modifier {
    if (posterMotionPreference().style == PosterMotion.Off) return this
    val entry = remember(state, index) { Animatable(state.entryDirection()) }
    LaunchedEffect(state, index) {
        snapshotFlow { state.exposure(index) > 0f }.collectLatest { visible ->
            if (visible) {
                val direction = state.entryDirection()
                entry.snapTo(direction)
                if (direction != 0f) {
                    snapshotFlow { state.entryDirection() != direction || state.exposure(index) >= .52f }
                        .first { it }
                    entry.animateTo(0f, tween(380, easing = shelfEntryEasing))
                }
            }
        }
    }
    val distance = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -.22f else .22f
    return graphicsLayer {
        val progress = entry.value
        val remaining = abs(progress)
        translationX = size.width * distance * progress
        scaleX = 1f - .32f * remaining
        scaleY = scaleX
        alpha = 1f - .36f * remaining
    }
}
