package com.github.avbox.osc.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.ShareEntry
import com.github.avbox.osc.ui.components.glassTopBarSurface

@Composable
internal fun DetailSelectionControls(
    activity: DetailActivity, vm: DetailViewModel, source: String, flags: List<String>,
    currentFlag: String, shares: List<ShareEntry>,
) {
    val sources by vm.sourceChips.collectAsState()
    val searching by vm.sourcesSearching.collectAsState()
    var expanded by remember { mutableStateOf(-1) }

    val ink = LocalContentColor.current
    val compact = !adaptive().tablet
    Row(Modifier.fillMaxWidth().padding(horizontal = if (compact) 10.dp else 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.widthIn(max = if (compact) 120.dp else 132.dp)) {
            Text(source.ifBlank { "站点" }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(ink.copy(alpha = .19f))
                    .clickable { vm.refreshSourceChoices(); expanded = 0 }.padding(horizontal = if (compact) 9.dp else 12.dp, vertical = if (compact) 6.dp else 9.dp),
                color = ink, style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge)
            if (expanded == 0) SourcePicker(vm, source, sources, searching) { expanded = -1 }
        }
        Box(Modifier.padding(horizontal = if (compact) 7.dp else 10.dp).size(1.dp, 18.dp).background(ink.copy(alpha = .32f)))
        val scroll = rememberScrollState()
        Row(Modifier.weight(1f).horizontalScroll(scroll), verticalAlignment = Alignment.CenterVertically) {
            flags.forEach { flag ->
                val active = flag == currentFlag
                Column(Modifier.clickable { vm.onFlagClick(flag) }.padding(horizontal = if (compact) 10.dp else 14.dp, vertical = if (compact) 4.dp else 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(flag, maxLines = 1, style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleSmall,
                        color = ink.copy(alpha = if (active) 1f else .92f))
                    Box(Modifier.padding(top = 4.dp).size(if (compact) 30.dp else 22.dp, if (compact) 2.dp else 3.dp).background(
                        if (active) ink else Color.Transparent, RoundedCornerShape(50)))
                }
            }

        }
        CheckSharesButton(shares, compact = compact)
    }
}

internal data class DetailSheetColors(val panel: Color, val ink: Color, val accent: Color, val muted: Color)

private val LightSheet = DetailSheetColors(Color(0xFFF6F8FC), Color(0xFF192331), Color(0xFF294F79), Color(0xFFE4EBF4))
private val DarkSheet = DetailSheetColors(Color(0xFF1C2028), Color(0xFFF4F6FC), Color(0xFFB4D4FF), Color(0xFF303846))

@Composable
internal fun detailSheetColors(): DetailSheetColors =
    if (MaterialTheme.colorScheme.surface.luminance() < .4f) DarkSheet else LightSheet

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SourcePicker(vm: DetailViewModel, source: String, sources: List<DetailViewModel.SourceChip>,
                         searching: Boolean, close: () -> Unit) {
    val info = vm.vodInfo ?: return
    val active = info.sourceKey ?: vm.firstsourceKey
    val choices = (listOf(DetailViewModel.SourceChip(active, source)) + sources).distinctBy { it.key }
    var filter by remember(active) { mutableStateOf<String?>(null) }
    val rows = choices.filter { filter == null || filter == it.key }
    val (panel, ink, accent, muted) = detailSheetColors()
    ModalBottomSheet(onDismissRequest = close, containerColor = panel, contentColor = ink,
        dragHandle = { BottomSheetDefaults.DragHandle(color = ink.copy(alpha = .48f)) },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.76f).padding(horizontal = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.detail_available_sites), Modifier.weight(1f), color = ink, style = MaterialTheme.typography.headlineSmall)
                if (searching) CircularProgressIndicator(Modifier.size(18.dp), color = accent, strokeWidth = 2.dp)
                TextButton(onClick = close) { Text(stringResource(R.string.common_done), color = accent) }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(choices.size + 1) { i ->
                    val chip = choices.getOrNull(i - 1)
                    val label = chip?.name ?: stringResource(R.string.common_all)
                    val selected = filter == chip?.key
                    FilterChip(selected = selected, border = null,
                        colors = FilterChipDefaults.filterChipColors(containerColor = muted,
                            selectedContainerColor = accent, labelColor = ink, selectedLabelColor = panel), onClick = { filter = chip?.key },
                        label = { Text(label + " · " + if (chip == null) choices.size else 1, color = if (selected) panel else ink) },
                        shape = RoundedCornerShape(50))
                }
            }
            LazyVerticalGrid(columns = GridCells.Adaptive(136.dp), modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                items(rows, key = { it.key }) { chip ->
                    val current = chip.key == active
                    val item = if (current) null else vm.candidateForKey(chip.key)
                    val title = item?.name ?: info.name.orEmpty()
                    val note = (if (current) info.note else item?.note).orEmpty()
                    Column(Modifier.clip(RoundedCornerShape(14.dp)).clickable(enabled = current || item != null) {
                        close()
                        if (!current && item != null) vm.switchSource(item)
                    }, horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(14.dp))) {
                            com.github.avbox.osc.ui.components.VodPoster(name = title,
                                pic = item?.pic?.takeIf { it.isNotBlank() } ?: info.pic,
                                sourceKey = chip.key, resolveTmdb = false, modifier = Modifier.fillMaxSize())
                            Text(chip.name, Modifier.background(Color.Black.copy(alpha = .68f), RoundedCornerShape(bottomEnd = 10.dp))
                                .padding(7.dp), color = Color.White, style = MaterialTheme.typography.labelMedium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (note.isNotBlank()) Text(note, Modifier.align(Alignment.BottomStart).fillMaxWidth()
                                .background(Color.Black.copy(alpha = .6f)).padding(6.dp), color = Color.White,
                                style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(title, Modifier.padding(top = 6.dp), color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (current) Text(stringResource(R.string.detail_current_site), color = accent,
                            style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}
