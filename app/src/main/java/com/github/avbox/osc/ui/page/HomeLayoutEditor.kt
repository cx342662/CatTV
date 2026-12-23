@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.github.avbox.osc.ui.page

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.res.painterResource
import com.github.avbox.osc.util.homeTitle
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.github.avbox.osc.R
import com.github.avbox.osc.util.HomeRow
import com.github.avbox.osc.util.HomeShelf
import com.github.avbox.osc.util.PosterEffect
import com.github.avbox.osc.util.PosterMotion
import com.github.avbox.osc.util.moveHomeRow
import kotlin.math.roundToInt

@Composable
private fun HomeRow.originalTitle(): String = when {
    key == HomeRow.RECOMMENDED -> stringResource(R.string.home_recommend)
    key == HomeRow.BRANDS -> stringResource(R.string.tab_brands)
    shelf != null -> stringResource(shelf.labelRes())
    else -> categoryTitle?.takeIf { it.isNotBlank() } ?: categoryId.orEmpty()
}

@Composable
internal fun HomeLayoutEditor(
    source: String, initial: List<HomeRow>, defaults: List<HomeRow>, dismiss: () -> Unit,
    save: (List<HomeRow>, Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(true),
        sheetGesturesEnabled = false, containerColor = colors.surfaceContainerLow, contentColor = colors.onSurface) {
        HomeLayoutDraft(source, initial, defaults, onCancel = dismiss, save = save)
    }
}

@Composable
internal fun HomeLayoutDraft(
    source: String, initial: List<HomeRow>, defaults: List<HomeRow>, onCancel: (() -> Unit)? = null,
    save: (List<HomeRow>, Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val saver = listSaver<List<HomeRow>, String>(
        save = { rows -> rows.flatMap { listOf(it.key, it.visible.toString(), it.customTitle.orEmpty(), it.motion?.encode().orEmpty()) } },
        restore = { keys -> keys.chunked(4).mapNotNull { value ->
            defaults.find { it.key == value.first() }?.copy(
                visible = value.getOrNull(1).toBoolean(), customTitle = homeTitle(value.getOrNull(2)),
                motion = PosterEffect.decode(value.getOrNull(3)),
            )
        }.takeIf { it.size == defaults.size } ?: initial }
    )
    var draft by rememberSaveable(source, stateSaver = saver) { mutableStateOf(initial) }
    var editingKey by rememberSaveable(source) { mutableStateOf<String?>(null) }
    var motionKey by rememberSaveable(source) { mutableStateOf<String?>(null) }
    var dragging by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    draft.firstOrNull { it.key == motionKey }?.let { row ->
        val cascade = row.key == HomeRow.BRANDS || row.shelf == HomeShelf.PLATFORMS || row.shelf == HomeShelf.STREAMING
        PosterEffectPicker(
            title = row.customTitle ?: row.originalTitle(), initial = row.motion,
            automatic = if (cascade) PosterMotion.Cascade else PosterMotion.Orbit,
            allowInherit = true, dismiss = { motionKey = null },
        ) { effect ->
            draft = draft.map { if (it.key == row.key) it.copy(motion = effect) else it }
            motionKey = null
        }
    }
    val rowToEdit = draft.find { it.key == editingKey }
    if (rowToEdit != null) {
        val row = rowToEdit
        val original = row.originalTitle()
        EditHomeTitle(row.customTitle ?: original, original, { editingKey = null }) { name ->
            val title = homeTitle(name)?.takeUnless { it == original }
            draft = draft.map { if (it.key == row.key) it.copy(customTitle = title) else it }
            editingKey = null
        }
        return
    }
    Column(Modifier.fillMaxWidth().heightIn(max = 720.dp).padding(horizontal = 14.dp)) {
        Row(Modifier.padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.discovery_edit_layout), Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = colors.onSurface)
            if (onCancel != null) IconButton(onClick = onCancel) {
                Icon(Icons.Rounded.Close, stringResource(R.string.common_cancel), tint = colors.onSurfaceVariant)
            }
            FilledTonalButton(onClick = { save(draft, draft == defaults) }, enabled = !dragging) {
                Text(stringResource(R.string.common_save))
            }
        }
        Text(stringResource(R.string.discovery_layout_hint), Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        DraggableRows(draft, { it.key }, { it.customTitle ?: it.originalTitle() }, { dragging = it },
            { from, to -> draft = moveHomeRow(draft, from, to) }, scroll) { row, i, title, idle ->
            Row(Modifier.weight(1f).fillMaxHeight().clickable(
                enabled = idle, onClickLabel = stringResource(R.string.layout_edit_title, title),
            ) { editingKey = row.key }, verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (row.visible) colors.onSurface else colors.onSurfaceVariant.copy(.68f))
                Icon(painterResource(R.drawable.ic_edit), null, Modifier.padding(start = 8.dp).size(16.dp),
                    tint = if (row.customTitle != null) colors.primary else colors.onSurfaceVariant.copy(.6f))
            }
            val description = stringResource(R.string.list_motion_row, title)
            TextButton(
                onClick = { motionKey = row.key }, enabled = idle,
                modifier = Modifier.semantics { contentDescription = description },
                contentPadding = PaddingValues(horizontal = 6.dp),
            ) {
                val label = when (row.motion?.style) {
                    null -> R.string.list_motion_edit
                    PosterMotion.Off -> R.string.list_motion_none
                    else -> row.motion.style.label()
                }
                Text(stringResource(label),
                    modifier = Modifier.widthIn(max = 78.dp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontWeight = if (row.motion == null) FontWeight.Normal else FontWeight.Bold)
            }
            TextButton(onClick = {
                draft = draft.toMutableList().apply { set(i, row.copy(visible = !row.visible)) }
            }, enabled = idle) {
                Text(stringResource(if (row.visible) R.string.discovery_hide else R.string.discovery_reveal))
            }
        }
        TextButton({ draft = defaults }, enabled = !dragging) { Text(stringResource(R.string.discovery_reset)) }
    }
}

@Composable
private fun EditHomeTitle(initial: String, original: String, dismiss: () -> Unit, confirm: (String) -> Unit) {
    var value by rememberSaveable(initial) { mutableStateOf(initial) }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    androidx.activity.compose.BackHandler(onBack = dismiss)
    Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Text(stringResource(R.string.layout_rename), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value, { value = it }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true,
            placeholder = { Text(original) },
            supportingText = { Text(stringResource(R.string.layout_original, original)) },
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                imeAction = androidx.compose.ui.text.input.ImeAction.Done,
            ),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { confirm(value) }),
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { confirm("") }) { Text(stringResource(R.string.discovery_reset)) }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = dismiss) { Text(stringResource(R.string.common_cancel)) }
            FilledTonalButton(onClick = { confirm(value) }) { Text(stringResource(R.string.common_confirm)) }
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

@Composable
internal fun <T> ColumnScope.DraggableRows(
    rows: List<T>, rowKey: (T) -> String, titleOf: @Composable (T) -> String,
    onDragging: (Boolean) -> Unit, onMove: (Int, Int) -> Unit,
    scroll: androidx.compose.foundation.ScrollState = rememberScrollState(),
    canDrag: (T) -> Boolean = { true },
    firstDropIndex: Int = 0,
    content: @Composable RowScope.(T, Int, String, Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val move by rememberUpdatedState(onMove)
    val density = LocalDensity.current
    val rowHeight = 52.dp * density.fontScale.coerceIn(1f, 1.5f)
    val heightPx = with(density) { rowHeight.roundToPx().toFloat() }
    var from by remember { mutableIntStateOf(-1) }
    var drag by remember { mutableFloatStateOf(0f) }
    var startScroll by remember { mutableIntStateOf(0) }
    val delta = if (from < 0) 0f else drag + scroll.value - startScroll
    val to = if (from < 0) -1 else (from + (delta / heightPx).roundToInt()).coerceIn(firstDropIndex, rows.lastIndex)
    LaunchedEffect(from) {
        if (from >= 0) while (true) {
            withFrameNanos { }
            val y = (from + .5f) * heightPx - startScroll + drag
            val edge = heightPx * .85f
            val shift = when {
                y < edge -> y - edge
                y > scroll.viewportSize - edge -> y - scroll.viewportSize + edge
                else -> 0f
            }
            if (shift != 0f) scroll.scrollBy(shift.coerceIn(-edge, edge) * .16f)
        }
    }
    Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(scroll)) {
        rows.forEachIndexed { i, row ->
            key(rowKey(row)) {
                val active = from == i
                val shift = when {
                    from < 0 -> 0f
                    i > from && i <= to -> -heightPx
                    i < from && i >= to -> heightPx
                    else -> 0f
                }
                val offset by animateFloatAsState(shift, tween(125), label = "rowShift")
                val title = titleOf(row)
                val shape = RoundedCornerShape(15.dp)
                Row(Modifier.fillMaxWidth().height(rowHeight).zIndex(if (active) 1f else 0f)
                    .graphicsLayer { translationY = if (active) delta else if (from < 0) 0f else offset }
                    .then(if (active) Modifier.shadow(7.dp, shape).background(colors.surfaceContainerHighest, shape)
                        else Modifier).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    content(row, i, title, from < 0)
                    if (!canDrag(row)) return@Row
                    val up = stringResource(R.string.discovery_up, title)
                    val down = stringResource(R.string.discovery_down, title)
                    Box(Modifier.size(48.dp).semantics {
                        customActions = listOfNotNull(
                            if (i > firstDropIndex) CustomAccessibilityAction(up) { move(i, i - 1); true } else null,
                            if (i < rows.lastIndex) CustomAccessibilityAction(down) {
                                move(i, i + 1); true
                            } else null
                        )
                    }.pointerInput(rowKey(row), i, heightPx) {
                        detectDragGestures(
                            orientationLock = Orientation.Vertical,
                            shouldAwaitTouchSlop = { true },
                            onDragStart = { down, start, overSlop ->
                                startScroll = scroll.value
                                drag = start.position.y - down.position.y - overSlop.y
                                from = i
                                onDragging(true)
                            },
                            onDragEnd = {
                                if (from == i) {
                                    val target = (i + ((drag + scroll.value - startScroll) / heightPx).roundToInt())
                                        .coerceIn(firstDropIndex, rows.lastIndex)
                                    move(i, target)
                                    from = -1
                                    onDragging(false)
                                }
                            },
                            onDragCancel = { from = -1; onDragging(false) },
                            onDrag = { change, movement -> change.consume(); drag += movement.y },
                        )
                    }, contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.DragIndicator, stringResource(R.string.discovery_drag, title),
                            tint = if (active) colors.primary else colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
