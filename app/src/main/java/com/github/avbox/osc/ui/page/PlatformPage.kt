package com.github.avbox.osc.ui.page

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.avbox.osc.R
import com.github.avbox.osc.ui.rememberPosterEntrance
import com.github.avbox.osc.util.PosterMotion
import com.github.avbox.osc.bean.ChartFeed
import com.github.avbox.osc.bean.ChartTitle
import com.github.avbox.osc.bean.PlatformFilter
import com.github.avbox.osc.ui.ConfigManageActivity
import java.time.LocalDate
import java.util.Locale

@Composable
internal fun PlatformPage(feed: ChartFeed, initialLatest: Boolean, background: HomeBackground, dismiss: () -> Unit) {
    val context = LocalContext.current
    var latest by rememberSaveable(feed) { mutableStateOf(initialLatest) }
    var period by rememberSaveable(feed) { mutableIntStateOf(0) }
    val filter = PlatformFilter(latest, period, LocalDate.now())
    val query = filter.takeIf { latest || period != 0 }
    val vm = if (query == null) chartModel(feed) else viewModel<ChartViewModel>(key = "platform_${feed.name}")
    val state = rememberChart(feed, vm, preview = false, filter = query)
    val picks by produceState<List<ChartTitle>?>(null, feed) { value = vm.picks(context, feed) }
    DiscoveryDialog(background, dismiss) {
        PlatformContent(state, filter, picks, platformMarks[feed]?.imageUrl(), dismiss,
            { latest = it.latest; period = it.period }, { vm.open(feed, state.epoch, true, query) }, vm::next,
            { ConfigManageActivity.start(context, ConfigMode.Tmdb) }, { context.jumpToSourcePicker(it.name) })
    }
}

@Composable
internal fun DiscoveryDialog(background: HomeBackground, dismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false,
        decorFitsSystemWindows = false)) {
        val view = LocalView.current
        val light = background.ink == Color.Black
        LaunchedEffect(view, light) {
            val window = (view.parent as? DialogWindowProvider)?.window ?: return@LaunchedEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = light
                isAppearanceLightNavigationBars = light
            }
        }
        DiscoverySurface(background, Modifier.fillMaxSize(), content)
    }
}

@Composable
internal fun DiscoveryHeader(title: String, dismiss: () -> Unit, refresh: () -> Unit, loading: Boolean) {
    val ink = MaterialTheme.colorScheme.onSurface
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = dismiss) { Icon(Icons.AutoMirrored.Rounded.ArrowBack,
            stringResource(R.string.common_back), tint = ink) }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Text(title, color = ink, fontWeight = FontWeight.Bold, fontSize = 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = refresh, enabled = !loading) {
            Icon(Icons.Rounded.Refresh, stringResource(R.string.common_refresh), tint = ink.copy(if (loading) .4f else 1f))
        }
    }
}

@Composable
private fun periodLabel(value: Int): String = when {
    value < 0 -> stringResource(R.string.discovery_days, -value)
    value > 0 -> stringResource(R.string.discovery_year, value)
    else -> stringResource(R.string.discovery_all_years)
}

@Composable
private fun PeriodPicker(filter: PlatformFilter, dismiss: () -> Unit, select: (Int) -> Unit) {
    val options = remember(filter.today.year) { listOf(0, -30, -90) + (filter.today.year downTo 1940) }
    val colors = MaterialTheme.colorScheme
    AlertDialog(onDismissRequest = dismiss, title = { Text(stringResource(R.string.discovery_air_date)) }, text = {
        LazyVerticalGrid(GridCells.Adaptive(78.dp), Modifier.heightIn(max = 340.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(options, key = { it }) { value ->
                val active = filter.period == value
                Box(Modifier.clip(RoundedCornerShape(13.dp))
                    .background(if (active) colors.primary else colors.surfaceContainerHighest)
                    .semantics { selected = active }.clickable(role = Role.RadioButton) { select(value) }.heightIn(min = 44.dp).padding(4.dp),
                    contentAlignment = Alignment.Center) {
                    Text(periodLabel(value), style = MaterialTheme.typography.labelLarge,
                        color = if (active) colors.onPrimary else colors.onSurface)
                }
            }
        }
    }, confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.common_cancel)) } })
}

@Composable
internal fun PlatformContent(
    state: ChartState, filter: PlatformFilter, picks: List<ChartTitle>?, logo: String?,
    dismiss: () -> Unit, change: (PlatformFilter) -> Unit, refresh: () -> Unit, loadMore: () -> Unit,
    configure: () -> Unit, open: (ChartTitle) -> Unit,
) {
    val ink = MaterialTheme.colorScheme.onSurface
    val dark = ink.luminance() > .5f
    val mark = platformMarks[state.feed]
    val title = state.feed.title()
    var choosing by rememberSaveable { mutableStateOf(false) }
    if (choosing) PeriodPicker(filter, { choosing = false }) {
        choosing = false
        if (it != filter.period) change(filter.copy(period = it))
    }
    val local = state.status in listOf(ChartStatus.DISABLED, ChartStatus.UNCONFIGURED, ChartStatus.FAILED)
    val rows = remember(state.items, picks, local, filter) {
        if (local) filter.filterPicks(picks.orEmpty()) else state.items
    }
    val loading = state.status == ChartStatus.LOADING || local && picks == null
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        DiscoveryHeader(title, dismiss, refresh, loading)
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 14.dp)) {
            val wrap = maxWidth < 311.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            val columns = if (maxWidth < 480.dp) 3 else (maxWidth.value / 128).toInt().coerceIn(4, 10)
            val entrance = rememberPosterEntrance(PosterMotion.Cascade)
            key(state.feed, filter) {
                val grid = rememberLazyGridState()
                val animation = entrance.bind(grid, rows.size)
                LazyVerticalGrid(GridCells.Fixed(columns), Modifier.fillMaxSize().then(animation?.backdrop() ?: Modifier), state = grid,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)) {
                    item("controls", span = { GridItemSpan(maxLineSpan) }) {
                        Column {
                            @Composable fun dates() {
                                Row(Modifier.clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button) { choosing = true }
                                    .padding(vertical = 12.dp, horizontal = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.FilterList, stringResource(R.string.discovery_air_date),
                                        Modifier.size(18.dp), tint = ink)
                                    Text(periodLabel(filter.period), Modifier.padding(start = 4.dp),
                                        fontSize = 13.sp, fontWeight = FontWeight.Medium, color = ink)
                                }
                            }
                            @Composable fun sorting() {
                                listOf(true, false).forEach { newest ->
                                    val selected = filter.latest == newest
                                    Text(stringResource(if (newest) R.string.discovery_latest else R.string.discovery_hot),
                                        Modifier.clip(RoundedCornerShape(14.dp))
                                            .background(if (selected) ink.copy(.12f) else Color.Transparent)
                                            .semantics { this.selected = selected }.clickable(role = Role.Tab) { change(filter.copy(latest = newest)) }
                                            .padding(vertical = 9.dp, horizontal = 9.dp),
                                        fontSize = 14.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        color = ink.copy(if (selected) 1f else .67f))
                                }
                            }
                            Row(Modifier.fillMaxWidth().heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically) {
                                ServiceLogo(title, mark, logo, Modifier.size(82.dp, 42.dp), ink, dark)
                                Spacer(Modifier.width(10.dp))
                                if (!wrap) sorting()
                                Spacer(Modifier.weight(1f))
                                dates()
                            }
                            if (wrap) Row { sorting() }
                            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                            if (local || state.status == ChartStatus.STALE) {
                                ChartNotice(state.status, refresh, configure)
                                if (local && rows.isNotEmpty()) Text(stringResource(R.string.discovery_only_picks),
                                    color = ink.copy(.72f), style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                    if (!loading && rows.isEmpty()) item("empty", span = { GridItemSpan(maxLineSpan) }) {
                        Column(Modifier.padding(vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(stringResource(R.string.discovery_no_show), color = ink, fontWeight = FontWeight.Medium)
                            if (filter.period != 0) TextButton(onClick = { change(filter.copy(period = 0)) }) {
                                Text(stringResource(R.string.discovery_see_all), color = ink)
                            }
                        }
                    }
                    itemsIndexed(rows, key = { _, row -> row.id }) { index, row ->
                        PlatformPoster(row, ink, animation?.card(index) ?: Modifier,
                            animation?.caption(index) ?: Modifier) { open(row) }
                    }
                    if (state.more) item("more", span = { GridItemSpan(maxLineSpan) }) {
                        if (state.appendError) {
                            TextButton(onClick = loadMore) { Text(stringResource(R.string.common_retry), color = ink) }
                        } else {
                            LaunchedEffect(state.page) { if (!state.appending) loadMore() }
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    }
                    if (rows.isNotEmpty() && !state.more) item("credit", span = { GridItemSpan(maxLineSpan) }) {
                        Text(stringResource(R.string.discovery_attribution), color = ink.copy(.64f),
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun PlatformPoster(row: ChartTitle, ink: Color, modifier: Modifier, caption: Modifier, open: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    val chip = Modifier.padding(5.dp).background(Color(0xC2101016), RoundedCornerShape(8.dp)).padding(6.dp, 3.dp)
    Column(modifier.clip(shape).clickable(role = Role.Button, onClick = open)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3).clip(shape).background(ink.copy(.08f))) {
            DiscoveryArtwork(Cover(row.name, row.poster, still = row.still), Modifier.fillMaxSize(), wide = false)
            if (row.year > 0) Text(row.year.toString(), Modifier.align(Alignment.TopStart).then(chip),
                fontSize = 11.sp, color = Color.White, fontWeight = FontWeight.Bold)
            if (row.rating > 0) Row(Modifier.align(Alignment.BottomStart).then(chip),
                verticalAlignment = Alignment.CenterVertically) {
                val gold = Color(0xFFFFD78D)
                Icon(Icons.Rounded.Star, null, Modifier.size(13.dp), tint = gold)
                Text(String.format(Locale.ROOT, "%.1f", row.rating), Modifier.padding(start = 3.dp), color = gold,
                    fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
        Text(row.name, caption.padding(top = 6.dp, start = 2.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
            fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium, color = ink)
    }
}
