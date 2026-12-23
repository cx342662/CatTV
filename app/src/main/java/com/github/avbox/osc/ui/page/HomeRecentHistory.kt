package com.github.avbox.osc.ui.page

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.sp
import com.github.avbox.osc.util.TmdbImages
import com.github.avbox.osc.ui.components.PosterSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.avbox.osc.R
import com.github.avbox.osc.ui.components.ProvideTmdbPosterLookup
import com.github.avbox.osc.ui.components.VodPoster

@Composable
internal fun HomeRecentHistory(modifier: Modifier = Modifier, vm: HistoryViewModel = viewModel()) {
    val visible by com.github.avbox.osc.util.HomeSettings.historyVisible.collectAsStateWithLifecycle()
    if (!visible) return
    val hidden by vm.incognito.collectAsStateWithLifecycle()
    val records by vm.items.collectAsStateWithLifecycle()
    if (hidden || records.isEmpty()) return
    val progress by vm.playedPercents.collectAsStateWithLifecycle()
    val recent = remember(records) { records.take(12) }
    val context = LocalContext.current
    val ink = MaterialTheme.colorScheme.onSurface
    val totals by vm.episodeTotals.collectAsStateWithLifecycle()
    val metadata by vm.episodeMetadata.collectAsStateWithLifecycle()
    val cardWidth = if (com.github.avbox.osc.ui.adaptive().tablet) com.github.avbox.osc.ui.adaptive().card(true).dp else (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp * .36f).coerceIn(128.dp, 200.dp)
    Column(modifier.fillMaxWidth()) {
        Text("历史观看", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
            color = ink, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
        ProvideTmdbPosterLookup(vm) {
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(recent, key = { HistoryViewModel.key(it) }) { item ->
                    val id = HistoryViewModel.key(item)
                    val episodeKey = vm.episodeMetadataKey(item)
                    val episode = metadata[episodeKey]
                    val percent = progress[id]?.coerceIn(0, 100) ?: 0
                    val backdrop by produceState<String?>(null, id, item.name, item.year) {
                        value = vm.recentBackdrop(item)
                    }
                    LaunchedEffect(episodeKey) { vm.ensureEpisodeMetadata(item) }
                    val image = episode?.stillPath?.takeIf { it.isNotBlank() }?.let { TmdbImages.stillUrl(it) }
                        ?: backdrop?.let { TmdbImages.backdropUrl(it) }
                    val watched = remember(item, totals[id]) { historyEpisode(item, totals[id]) }
                    val label = when {
                        watched.number != null && watched.total != null -> "${watched.number}/${watched.total}"
                        watched.number != null -> stringResource(R.string.history_episode_num, watched.number)
                        else -> item.playNote.orEmpty()
                    }
                    Column(Modifier.width(cardWidth).clickable {
                        context.jumpToDetail(item.id, item.sourceKey, item.name, item.pic)
                    }) {
                        Surface(shape = RoundedCornerShape(12.dp), color = Color.DarkGray, contentColor = Color.White,
                            modifier = Modifier.fillMaxWidth().aspectRatio(5f / 3f)) {
                            Box(Modifier.fillMaxSize()) {
                                VodPoster(name = item.name, pic = item.pic, year = item.year, sourceKey = item.sourceKey,
                                    tmdbCacheOnly = true, altName = item.en, preferredUrl = image, size = PosterSize.LARGE,
                                    modifier = Modifier.fillMaxSize())
                                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                                    0f to Color.Black.copy(alpha = .73f), .44f to Color.Transparent,
                                    1f to Color.Black.copy(alpha = .82f))))
                                Row(Modifier.fillMaxWidth().padding(horizontal = 7.dp, vertical = 5.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(item.sourceName.ifBlank { item.sourceKey.orEmpty() }, Modifier.weight(1f),
                                        fontSize = 10.sp, lineHeight = 14.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(label, Modifier.widthIn(max = cardWidth * .43f), fontSize = 11.sp, lineHeight = 14.sp,
                                        color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Column(Modifier.align(Alignment.BottomCenter).padding(horizontal = 10.dp, vertical = 9.dp),
                                    horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Text("$percent%", color = Color.White, fontSize = 11.sp, lineHeight = 14.sp)
                                    Box(Modifier.fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = .38f), RoundedCornerShape(50))) {
                                        Box(Modifier.fillMaxWidth(percent / 100f).fillMaxHeight().background(Color.White, RoundedCornerShape(50)))
                                    }
                                }
                            }
                        }
                        Text(item.name.orEmpty(), Modifier.padding(top = 6.dp), color = ink,
                            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
