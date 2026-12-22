package com.github.avbox.osc.ui

import android.content.ClipData
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.TmdbEpisode
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.ui.player.LocalPlayerSheetDismiss
import com.github.avbox.osc.ui.player.PlayerPanel
import com.github.avbox.osc.ui.player.PlayerPanelHeader
import kotlinx.coroutines.launch

private val episodeShape = RoundedCornerShape(12.dp)

@Composable
internal fun EpisodeSheet(vm: DetailViewModel, slideFromEnd: Boolean, showQuality: Boolean, poster: String? = null) {
    val show by vm.episodeSheet.collectAsState()
    if (!show) return
    val vodUi by vm.vodUi.collectAsState()
    val info = vodUi?.info ?: return
    val layout = adaptive()
    val qualities by vm.qualityOptions.collectAsState()
    val quality by vm.qualitySelected.collectAsState()
    val list = info.seriesMap?.get(info.playFlag).orEmpty()
    val numbers = remember(list) { episodeNumbersFor(list) }
    val meta = rememberEpisodeMeta(vm, info.name, info.en, info.year, list.size,
        vm.seasonHintFor(info.name, info.playFlag), numbers, info.reverseSort)
    EpisodeDrawer(info, if (showQuality) qualities else emptyList(), quality, meta, poster,
        vm::dismissEpisodeSheet, vm::switchQuality, { vm.seasonHintFor(info.name, it) },
        side = slideFromEnd || layout.split, playingNumbers = numbers,
    ) { flag, index ->
        if (!showQuality || flag != info.playFlag || index != info.playIndex) {
            if (flag != null && flag != info.playFlag) vm.onFlagClick(flag)
            vm.onEpisodeClick(index, tablet = layout.tablet)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EpisodeDrawer(
    info: VodInfo, qualities: List<String>, quality: Int, meta: List<TmdbEpisode>?, poster: String?,
    close: () -> Unit, onQuality: (Int) -> Unit, season: (String?) -> Int?, side: Boolean = true,
    playingNumbers: List<Int> = episodeNumbersFor(info.seriesMap?.get(info.playFlag).orEmpty()),
    onChoose: (String?, Int) -> Unit,
) {
    val flags = remember(info.seriesFlags, info.seriesMap) { episodeLinesFor(info) }
    var flag by remember(info.id, info.playFlag) { mutableStateOf(info.playFlag) }
    val list = info.seriesMap?.get(flag).orEmpty()
    val same = flag == info.playFlag
    val currentNumbers = remember(playingNumbers, info.reverseSort) { episodeLabels(playingNumbers, info.reverseSort) }
    val current = currentNumbers.getOrNull(info.playIndex)
    val numbers = if (same) currentNumbers else remember(list, info.reverseSort) {
        episodeLabels(episodeNumbersFor(list), info.reverseSort)
    }
    var reversed by rememberSaveable(info.id) { mutableStateOf(false) }
    var compact by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val order = remember(numbers, reversed) { if (reversed) numbers.indices.reversed().toList() else numbers.indices.toList() }
    val sameSeason = same || remember(flag, info.playFlag, info.name) { season(flag) == season(info.playFlag) }
    // Metadata is aligned to the playing line. Other lines can omit episodes or belong to another season.
    val entries = when {
        same -> meta
        !sameSeason || meta.isNullOrEmpty() -> null
        else -> remember(numbers, currentNumbers, meta) {
            val byNumber = currentNumbers.zip(meta).toMap()
            numbers.map { byNumber[it] }
        }
    }
    val index = if (same) info.playIndex else if (sameSeason) numbers.indexOf(current) else -1
    val target = order.indexOf(index).coerceAtLeast(0)
    val state = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val summaries = remember(entries) { entries.orEmpty().any { !it?.overview.isNullOrBlank() } }
    LaunchedEffect(flag, target, reversed) {
        if (order.isNotEmpty()) state.scrollToItem(target)
    }
    PlayerPanel(close, fromEnd = side) { _, height ->
        val dismiss = LocalPlayerSheetDismiss.current
        val typing = WindowInsets.isImeVisible
        Column(Modifier.fillMaxSize()) {
            if ((!typing || !side) && height >= 224.dp) {
                PlayerPanelHeader(stringResource(R.string.detail_all_episodes_count, list.size)) {
                    if (summaries && !compact) TextButton(onClick = { expanded = !expanded }) {
                        Text(stringResource(if (expanded) R.string.tablet_hide_summary else R.string.tablet_show_summary),
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (flags.size > 1) EpisodeTabs(flags, flags.indexOf(flag), Modifier.fillMaxWidth().padding(horizontal = 6.dp), indicator = MaterialTheme.colorScheme.primary) { flag = flags[it] }
                if (same && qualities.size > 1) EpisodeTabs(qualities, quality, Modifier.fillMaxWidth().padding(horizontal = 6.dp), MaterialTheme.colorScheme.primary, onQuality)
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                key(flag) {
                    EpisodeJump(Modifier.weight(1f)) { num ->
                        val dest = order.indexOfFirst { numbers[it] == num }
                        if (dest >= 0) scope.launch { state.scrollToItem(dest) }
                        dest >= 0
                    }
                }
                EpisodePosition {
                    if (!same) flag = info.playFlag
                    else if (order.isNotEmpty()) scope.launch { state.scrollToItem(target) }
                }
                EpisodeTool(R.drawable.ic_episode_reverse,
                    if (info.reverseSort != reversed) R.string.detail_order_asc else R.string.detail_order_desc,
                ) { reversed = !reversed }
                EpisodeTool(if (compact) R.drawable.cinema_list else R.drawable.ic_episode_compact,
                    if (compact) R.string.tablet_detailed else R.string.tablet_compact,
                ) { compact = !compact }
            }
            if (compact && list.size > 20 && !typing && height >= 344.dp) {
                val ranges = remember(order, numbers) {
                    order.chunked(20).map { numbers[it.first()].toString() + "–" + numbers[it.last()] }
                }
                val group by remember(state, ranges) {
                    derivedStateOf { if (state.canScrollForward) state.firstVisibleItemIndex / 20 else ranges.lastIndex }
                }
                EpisodeTabs(ranges, group, Modifier.fillMaxWidth().padding(horizontal = 6.dp), indicator = MaterialTheme.colorScheme.primary) { scope.launch { state.scrollToItem(it * 20) } }
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(if (compact) 2 else 1), modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                state = state, contentPadding = PaddingValues(vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(order.size, key = { order[it] }) { row ->
                    // The displayed order may differ from the source order. Only commit on a row tap.
                    val i = order[row]
                    val number = numbers[i]
                    EpisodeEntry(number, list[i].name.orEmpty(), entries?.getOrNull(i),
                        poster?.takeIf(String::isNotBlank) ?: info.pic, same && i == info.playIndex,
                        expanded, compact,
                    ) {
                        onChoose(flag, i)
                        dismiss()
                    }
                }
            }
        }
    }
}

@Composable
private fun EpisodeEntry(
    number: Int, original: String, entry: TmdbEpisode?, poster: String?, playing: Boolean,
    expanded: Boolean, compact: Boolean, choose: () -> Unit,
) {
    val fallback = stringResource(R.string.detail_episode_cover_number, number)
    val title = entry?.name?.takeIf(String::isNotBlank) ?: original.ifBlank { fallback }
    var showOriginal by remember(original) { mutableStateOf(false) }
    if (showOriginal) OriginalEpisodeTitle(original.ifBlank { title }) { showOriginal = false }
    val colors = MaterialTheme.colorScheme
    val ink = if (playing) colors.onPrimaryContainer else colors.onSurface
    Row(
        Modifier.fillMaxWidth().clip(episodeShape)
            .background(if (playing) colors.primaryContainer else colors.surfaceBright.copy(.78f))
            .border(if (playing) 1.2.dp else .8.dp, if (playing) colors.primary else colors.outlineVariant.copy(.55f), episodeShape)
            .combinedClickable(onClick = choose, onLongClick = { showOriginal = true })
            .semantics { selected = playing }
            .heightIn(min = if (compact) 46.dp else 68.dp)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!compact) Box(
            Modifier.sizeIn(minWidth = 24.dp, minHeight = 24.dp).background(ink.copy(.10f), RoundedCornerShape(6.dp))
                .padding(horizontal = 4.dp), contentAlignment = Alignment.Center,
        ) { Text(number.toString(), color = ink, fontSize = 12.sp, maxLines = 1) }
        Column(Modifier.weight(1f)) {
            Text(if (compact) original.ifBlank { fallback } else title, color = ink,
                fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold,
                maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis)
            val summary = entry?.overview
            if (!compact && !summary.isNullOrBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(summary, color = ink.copy(.82f), fontSize = 11.sp, lineHeight = 15.sp,
                    maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (playing) Icon(painterResource(R.drawable.ic_episode_current), null, Modifier.size(16.dp), tint = colors.primary)
        if (!compact && (!entry?.stillPath.isNullOrBlank() || !poster.isNullOrBlank())) {
            val width = if (adaptive().split) 96.dp else 76.dp
            EpisodeArt(entry, original, poster, Modifier.width(width).aspectRatio(16f / 9), targetWidth = width)
        }
    }
}

@Composable
private fun OriginalEpisodeTitle(title: String, dismiss: () -> Unit) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = dismiss,
        text = { Text(title, color = MaterialTheme.colorScheme.onSurface) },
        confirmButton = { TextButton(onClick = {
            scope.launch {
                clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(null, title)))
                dismiss()
            }
        }) { Text(stringResource(android.R.string.copy)) } },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

@Composable
private fun EpisodeJump(modifier: Modifier, jump: (Int) -> Boolean) {
    var input by remember { mutableStateOf("") }
    var missing by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    fun submit() {
        missing = input.toIntOrNull()?.let { !jump(it) } == true
        input = ""
        focus.clearFocus()
    }
    BasicTextField(input, onValueChange = { input = it.filter(Char::isDigit).take(6); missing = false },
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceBright.copy(.78f), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 10.dp),
        textStyle = TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp), singleLine = true,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { submit() }, onDone = { submit() }),
        decorationBox = { inner ->
            Box {
                if (input.isEmpty()) Text(stringResource(if (missing) R.string.tablet_jump_missing else R.string.detail_jump_episode),
                    color = if (missing) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, fontSize = 13.sp, overflow = TextOverflow.Ellipsis)
                inner()
            }
        })
}
