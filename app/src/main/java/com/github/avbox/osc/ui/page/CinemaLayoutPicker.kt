package com.github.avbox.osc.ui.page

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.avbox.osc.R
import com.github.avbox.osc.player.state.PlaybackSettingsState
import com.github.avbox.osc.ui.player.CinemaAction
import com.github.avbox.osc.ui.player.cinemaRows

private data class LayoutItem(val section: Int, val action: CinemaAction? = null)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CinemaLayoutPicker(initial: String, dismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = dismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetGesturesEnabled = false,
        dragHandle = null,
    ) {
        CinemaLayoutDraft(initial, dismiss) {
            PlaybackSettingsState.cinemaLayout = it
            dismiss()
        }
    }
}

@Composable
internal fun CinemaLayoutDraft(initial: String, dismiss: () -> Unit, save: (String) -> Unit) {
    var draft by rememberSaveable(initial) { mutableStateOf(initial) }
    val rows = remember(draft) { cinemaRows(draft) }
    val entries = remember(rows) {
        rows.flatMapIndexed { section, line -> listOf(LayoutItem(section)) + line.map { LayoutItem(section, it) } }
    }
    val labels = listOf(R.string.cinema_top, R.string.cinema_bottom, R.string.cinema_hide)
    var dragging by remember { mutableStateOf(false) }
    fun move(item: CinemaAction, to: Int, position: Int? = null) {
        val next = rows.map { it.toMutableList().apply { remove(item) } }
        next[to].add(position ?: next[to].size, item)
        draft = next.joinToString("|") { line -> line.joinToString(",") { it.name } }
    }
    Column(Modifier.fillMaxWidth().heightIn(max = 680.dp).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = dismiss) { Icon(Icons.Rounded.Close, stringResource(R.string.common_cancel)) }
            Text(stringResource(R.string.cinema_layout), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            TextButton(enabled = !dragging, onClick = { draft = "" }) { Text(stringResource(R.string.sub_icon_default)) }
            Button(enabled = !dragging, onClick = { save(draft) }) { Text(stringResource(R.string.common_save)) }
        }
        Column(Modifier.fillMaxWidth().background(Color(0xff13161d), RoundedCornerShape(16.dp)).padding(horizontal = 8.dp)) {
            rows.take(2).forEachIndexed { section, line ->
                if (section == 1) HorizontalDivider(color = Color.White.copy(alpha = .3f))
                DragSortRow(line, Modifier.fillMaxWidth().height(44.dp),
                    onMove = { from, to -> move(line[from], section, to) }) { item ->
                    if (item.icon == 0) Text("1.0x", color = Color.White, fontSize = 12.sp, maxLines = 1)
                    else Icon(painterResource(item.icon), stringResource(item.label), Modifier.size(21.dp), tint = Color.White)
                }
            }
        }
        Text(stringResource(R.string.cinema_drag_hint), Modifier.padding(start = 8.dp, top = 8.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        DraggableRows(
            rows = entries,
            rowKey = { it.action?.name ?: "section-${it.section}" },
            titleOf = { stringResource(it.action?.label ?: labels[it.section]) },
            onDragging = { dragging = it },
            canDrag = { it.action != null },
            firstDropIndex = 1,
            onMove = { from, to ->
                if (from != to) {
                    // The section heading preceding the drop also works for an empty section.
                    val without = entries.toMutableList()
                    val action = without.removeAt(from).action
                    val header = without.take(to).indexOfLast { it.action == null }
                    if (action != null && header >= 0) move(action, without[header].section, to - header - 1)
                }
            },
        ) { entry, _, title, idle ->
            val item = entry.action
            val section = entry.section
            if (item == null) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                HorizontalDivider(Modifier.padding(start = 12.dp))
                return@DraggableRows
            }
            val index = rows[section].indexOf(item)
            var expanded by remember { mutableStateOf(false) }
            Text(title, Modifier.weight(1f).clickable(enabled = idle) { expanded = true }.padding(vertical = 10.dp),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (section < 2) {
                IconButton(enabled = idle && index > 0, onClick = { move(item, section, index - 1) }) { Text("↑") }
                IconButton(enabled = idle && index < rows[section].lastIndex, onClick = { move(item, section, index + 1) }) { Text("↓") }
            }
            Box {
                TextButton(enabled = idle, onClick = { expanded = true }) { Text(stringResource(labels[section]) + " ▾") }
                DropdownMenu(expanded, { expanded = false }) {
                    labels.forEachIndexed { target, text ->
                        DropdownMenuItem(text = { Text(stringResource(text)) }, enabled = section != target,
                            onClick = { expanded = false; move(item, target) })
                    }
                }
            }
        }
    }
}
