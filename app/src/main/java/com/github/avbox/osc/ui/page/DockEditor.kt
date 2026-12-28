package com.github.avbox.osc.ui.page

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.avbox.osc.R
import com.github.avbox.osc.ui.components.AVBoxBottomSheet
import com.github.avbox.osc.ui.components.LocalSheetDismissThen
import com.github.avbox.osc.ui.settings.UiSettingsState
import com.github.avbox.osc.util.KV
import kotlin.math.roundToInt

internal object DockStyle {
    private fun read(key: String, fallback: Int) = if (KV.initialized) KV.get("dock.$key", fallback) else fallback
    var order by mutableStateOf(DockItem.decode(read("order", DockItem.defaults.encodeDock())))
        private set

    fun update(items: List<DockItem>) {
        if (items.isEmpty() || items.size > DockItem.defaults.size || items.distinct().size != items.size) return
        if (items != order && !KV.put("dock.order", items.encodeDock())) return
        order = items
        if (DockItem.LIVE in items && UiSettingsState.config.navLiveHidden) UiSettingsState.navLiveHidden = false
    }

    val colors = listOf(Color.Unspecified, Color.White, Color.Black, Color(0xff408aff), Color(0xff00af89), Color(0xffe46588), Color(0xffea9523))
    var color by mutableStateOf(read("color", 0).coerceIn(colors.indices))
    val tint get() = colors[color]
    var size by mutableStateOf(read("font", 11).coerceIn(9,15))
    var bold by mutableStateOf(read("bold", 0) == 1)
    fun reset() {
        if (UiSettingsState.config.navLiveHidden) UiSettingsState.navLiveHidden = false
        order = DockItem.defaults
        color = 0
        size = 11
        bold = false
        listOf("order","color","font","bold").forEach { KV.delete("dock.$it") }
    }
}

@Composable internal fun DockText(label: String, fallback: Color = Color.Unspecified) {
    Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall, fontSize = DockStyle.size.sp,
        fontWeight = if (DockStyle.bold) FontWeight.Bold else FontWeight.Normal,
        color = DockStyle.tint.takeUnless { it == Color.Unspecified } ?: fallback)
}

@Composable internal fun DockEditor() {
    val dock = DockStyle
    val glass = com.github.avbox.osc.ui.theme.LiquidGlassState.config
    val sizes = com.github.avbox.osc.ui.theme.ControlSizeState
    val buttons = dock.order.visibleDock(KV.initialized && UiSettingsState.config.navLiveHidden)
    var chosen by remember { mutableStateOf(buttons.first()) }
    var adding by remember { mutableStateOf(false) }
    val index = buttons.indexOf(chosen).coerceAtLeast(0)
    fun move(from: Int, to: Int) {
        if (from in buttons.indices && to in buttons.indices && from != to) {
            dock.update(buttons.toMutableList().apply { add(to, removeAt(from)) })
        }
    }
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.dock_drag_title), Modifier.weight(1f))
            TextButton(onClick = { dock.reset(); chosen = dock.order.first(); adding = false }) { Text(stringResource(R.string.theme_reset)) }
        }
        DragSortRow(
            items = buttons,
            modifier = Modifier.fillMaxWidth().height(68.dp * sizes.scale(2)).background(
                MaterialTheme.colorScheme.primaryContainer.copy(
                    alpha = if (glass.navbarEnabled) (1f - glass.translucency).coerceIn(.2f, 1f) else 1f
                ), RoundedCornerShape(30.dp)
            ),
            onMove = ::move,
            onPick = { chosen = it; adding = false },
        ) { id ->
            val highlight = if (id == buttons[index] && !adding) MaterialTheme.colorScheme.primary.copy(alpha = .2f) else Color.Transparent
            Column(Modifier.fillMaxWidth().background(highlight, RoundedCornerShape(24.dp))
                .clickable { chosen = id; adding = false }.padding(vertical = 3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(painterResource(id.icon), null, Modifier.size(22.dp * sizes.scale(3)),
                    tint = dock.tint.takeUnless { it == Color.Unspecified } ?: LocalContentColor.current)
                DockText(stringResource(id.label))
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (adding) stringResource(R.string.dock_add) else stringResource(R.string.dock_replace, index + 1),
                modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
            )
            if (!adding) TextButton(enabled = buttons.size > 1, onClick = {
                val remaining = buttons.removeDock(index)
                dock.update(remaining)
                chosen = remaining[index.coerceAtMost(remaining.lastIndex)]
            }) { Text(stringResource(R.string.dock_remove)) }
            TextButton(enabled = buttons.size < DockItem.defaults.size, onClick = { adding = !adding }) {
                Text(stringResource(if (adding) R.string.common_cancel else R.string.dock_add))
            }
        }
        DockChoices(if (adding) null else buttons[index], if (adding) buttons else emptyList()) { item ->
            dock.update(if (adding) buttons.addDock(item) else buttons.assignDock(index, item))
            chosen = item
            adding = false
        }
        Text(stringResource(R.string.dock_help), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(enabled = index > 0 && !adding, onClick = { move(index,index-1) }) { Text(stringResource(R.string.dock_left)) }
            TextButton(enabled = index in 0 until buttons.lastIndex && !adding, onClick = { move(index,index+1) }) { Text(stringResource(R.string.dock_right)) }
            Spacer(Modifier.weight(1f))
            Text(stringResource(R.string.dock_bold))
            Switch(dock.bold, { dock.bold = it; KV.put("dock.bold", if (it) 1 else 0) })
        }
        Text(stringResource(R.string.dock_size, dock.size))
        Slider(dock.size.toFloat(), { dock.size = it.roundToInt() }, valueRange = 9f..15f, steps = 5,
            onValueChangeFinished = { KV.put("dock.font", dock.size) })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            dock.colors.forEachIndexed { i, color ->
                Box(Modifier.size(34.dp).background(if (i == 0) MaterialTheme.colorScheme.surfaceVariant else color,
                    RoundedCornerShape(17.dp)).clickable { dock.color = i; KV.put("dock.color", i) }, contentAlignment = Alignment.Center) {
                    if (i == 0) Text("A") else if (dock.color == i) Text("✓", color = if (i == 1) Color.Black else Color.White)
                }
            }
        }
    }
}

@Composable
internal fun DockChoices(selected: DockItem?, disabled: List<DockItem> = emptyList(), onChoose: (DockItem) -> Unit) {
    Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        DockItem.entries.chunked(3).forEach { group ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                group.forEach { item ->
                    val active = item == selected
                    val colors = MaterialTheme.colorScheme
                    Surface(
                        selected = active, enabled = item !in disabled, onClick = { onChoose(item) },
                        modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp),
                        color = if (active) colors.primaryContainer else colors.surfaceContainerHigh,
                        contentColor = if (active) colors.onPrimaryContainer else colors.onSurface.copy(alpha = if (item in disabled) .38f else 1f),
                    ) {
                        Column(Modifier.padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(painterResource(item.icon), null, Modifier.size(22.dp))
                            Spacer(Modifier.height(4.dp))
                            Text(stringResource(item.label), style = MaterialTheme.typography.labelMedium, maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun DockShortcuts(dismiss: () -> Unit, open: (DockItem) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    AVBoxBottomSheet(onDismissRequest = dismiss,
        title = stringResource(if (editing) R.string.dock_customize else R.string.dock_all)) {
        val dismissThen = LocalSheetDismissThen.current
        if (editing) DockEditor()
        else Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            DockChoices(null) { item -> dismissThen { open(item) } }
            TextButton(modifier = Modifier.fillMaxWidth(), onClick = { editing = true }) {
                Text(stringResource(R.string.dock_customize))
            }
        }
    }
}
