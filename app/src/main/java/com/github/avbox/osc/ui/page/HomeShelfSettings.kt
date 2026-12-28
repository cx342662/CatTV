@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.github.avbox.osc.ui.page

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.R
import com.github.avbox.osc.util.CategoryStyle
import com.github.avbox.osc.util.HomeShelf
import com.github.avbox.osc.util.HomeCardSettings
import com.github.avbox.osc.util.HomeRow
import com.github.avbox.osc.util.defaultHomeRows
import com.github.avbox.osc.util.orderedHomeRows
import com.github.avbox.osc.util.ShelfPlacement
import com.github.avbox.osc.util.homeShelves
import com.github.avbox.osc.ui.components.SettingsGroup

internal fun HomeShelf.labelRes() = when (this) {
    HomeShelf.CATEGORIES -> R.string.home_all_categories
    HomeShelf.PLATFORMS -> R.string.discovery_platforms
    HomeShelf.POPULAR -> R.string.discovery_charts
    HomeShelf.STREAMING -> R.string.discovery_streaming
    HomeShelf.ANIME -> R.string.discovery_anime
}

@Composable
private fun positionText(after: Int?, sections: List<String> = emptyList()): String = when (after) {
    null -> stringResource(R.string.discovery_order_auto)
    0 -> stringResource(R.string.discovery_order_top)
    ShelfPlacement.END -> stringResource(R.string.discovery_order_end)
    else -> sections.getOrNull(after - 1)?.takeIf { it.isNotBlank() }?.let {
        stringResource(R.string.discovery_offset, after, it)
    } ?: stringResource(R.string.discovery_order_after, after)
}

@Composable
internal fun HomeShelfSettings(
    config: String, source: String, categories: List<HomeRow>, horizontal: Boolean,
    categoryStyle: CategoryStyle = CategoryStyle.Auto, save: (HomeShelf, ShelfPlacement) -> Unit,
) {
    val settings = remember(config, source, horizontal, categoryStyle) { homeShelves(config, source, horizontal, categoryStyle) }
    val colors = MaterialTheme.colorScheme
    var editing by rememberSaveable { mutableStateOf<HomeShelf?>(null) }
    var sizing by rememberSaveable { mutableStateOf(false) }
    if (sizing) ShelfSizeSheet(config, categoryStyle, { sizing = false }, HomeCardSettings::setShelfSize)
    var layout by rememberSaveable(source) { mutableStateOf(false) }
    val defaults = remember(categories) { defaultHomeRows(categories) }
    val rows = remember(config, source, defaults, settings) { orderedHomeRows(config, source, defaults, settings) }
    val canSort = horizontal && source.isNotBlank()
    if (layout) HomeLayoutEditor(source, rows, defaults, { layout = false }) { next, reset ->
        HomeCardSettings.setRows(source, next, reset)
        layout = false
    }
    SettingsGroup(stringResource(R.string.discovery_card_group)) {
        if (canSort) com.github.avbox.osc.ui.components.SettingsRow(
            title = stringResource(R.string.discovery_edit_layout), onClick = { layout = true })
        com.github.avbox.osc.ui.components.SettingsRow(
            title = stringResource(R.string.discovery_chart_size), onClick = { sizing = true })
        val orderChanged = rows.map { it.key } != defaults.map { it.key }
        for (shelf in HomeShelf.entries) {
            val title = stringResource(shelf.labelRes())
            val choice = settings.getValue(shelf)
            val visible = choice.feeds(shelf).size
            Row(Modifier.fillMaxWidth().padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).clickable(role = Role.Button) {
                    if (canSort && !shelf.hasFeeds) layout = true else editing = shelf
                }
                    .heightIn(min = 64.dp).padding(start = 16.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.bodyLarge, color = colors.onSurface)
                        val hint = when {
                            !choice.visible || visible == 0 && shelf.hasFeeds -> stringResource(R.string.discovery_hidden)
                            canSort && orderChanged -> {
                                val at = rows.filter { it.visible }.indexOfFirst { it.shelf == shelf }
                                if (at >= 0) stringResource(R.string.discovery_custom, at + 1) else positionText(null)
                            }
                            !horizontal && choice.after != null -> positionText(choice.after)
                            shelf == HomeShelf.STREAMING -> positionText(ShelfPlacement.END)
                            else -> positionText(null)
                        }
                        Text(hint, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = colors.onSurfaceVariant)
                }
                val toggle = stringResource(R.string.discovery_show, title)
                Switch(choice.visible, { enabled ->
                    save(shelf, choice.withVisibility(shelf, enabled))
                }, modifier = Modifier.semantics { contentDescription = toggle })
            }
        }
    }
    editing?.let { shelf ->
        ShelfEditor(shelf, settings.getValue(shelf), if (shelf == HomeShelf.ANIME)
            categories.filter { it.shelf == null }.map { it.categoryTitle.orEmpty() } else emptyList(),
            canSort, { editing = null }) { save(shelf, it) }
    }
}

@Composable
internal fun ShelfEditor(
    shelf: HomeShelf, choice: ShelfPlacement, sections: List<String>, horizontal: Boolean, dismiss: () -> Unit,
    save: (ShelfPlacement) -> Unit,
) {
    val title = stringResource(shelf.labelRes())
    val colors = MaterialTheme.colorScheme
    val feeds = choice.feeds(shelf, includeHidden = true)
    var choosing by rememberSaveable(shelf) { mutableStateOf(!shelf.hasFeeds) }
    if (choosing) {
        fun close() {
            choosing = false
            if (!shelf.hasFeeds) dismiss()
        }
        AlertDialog(onDismissRequest = ::close,
            title = { Text(stringResource(R.string.discovery_position, title)) },
            text = {
                val options = listOf(null, 0, ShelfPlacement.END) + (1..ShelfPlacement.MAX_ROW)
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(options) { row ->
                        Row(Modifier.fillMaxWidth().clickable(role = Role.RadioButton) {
                            save(choice.copy(after = row))
                            close()
                        }.heightIn(min = 46.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(choice.after == row, null)
                            Text(positionText(row, sections), Modifier.padding(start = 10.dp),
                                color = colors.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = ::close) { Text(stringResource(R.string.common_cancel)) } })
    }
    if (!shelf.hasFeeds) return
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(true),
        containerColor = colors.surfaceContainerLow, contentColor = colors.onSurface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton({ save(ShelfPlacement(visible = shelf.defaultVisible)) }) { Text(stringResource(R.string.discovery_reset)) }
                TextButton(dismiss) { Text(stringResource(R.string.common_done)) }
            }
            val orderState = rememberLazyListState()
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 540.dp), state = orderState) {
                if (!horizontal) item("position") {
                    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { choosing = true }.heightIn(min = 52.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.discovery_placement), Modifier.weight(1f))
                        Text(positionText(choice.after), color = colors.primary)
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null)
                    }
                    Text(stringResource(R.string.discovery_order_note), color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall)
                }
                item("order") {
                    Text(stringResource(R.string.discovery_reorder), Modifier.padding(top = 18.dp, bottom = 4.dp),
                        color = colors.primary, style = MaterialTheme.typography.labelLarge)
                }
                itemsIndexed(feeds, key = { _, item -> item.name }) { index, item ->
                    val name = item.title()
                    val visible = item !in choice.hidden
                    Row(Modifier.fillMaxWidth().animateItem(), verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f).heightIn(min = 48.dp).clickable(role = Role.Checkbox) {
                            val hidden = if (visible) choice.hidden + item else choice.hidden - item
                            save(choice.copy(hidden = hidden,
                                visible = hidden.size < feeds.size && (choice.visible || choice.hidden.size == feeds.size)))
                        }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(visible, null)
                            Text(name, Modifier.padding(horizontal = 10.dp), color = colors.onSurface)
                        }
                        IconButton({
                            save(choice.move(shelf, index, -index))
                            orderState.requestScrollToItem(0)
                        }, enabled = index > 0) {
                            Icon(Icons.Rounded.VerticalAlignTop, stringResource(R.string.discovery_move_first, name))
                        }
                        IconButton({ save(choice.move(shelf, index, -1)) }, enabled = index > 0) {
                            Icon(Icons.Rounded.KeyboardArrowUp, stringResource(R.string.discovery_up, name))
                        }
                        IconButton({ save(choice.move(shelf, index, 1)) }, enabled = index < feeds.lastIndex) {
                            Icon(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.discovery_down, name))
                        }
                    }
                }
            }
        }
    }
}
