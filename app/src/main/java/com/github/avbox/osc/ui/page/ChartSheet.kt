@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.github.avbox.osc.ui.page

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.avbox.osc.R
import com.github.avbox.osc.ui.PosterEntrance
import com.github.avbox.osc.ui.PosterAnimation
import com.github.avbox.osc.ui.rememberPosterEntrance
import com.github.avbox.osc.ui.LocalPosterEffect
import com.github.avbox.osc.util.PosterMotion
import com.github.avbox.osc.bean.ChartFeed
import com.github.avbox.osc.bean.PlatformFilter
import com.github.avbox.osc.bean.ChartTitle
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.ui.ConfigManageActivity
import com.github.avbox.osc.ui.PartitionListActivity
import com.github.avbox.osc.ui.components.VodPoster
import java.util.Locale

@Composable
internal fun ChartFeed.title(): String = when (this) {
    ChartFeed.NETFLIX -> "Netflix"
    ChartFeed.DISNEY -> "Disney+"
    ChartFeed.APPLE -> "Apple TV+"
    ChartFeed.HBO -> "HBO"
    ChartFeed.HULU -> "Hulu"
    ChartFeed.HUNAN -> stringResource(R.string.discovery_hunan)
    ChartFeed.DRAGON -> stringResource(R.string.discovery_dragon)
    ChartFeed.TVB -> stringResource(R.string.discovery_tvb)
    ChartFeed.TVN -> "tvN"
    ChartFeed.JTBC -> "JTBC"
    ChartFeed.SBS -> "SBS"
    ChartFeed.TVTOKYO -> stringResource(R.string.discovery_tvtokyo)
    ChartFeed.FUJI -> stringResource(R.string.discovery_fuji)
    ChartFeed.TBS -> "TBS"
    ChartFeed.NHK -> stringResource(R.string.discovery_nhk)
    ChartFeed.BBC -> "BBC One"
    ChartFeed.AMC -> "AMC"
    ChartFeed.FX -> "FX"
    ChartFeed.MAX -> "Max"
    ChartFeed.PEACOCK -> "Peacock"
    ChartFeed.CN_DRAMA -> stringResource(R.string.discovery_cn_drama)
    ChartFeed.HK_DRAMA -> stringResource(R.string.discovery_hk_drama)
    ChartFeed.KR_DRAMA -> stringResource(R.string.discovery_kr_drama)
    ChartFeed.JP_DRAMA -> stringResource(R.string.discovery_jp_drama)
    ChartFeed.US_DRAMA -> stringResource(R.string.discovery_us_drama)
    ChartFeed.CN_ANIME -> stringResource(R.string.discovery_cn_anime)
    ChartFeed.JP_ANIME -> stringResource(R.string.discovery_jp_anime)
    ChartFeed.DOCS -> stringResource(R.string.discovery_docs)
    ChartFeed.CN_MOVIE -> stringResource(R.string.discovery_cn_movie)
    ChartFeed.ACTION -> stringResource(R.string.discovery_action)
    ChartFeed.SCIFI -> stringResource(R.string.discovery_scifi)
    ChartFeed.ANIMATED -> stringResource(R.string.discovery_animated)
    ChartFeed.MYSTERY -> stringResource(R.string.discovery_mystery)
    ChartFeed.PRIME -> "Prime Video"
    ChartFeed.PARAMOUNT -> "Paramount+"
    ChartFeed.TENCENT -> stringResource(R.string.discovery_tencent)
    ChartFeed.IQIYI -> stringResource(R.string.discovery_iqiyi)
    ChartFeed.YOUKU -> stringResource(R.string.discovery_youku)
    ChartFeed.MANGO -> stringResource(R.string.discovery_mango)
    ChartFeed.BILIBILI -> stringResource(R.string.discovery_bilibili)
    ChartFeed.TODAY -> stringResource(R.string.discovery_today)
    ChartFeed.WEEK -> stringResource(R.string.discovery_week)
    ChartFeed.MOVIES -> stringResource(R.string.discovery_movies)
    ChartFeed.SERIES -> stringResource(R.string.discovery_series)
    ChartFeed.TOP_MOVIES -> stringResource(R.string.discovery_top_movies)
    ChartFeed.TOP_SERIES -> stringResource(R.string.discovery_top_series)
    ChartFeed.VARIETY -> stringResource(R.string.discovery_recent)
}

@Composable
internal fun chartModel(feed: ChartFeed): ChartViewModel = viewModel(key = "chart_${feed.name}")

@Composable
internal fun rememberChart(
    feed: ChartFeed, vm: ChartViewModel, preview: Boolean, filter: PlatformFilter? = null,
): ChartState {
    val epoch by vm.epoch.collectAsStateWithLifecycle()
    val current by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(feed, epoch, vm, filter) {
        if (preview) kotlinx.coroutines.delay(120)
        vm.open(feed, epoch, filter = filter)
    }
    return current.takeIf { it.feed == feed && it.epoch == epoch && it.filter == filter }
        ?: ChartState(feed, epoch, filter = filter)
}

internal data class ChartAlternative(
    val section: String? = null,
    val videos: List<Movie.Video> = emptyList(),
    val picks: List<ChartTitle> = emptyList(),
    val loading: Boolean = false,
    val openAll: (() -> Unit)? = null,
)

@Composable
internal fun ChartSheet(
    initialFeed: ChartFeed, home: HomeViewModel, background: HomeBackground, dismiss: () -> Unit,
    latest: Boolean = false,
) {
    if (initialFeed.network > 0) {
        PlatformPage(initialFeed, latest, background, dismiss)
        return
    }
    val context = LocalContext.current
    var feed by rememberSaveable(initialFeed) { mutableStateOf(initialFeed) }
    val vm = chartModel(feed)
    val state = rememberChart(feed, vm, preview = false)
    DiscoveryDialog(background, dismiss) {
        val alternative = if (state.items.isEmpty() && state.status != ChartStatus.LOADING) {
            chartAlternative(home, vm, feed)
        } else ChartAlternative()
        ChartContent(
            state, alternative, Modifier.fillMaxSize(),
            select = { feed = it }, dismiss = dismiss,
            refresh = { vm.open(feed, state.epoch, true) }, loadMore = vm::next,
            configure = { ConfigManageActivity.start(context, ConfigMode.Tmdb) },
            find = { context.jumpToSourcePicker(it.name) },
            play = { handleCardClick(home, it, context) },
        )
    }
}

@Composable
internal fun chartAlternative(home: HomeViewModel, vm: ChartViewModel, feed: ChartFeed): ChartAlternative {
    val context = LocalContext.current
    val parts by home.partitions.collectAsStateWithLifecycle()
    val rec by home.rec.collectAsStateWithLifecycle()
    val match = remember(parts, feed, rec.videos.isEmpty()) {
        if (feed == ChartFeed.TODAY && rec.videos.isNotEmpty()) null else chartPartition(feed, parts)
    }
    if (match != null) {
        LaunchedEffect(match.sort, match.state) {
            if (match.state == HomeViewModel.PartitionState.Idle) home.ensureHeroLoaded(match.sort.id.orEmpty())
        }
        val motion = LocalPosterEffect.current
        return ChartAlternative(
            match.sort.name, match.videos,
            loading = match.state == HomeViewModel.PartitionState.Idle || match.state == HomeViewModel.PartitionState.Loading,
            openAll = { PartitionListActivity.startForPartition(context, match.sort, motion?.encode()) },
        )
    }
    if (feed.type == null && rec.videos.isNotEmpty()) {
        return ChartAlternative(stringResource(R.string.home_recommend), rec.videos)
    }
    val curated by key(feed) {
        produceState<List<ChartTitle>?>(null, vm) { value = vm.picks(context, feed) }
    }
    return ChartAlternative(picks = curated.orEmpty(), loading = curated == null)
}

@Composable
internal fun ChartContent(
    state: ChartState, alternative: ChartAlternative, modifier: Modifier,
    select: (ChartFeed) -> Unit, dismiss: () -> Unit, refresh: () -> Unit, loadMore: () -> Unit,
    configure: () -> Unit, find: (ChartTitle) -> Unit, play: (Movie.Video) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth().safeDrawingPadding()) {
        DiscoveryHeader(stringResource(R.string.discovery_charts), dismiss, refresh,
            state.status == ChartStatus.LOADING || state.appending)
        val chartTabs = ChartFeed.charts
        val chips = androidx.compose.foundation.lazy.rememberLazyListState()
        LaunchedEffect(state.feed) { chips.scrollToItem(chartTabs.indexOf(state.feed).coerceAtLeast(0)) }
        LazyRow(state = chips, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(chartTabs, key = { it.name }) { feed ->
                FilterChip(selected = feed == state.feed, onClick = { select(feed) },
                    label = { Text(feed.title()) },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = colors.surface.copy(.55f), labelColor = colors.onSurface,
                        selectedContainerColor = colors.primary, selectedLabelColor = colors.onPrimary,
                    ))
            }
        }
        val entrance = rememberPosterEntrance(PosterMotion.Orbit)
        key(state.feed, state.epoch) {
            ChartResults(entrance, state, alternative, Modifier.weight(1f).padding(horizontal = 16.dp), refresh, loadMore, configure, find, play)
        }
    }
}

@Composable
private fun ChartResults(
    entrance: PosterEntrance,
    state: ChartState, alternative: ChartAlternative, modifier: Modifier, refresh: () -> Unit, loadMore: () -> Unit,
    configure: () -> Unit, find: (ChartTitle) -> Unit, play: (Movie.Video) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val ranked = state.items.isNotEmpty()
    val posters = state.items.ifEmpty { alternative.picks }
    val loading = state.status == ChartStatus.LOADING || alternative.loading
    val source = when {
        ranked -> stringResource(R.string.discovery_live, state.feed.title())
        alternative.section != null -> stringResource(R.string.discovery_source, alternative.section)
        alternative.picks.isNotEmpty() -> stringResource(when {
            state.feed.network > 0 -> R.string.discovery_world
            state.feed == ChartFeed.VARIETY -> R.string.discovery_variety
            state.feed.type == "tv" -> R.string.discovery_recommend_tv
            state.feed.type == "movie" -> R.string.discovery_recommend_movie
            else -> R.string.discovery_top_pick
        })
        else -> null
    }
    val grid = rememberLazyGridState()
    val animation = entrance.bind(grid, posters.size + alternative.videos.size)
    LazyVerticalGrid(GridCells.Adaptive(98.dp), modifier.then(animation?.backdrop() ?: Modifier), state = grid,
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp)) {
        item("status", span = { GridItemSpan(maxLineSpan) }) {
            Column {
                ChartNotice(state.status, refresh, configure)
                if (source != null) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(source, Modifier.weight(1f), color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    alternative.openAll?.let { open -> TextButton(onClick = open) {
                        Text(stringResource(R.string.discovery_view_category), color = colors.onSurface)
                    } }
                }
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                if (!loading && source == null) Text(stringResource(R.string.common_empty_content), color = colors.onSurfaceVariant)
            }
        }
        itemsIndexed(posters, key = { _, title -> title.type + title.id }) { index, title ->
            val type = stringResource(if (title.type == "tv") R.string.tablet_match_series else R.string.tablet_match_movie)
            val year = title.year.takeIf { it > 0 }?.toString()
            ChartPoster(
                title.name, listOfNotNull(year, type).joinToString(" · "), if (ranked) index + 1 else null,
                title.rating, { find(title) }, animation, index,
            ) {
                DiscoveryArtwork(Cover(title.name, title.poster, still = title.still), Modifier.fillMaxSize(), wide = false)
            }
        }
        itemsIndexed(alternative.videos, key = { i, _ -> "site$i" }) { index, item ->
            val description = listOfNotNull(item.year.takeIf { it > 0 }?.toString(), item.note?.takeIf(String::isNotBlank))
                .joinToString(" · ")
            ChartPoster(item.name.orEmpty(), description, null, 0.0, { play(item) }, animation, posters.size + index) {
                VodPoster(item.name, item.pic, Modifier.fillMaxSize(), year = item.year, sourceKey = item.sourceKey)
            }
        }
        if (state.more) item("more", span = { GridItemSpan(maxLineSpan) }) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (state.appendError) Text(stringResource(R.string.discovery_append_error), color = colors.error)
                if (state.appending) LinearProgressIndicator(Modifier.fillMaxWidth())
                else FilledTonalButton(onClick = loadMore) {
                    Text(stringResource(if (state.appendError) R.string.common_retry else R.string.discovery_more))
                }
            }
        }
        if (posters.isNotEmpty()) item("credit", span = { GridItemSpan(maxLineSpan) }) {
            Text(stringResource(R.string.discovery_attribution), style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant)
        }
    }
}

@Composable
internal fun ChartNotice(status: ChartStatus, refresh: () -> Unit, configure: () -> Unit) {
    val label = when (status) {
        ChartStatus.DISABLED -> R.string.discovery_disabled
        ChartStatus.UNCONFIGURED -> R.string.discovery_missing
        ChartStatus.FAILED -> R.string.discovery_failure
        ChartStatus.EMPTY -> R.string.discovery_empty
        ChartStatus.STALE -> R.string.discovery_stale
        else -> return
    }
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp)
        .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(16.dp))
        .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface)
        if (status == ChartStatus.STALE || status == ChartStatus.FAILED) {
            TextButton(onClick = refresh) { Text(stringResource(R.string.common_retry)) }
        } else TextButton(onClick = configure) { Text(stringResource(R.string.discovery_configure)) }
    }
}

@Composable
private fun ChartPoster(
    name: String, subtitle: String, rank: Int?, rating: Double,
    onClick: () -> Unit, animation: PosterAnimation?, index: Int, poster: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val caption = animation?.caption(index) ?: Modifier
    Column((animation?.card(index) ?: Modifier).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3).clip(RoundedCornerShape(12.dp)).background(colors.surfaceVariant)) {
            poster()
            if (rank != null) Text(rank.toString(),
                Modifier.align(Alignment.TopStart).background(
                    if (rank <= 3) colors.primary else Color(0xDC171721), RoundedCornerShape(bottomEnd = 12.dp))
                    .padding(horizontal = 9.dp, vertical = 4.dp),
                color = if (rank <= 3) colors.onPrimary else Color.White, fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.labelLarge)
            if (rating > 0) Text(String.format(Locale.ROOT, "%.1f", rating),
                Modifier.align(Alignment.BottomEnd).padding(6.dp).background(Color(0xDC171721), RoundedCornerShape(8.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp), color = Color(0xFFFFDF90),
                style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        }
        Text(name, caption.padding(top = 6.dp), color = colors.onSurface, fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (subtitle.isNotBlank()) Text(subtitle, caption, color = colors.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
    }
}
