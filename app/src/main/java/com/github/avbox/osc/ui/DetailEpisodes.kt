package com.github.avbox.osc.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextButton
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalDensity
import coil3.imageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.compose.rememberConstraintsSizeResolver
import coil3.compose.rememberAsyncImagePainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.drawWithContent
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.TmdbEpisode
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.data.EpisodeMatcher
import com.github.avbox.osc.ui.components.glassTopBarSurface
import com.github.avbox.osc.ui.components.AVBoxBottomSheet
import com.github.avbox.osc.ui.components.LocalSheetDismiss
import com.github.avbox.osc.ui.theme.filterChipColors
import com.github.avbox.osc.util.TmdbImages
import kotlinx.coroutines.launch

private val EpisodeThumbWidth = 210.dp

private const val EpisodeSheetHeightFraction = 0.94f

@Composable
internal fun EpisodeRow(
    vm: DetailViewModel,
    info: VodInfo,
    episodes: List<VodInfo.VodSeries>,
    playIndex: Int,
    currentFlag: String?,
    episodeNumbers: List<Int>,
    episodeMeta: List<TmdbEpisode>?,
    cover: String?,
    selectionControls: @Composable () -> Unit = {},
) {
    val watchProgress by vm.episodeProgress.collectAsState()
    LaunchedEffect(info.sourceKey, info.id, currentFlag, info.reverseSort, playIndex) { vm.loadEpisodeProgress(info) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 16.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionTitleIcon(painterResource(R.drawable.ic_detail_episodes))
            Text(
                text = stringResource(R.string.detail_episodes),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .padding(start = 8.dp, end = 8.dp),
            )
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                selectionControls()
                PillAction(iconRes = R.drawable.ic_episode_reverse,
                    text = stringResource(if (info.reverseSort) R.string.detail_order_asc else R.string.detail_order_desc),
                    onClick = { vm.toggleReverse() })
                PillAction(iconRes = R.drawable.ic_episode_grid_all, text = stringResource(R.string.common_all), onClick = { vm.showEpisodeSheet() })
            }
        }
        val listState = rememberLazyListState()
        var prevReverseSort by remember { mutableStateOf(info.reverseSort) }
        val thumbnails = !cover.isNullOrBlank() || !episodeMeta.isNullOrEmpty()
        LaunchedEffect(playIndex, currentFlag, episodes.size, info.reverseSort) {
            if (episodes.isEmpty()) return@LaunchedEffect
            val reverseChanged = info.reverseSort != prevReverseSort
            prevReverseSort = info.reverseSort
            if (reverseChanged) {
                listState.scrollToItem(0)
            } else if (playIndex >= 0) {
                listState.scrollToItem(minOf(playIndex, episodes.size - 1))
            }
        }
        LazyRow(
            state = listState,
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            itemsIndexed(episodes) { index, ep ->
                if (thumbnails && !com.github.avbox.osc.bean.StreamLabels.isQuality(ep.name)) {
                    EpisodeCard(
                        name = ep.name ?: (index + 1).toString(),
                        episodeNumber = episodeNumbers.getOrNull(index)?.takeIf { it > 0 } ?: (index + 1),
                        episode = episodeMeta?.getOrNull(index),
                        watchedFraction = watchProgress[index],
                        cover = cover,
                        selected = index == playIndex,
                        onClick = { vm.onEpisodeClick(index) },
                    )
                } else {
                    EpisodeNameCard(
                        name = ep.name ?: (index + 1).toString(),
                        selected = index == playIndex,
                        onClick = { vm.onEpisodeClick(index) },
                        modifier = Modifier.fillParentMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
internal fun rememberEpisodeMeta(
    vm: DetailViewModel,
    name: String?,
    altName: String?,
    year: Int,
    episodeCount: Int,
    seasonHint: Int?,
    episodeNumbers: List<Int>,
    reversed: Boolean,
): List<TmdbEpisode>? {
    val enabled = !name.isNullOrBlank() && episodeCount > 0
    val sourceOrder = remember(episodeNumbers, reversed) {
        if (reversed) episodeNumbers.reversed() else episodeNumbers
    }
    val epoch by TmdbImages.configEpoch.collectAsState()
    LaunchedEffect(vm, name, altName, year, episodeCount, seasonHint, sourceOrder, epoch) {
        vm.ensureTmdbEpisodeMeta(name, altName, year, episodeCount, seasonHint, sourceOrder)
    }
    val meta by vm.tmdbEpisodeMeta.collectAsState()
    if (!enabled) return null
    return if (reversed) meta?.asReversed() else meta
}

@Composable
private fun episodeThumbnailRequest(url: String): ImageRequest {
    val context = LocalContext.current
    val width = with(LocalDensity.current) { EpisodeThumbWidth.roundToPx() }
    val height = (width * 9 / 16).coerceAtLeast(1)
    return remember(context, url, width, height) {
        ImageRequest.Builder(context).data(url).size(width, height)
            .scale(coil3.size.Scale.FILL).build()
    }
}

@Composable
internal fun PrefetchEpisodeThumbnails(episodes: List<TmdbEpisode>?, playIndex: Int) {
    val context = LocalContext.current
    val start = playIndex.coerceIn(0, (episodes.orEmpty().size - 1).coerceAtLeast(0))
    val requests = episodes.orEmpty().drop(start).take(3).mapNotNull { episode ->
        episode.stillPath.takeIf { it.isNotBlank() }?.let { episodeThumbnailRequest(TmdbImages.stillUrl(it)) }
    }
    DisposableEffect(requests) {
        val jobs = requests.map { context.imageLoader.enqueue(it) }
        onDispose { jobs.forEach { it.dispose() } }
    }
}

@Composable
private fun EpisodeCard(
    name: String,
    episodeNumber: Int,
    episode: TmdbEpisode?,
    watchedFraction: Float?,
    cover: String?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val stillPath = episode?.stillPath.orEmpty()
    val number = episode?.episodeNumber?.takeIf { it > 0 } ?: episodeNumber
    val numberLabel = stringResource(R.string.detail_episode_cover_number, number)
    val rawTitle = episode?.name?.takeIf { it.isNotBlank() } ?: name
    val title = rawTitle.replace(Regex("^第[0-9零一二三四五六七八九十百]+[集话話]\\s*[·:：.、-]?\\s*"), "").trim()
    val heading = if (title.isBlank() || title == number.toString()) numberLabel else "$numberLabel · $title"
    Column(
        modifier = Modifier
            .width(EpisodeThumbWidth)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(12.dp))
                .background(detailCardColor())
                .then(
                    if (selected) {
                        Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp))
                    } else {
                        Modifier
                    },
                ),
        ) {
            if (!cover.isNullOrBlank()) {
                AsyncImage(
                    model = episodeThumbnailRequest(cover),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (stillPath.isNotEmpty()) {
                AsyncImage(
                    model = episodeThumbnailRequest(TmdbImages.stillUrl(stillPath)),
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.72f)),
                ),
            )
            Text(
                text = numberLabel,
                style = MaterialTheme.typography.labelMedium,
                color = Color.White,
                maxLines = 1,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
        watchedFraction?.let { fraction ->
            androidx.compose.material3.LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth().height(3.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.15f),
            )
        }
        Text(
            text = heading,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
        )
        episode?.seasonNumber?.takeIf { it > 0 }?.let { season ->
            Text(
                stringResource(R.string.detail_episode_season_metadata, season, number),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun EpisodeNameCard(
    name: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier = modifier
            .detailGlass(shape)
            .then(
                if (selected) {
                    Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, shape)
                } else {
                    Modifier
                },
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            maxLines = Int.MAX_VALUE,
            softWrap = true,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun PillAction(iconRes: Int, text: String, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .glassTopBarSurface(RoundedCornerShape(50), MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(start = 4.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun EpisodeSheet(vm: DetailViewModel, slideFromEnd: Boolean, showQuality: Boolean, poster: String? = null) {
    val vodUi by vm.vodUi.collectAsState()
    val show by vm.episodeSheet.collectAsState()
    if (!show) return
    val info = vodUi?.info ?: return
    val currentFlag = info.playFlag
    val episodes = info.seriesMap?.get(currentFlag).orEmpty()
    val playIndex = info.playIndex
    val qualityOptions by vm.qualityOptions.collectAsState()
    val qualitySelected by vm.qualitySelected.collectAsState()

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var jump by rememberSaveable(currentFlag) { mutableStateOf("") }

    LaunchedEffect(currentFlag, playIndex, info.reverseSort, episodes.size) {
        if (playIndex in episodes.indices) listState.scrollToItem(playIndex)
    }

    var group by rememberSaveable(currentFlag) { mutableStateOf((playIndex.coerceAtLeast(0)) / 20) }
    val panelModifier = if (slideFromEnd) Modifier.widthIn(max = 340.dp) else Modifier.fillMaxHeight(EpisodeSheetHeightFraction)

    AVBoxBottomSheet(
        onDismissRequest = { vm.dismissEpisodeSheet() },
        isScrollable = false,
        slideFromEnd = slideFromEnd,
        modifier = panelModifier,
        containerColor = androidx.compose.material3.MaterialTheme.colorScheme.surface,
    ) {
        val dismissAnimated = LocalSheetDismiss.current
        Column(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(R.string.detail_all_episodes_count, episodes.size),
                    color = androidx.compose.material3.MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 72.dp),
                    textAlign = TextAlign.Center,
                )
                TextButton(onClick = dismissAnimated, modifier = Modifier.align(Alignment.CenterEnd)) {
                    Text(stringResource(R.string.common_done), color = androidx.compose.material3.MaterialTheme.colorScheme.onSurface)
                }
            }
            val flags = info.seriesFlags.orEmpty().mapNotNull { it.name?.takeIf(String::isNotBlank) }
            if (flags.size > 1) {
                var linesOpen by remember { mutableStateOf(false) }
                Box(Modifier.padding(horizontal = 10.dp)) {
                    TextButton(onClick = { linesOpen = true }) {
                        Text(currentFlag.orEmpty(), color = androidx.compose.material3.MaterialTheme.colorScheme.onSurface)
                    }
                    androidx.compose.material3.DropdownMenu(expanded = linesOpen, onDismissRequest = { linesOpen = false }) {
                        flags.forEach { flag ->
                            androidx.compose.material3.DropdownMenuItem(text = { Text(flag) }, onClick = { linesOpen = false; vm.onFlagClick(flag) })
                        }
                    }
                }
            }
            if (showQuality && qualityOptions.size > 1) {
                EpisodeSheetOptions(qualityOptions, qualitySelected, vm::switchQuality)
            }
            val groups = (episodes.size + 19) / 20
            if (groups > 0) EpisodeSheetOptions((0 until groups).map { "${it * 20 + 1} - ${minOf((it + 1) * 20, episodes.size)}" }, group.coerceAtMost(groups - 1)) { group = it }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val begin = group.coerceIn(0, (groups - 1).coerceAtLeast(0)) * 20
                val indices = (begin until minOf(begin + 20, episodes.size)).toList().chunked(2)
                items(indices.size) { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        indices[row].forEach { index ->
                            val episode = episodes[index]
                            val number = EpisodeMatcher.extractEpisodeNumber(episode.name).takeIf { it > 0 }
                                ?: if (info.reverseSort) episodes.size - index else index + 1
                            val selected = index == playIndex
                            val colors = androidx.compose.material3.MaterialTheme.colorScheme
                            val shape = RoundedCornerShape(10.dp)
                            var fullTitleOpen by remember(episode.name) { mutableStateOf(false) }
                            val originalTitle = episode.name.orEmpty()
                            val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                            if (fullTitleOpen) androidx.compose.material3.AlertDialog(
                                onDismissRequest = { fullTitleOpen = false },
                                text = { Text(originalTitle) },
                                confirmButton = { TextButton(onClick = {
                                    clipboard.setText(androidx.compose.ui.text.AnnotatedString(originalTitle))
                                    fullTitleOpen = false
                                }) { Text(stringResource(android.R.string.copy)) } },
                                dismissButton = { TextButton(onClick = { fullTitleOpen = false }) { Text(stringResource(android.R.string.cancel)) } },
                            )
                            Box(Modifier.weight(1f).height(40.dp).clip(shape)
                                .background(if (selected) colors.onSurface.copy(alpha = .18f) else colors.surface)
                                .border(1.dp, colors.onSurface.copy(alpha = .35f), shape)
                                .combinedClickable(onClick = { vm.onEpisodeClick(index); dismissAnimated() }, onLongClick = { fullTitleOpen = true }), contentAlignment = Alignment.Center) {
                                Text(episode.name?.takeIf { it.isNotBlank() } ?: number.toString(), color = colors.onSurface,
                                    modifier = if (selected) Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 1500, repeatDelayMillis = 1500) else Modifier,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (indices[row].size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun EpisodeSheetOptions(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(labels) { index, label ->
            FilterChip(
                selected = index == selected,
                onClick = { onSelect(index) },
                label = { Text(label) },
                shape = RoundedCornerShape(20.dp),
                colors = FilterChipDefaults.filterChipColors(
                    labelColor = androidx.compose.material3.MaterialTheme.colorScheme.onSurface,
                    selectedLabelColor = androidx.compose.material3.MaterialTheme.colorScheme.onSurface,
                    containerColor = androidx.compose.material3.MaterialTheme.colorScheme.onSurface.copy(alpha = 0.09f),
                    selectedContainerColor = androidx.compose.material3.MaterialTheme.colorScheme.onSurface.copy(alpha = 0.23f),
                ),
            )
        }
    }
}
