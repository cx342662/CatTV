package com.github.avbox.osc.ui.page

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SubscriptionIconPicker(selected: String?, dismiss: () -> Unit, choose: (String) -> Unit) {
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        IconBrowser(selected, embedded = false, choose = choose)
    }
}

@Composable
internal fun IconBrowser(selected: String?, embedded: Boolean, choose: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var group by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var page by remember { mutableIntStateOf(0) }
    var icons by remember { mutableStateOf(SubscriptionIcons.library()) }
    var input by remember { mutableStateOf("") }
    var remove by remember { mutableStateOf<LibraryIcon?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun load(read: suspend () -> List<LibraryIcon>) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val incoming = read()
                require(incoming.isNotEmpty())
                icons = SubscriptionIcons.store(incoming + icons)
                input = ""
                group = "本地导入"
                query = ""
                page = 0
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Toast.makeText(context, R.string.sub_icon_invalid, Toast.LENGTH_LONG).show()
            } finally { busy = false }
        }
    }
    val pictures = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) load { SubscriptionIcons.readImages(context, uris) }
    }
    val json = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) load { SubscriptionIcons.readJson(context, uri, "") }
    }
    var remote by remember { mutableStateOf(emptyList<LibraryIcon>()) }
    var fetching by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    val grid = rememberLazyGridState()
    LaunchedEffect(retry) {
        fetching = true
        failed = false
        val app = context.applicationContext
        runCatching { IconFeed.schedule(app) }
        try {
            remote = IconFeed.cached(app)
            IconFeed.refresh(app, remote.isNotEmpty())?.let { remote = it }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        } finally { fetching = false }
    }
    val groups = remember(icons, remote) {
        val sorted = remote.sortedByDescending { it.url.startsWith("https://cx342662.github.io/") }
        linkedMapOf("" to (icons + sorted).distinctBy { it.url }, "本地导入" to icons).apply {
            putAll(sorted.groupBy { it.groupName() })
        }
    }
    val filtered = remember(groups, group, query) {
        val term = query.trim()
        val source = groups[group].orEmpty()
        if (term.isEmpty()) source else source.filter { it.name.contains(term, ignoreCase = true) }
    }
    val last = (filtered.size - 1) / IconFeed.PAGE
    val current = page.coerceIn(0, last)
    val batch = filtered.subList(current * IconFeed.PAGE, minOf(filtered.size, (current + 1) * IconFeed.PAGE))
    LaunchedEffect(current, group) { grid.scrollToItem(0) }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            TextButton(enabled = current > 0, onClick = { page = current - 1 }) { Text(stringResource(R.string.icon_prev)) }
            if (failed) TextButton(onClick = { retry++ }) { Text(stringResource(R.string.icon_retry)) }
            else Text("${current + 1} / ${last + 1} · ${filtered.size}")
            TextButton(enabled = current < last, onClick = { page = current + 1 }) { Text(stringResource(R.string.icon_next)) }
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(groups.keys.toList()) { key ->
                FilterChip(selected = group == key, onClick = { group = key; page = 0 },
                    label = { Text(key.ifEmpty { "全部" } + " · " + groups[key].orEmpty().size) })
            }
        }
        if (fetching) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyVerticalGrid(state = grid, columns = GridCells.Adaptive(84.dp), modifier = Modifier.fillMaxWidth()
            .then(if (embedded) Modifier.weight(1f) else Modifier.heightIn(max = 520.dp)).imePadding(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(if (embedded) R.string.icon_pick_hint else R.string.sub_icon_library), Modifier.weight(1f),
                            style = if (embedded) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleLarge)
                        TextButton(onClick = { choose("") }) { Text(stringResource(R.string.sub_icon_default)) }
                    }
                    Row {
                        TextButton(enabled = !busy, onClick = { pictures.launch(arrayOf("image/*")) }) {
                            Text(stringResource(R.string.sub_icon_import))
                        }
                        TextButton(enabled = !busy, onClick = { json.launch(arrayOf("*/*")) }) {
                            Text(stringResource(R.string.sub_icon_file))
                        }
                    }
                    OutlinedTextField(value = input, onValueChange = { input = it.take(1048576) }, maxLines = 3,
                        label = { Text(stringResource(R.string.sub_icon_json)) }, modifier = Modifier.fillMaxWidth(),
                        trailingIcon = {
                            TextButton(enabled = !busy && input.isNotBlank(), onClick = {
                                load { SubscriptionIcons.readJson(context, null, input) }
                            }) { Text(stringResource(R.string.sub_icon_import_json)) }
                        })
                    OutlinedTextField(value = query, onValueChange = { query = it; page = 0 },
                        label = { Text(stringResource(R.string.icon_search)) }, singleLine = true,
                        modifier = Modifier.fillMaxWidth())
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Spacer(Modifier.height(12.dp))
                }
            }
            items(batch, key = { it.url }) { icon ->
                val builtin = icon !in icons
                val visible by remember(grid, icon.url) {
                    derivedStateOf { grid.layoutInfo.visibleItemsInfo.any { it.key == icon.url } }
                }
                Column(Modifier.combinedClickable(
                    onClick = { choose(icon.url) },
                    onLongClick = if (builtin) null else ({ remove = icon }),
                    onLongClickLabel = stringResource(R.string.sub_icon_remove),
                ).padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(36.dp)) { if (visible) SourceAvatar(icon.name, icon.url) }
                    Text(icon.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected == icon.url) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
    remove?.let { target ->
        AlertDialog(
            onDismissRequest = { remove = null },
            title = { Text(stringResource(R.string.sub_icon_remove)) },
            text = { Text(target.name) },
            confirmButton = { TextButton(onClick = {
                icons = SubscriptionIcons.store(icons - target)
                remove = null
            }) { Text(stringResource(R.string.common_delete)) } },
            dismissButton = { TextButton(onClick = { remove = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}
