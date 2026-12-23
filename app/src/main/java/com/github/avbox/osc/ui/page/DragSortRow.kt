package com.github.avbox.osc.ui.page

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt

/** Equal slots stay in place for hit testing. Only the release commits a new order. */
@Composable
internal fun <T : Any> DragSortRow(
    items: List<T>,
    modifier: Modifier = Modifier,
    onMove: (Int, Int) -> Unit,
    onPick: (T) -> Unit = {},
    content: @Composable BoxScope.(T) -> Unit,
) {
    val move by rememberUpdatedState(onMove)
    val pick by rememberUpdatedState(onPick)
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    var from by remember(items) { mutableIntStateOf(-1) }
    var distance by remember(items) { mutableFloatStateOf(0f) }
    var slotWidth by remember { mutableFloatStateOf(1f) }
    fun target() = (from + (distance * direction / slotWidth).roundToInt()).coerceIn(items.indices)
    val to = if (from < 0) -1 else target()
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        items.forEachIndexed { i, item ->
            key(item) {
                val active = from == i
                val shift = when {
                    from < 0 -> 0f
                    i > from && i <= to -> -slotWidth
                    i < from && i >= to -> slotWidth
                    else -> 0f
                }
                val offset by animateFloatAsState(shift * direction, tween(125), label = "slotShift")
                Box(
                    Modifier.weight(1f).fillMaxHeight().zIndex(if (active) 1f else 0f)
                        .pointerInput(items, direction) {
                            detectDragGestures(
                                orientationLock = Orientation.Horizontal,
                                shouldAwaitTouchSlop = { true },
                                onDragStart = { down, start, overSlop ->
                                    slotWidth = size.width.coerceAtLeast(1).toFloat()
                                    // onDrag delivers only the excess on the first movement.
                                    distance = start.position.x - down.position.x - overSlop.x
                                    from = i
                                    pick(item)
                                },
                                onDragCancel = { if (from == i) from = -1 },
                                onDragEnd = {
                                    if (from == i) {
                                        val end = target()
                                        from = -1
                                        if (end != i) move(i, end)
                                    }
                                },
                                onDrag = { change, delta ->
                                    if (from == i) {
                                        change.consume()
                                        distance += delta.x
                                    }
                                },
                            )
                        }
                        .graphicsLayer {
                            translationX = when {
                                active -> (distance * direction).coerceIn(-i * slotWidth, (items.lastIndex - i) * slotWidth) * direction
                                from < 0 -> 0f
                                else -> offset
                            }
                            scaleX = if (active) 1.09f else 1f
                            scaleY = scaleX
                            alpha = if (from >= 0 && !active) .68f else 1f
                        },
                    contentAlignment = Alignment.Center,
                ) { content(item) }
            }
        }
    }
}
