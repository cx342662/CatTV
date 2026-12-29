package com.github.avbox.osc.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.clickable
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalDensity
import coil3.imageLoader
import coil3.compose.AsyncImage
import coil3.compose.asPainter
import coil3.request.ImageRequest
import androidx.compose.ui.platform.LocalContext
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.TmdbEpisode
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.util.TmdbImages

private val EpisodeThumbWidth = 210.dp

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
    mediaType: String?,
    selectionControls: @Composable () -> Unit = {},
) {
    val watchProgress by vm.episodeProgress.collectAsState()
    val layout = adaptive()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 12.dp)
    ) {
        selectionControls()
        val kind = info.type.orEmpty()
        val movie = mediaType == "movie" || kind.contains("电影") || kind.equals("movie", true)
        if (layout.split) {
            TabletEpisodes(vm, info, episodes, episodeNumbers, episodeMeta, cover, watchProgress)
            return@Column
        }
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp).height(48.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.detail_episodes), Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge)
            EpisodeAction(R.drawable.ic_episode_reverse,
                stringResource(if (info.reverseSort) R.string.detail_order_asc else R.string.detail_order_desc)) { vm.toggleReverse() }
            EpisodeAction(R.drawable.ic_episode_grid_all, stringResource(R.string.episode_all_label)) { vm.showEpisodeSheet() }
        }
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = episodeColumns(maxWidth.value, adaptive().tablet)
            val pager = androidx.compose.foundation.pager.rememberPagerState(
                initialPage = playIndex.coerceIn(0, (episodes.size - columns).coerceAtLeast(0)),
                pageCount = { episodes.size },
            )
            var prevReverseSort by remember { mutableStateOf(info.reverseSort) }
            val entry = LocalDetailEntry.current
            val thumbnails = !cover.isNullOrBlank() || !episodeMeta.isNullOrEmpty() ||
                entry?.image != null || !entry?.matchedUrl.isNullOrBlank()
            LaunchedEffect(playIndex, currentFlag, episodes.size, columns, info.reverseSort) {
                if (episodes.isEmpty()) return@LaunchedEffect
                val reverseChanged = info.reverseSort != prevReverseSort
                prevReverseSort = info.reverseSort
                if (reverseChanged) pager.scrollToPage(0)
                else if (playIndex >= 0) pager.scrollToPage(playIndex.coerceAtMost((episodes.size - columns).coerceAtLeast(0)))
            }
            val inset = 16.dp
            val gap = with(LocalDensity.current) { (inset.roundToPx() + 1).toDp() }
            val cardWidth = with(LocalDensity.current) {
                val available = (constraints.maxWidth - 2 * inset.roundToPx()).coerceAtLeast(1)
                episodeCardWidthPx(available, gap.roundToPx(), episodes.size.coerceAtLeast(2), columns).toDp()
            }
            // Keep the clipping boundary at the screen edge while cards pass through the gutters.
            androidx.compose.foundation.pager.HorizontalPager(
                state = pager,
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = inset),
                pageSpacing = gap,
                pageSize = androidx.compose.foundation.pager.PageSize.Fixed(cardWidth),
                verticalAlignment = Alignment.Top,
                userScrollEnabled = episodes.size > 2,
            ) { index ->
                val ep = episodes[index]
                if (thumbnails) {
                    EpisodeCard(
                        cardWidth = cardWidth,
                        movie = movie,
                        name = ep.name ?: (index + 1).toString(),
                        episodeNumber = episodeNumbers.getOrNull(index)?.takeIf { it > 0 } ?: (index + 1),
                        episode = episodeMeta?.getOrNull(index),
                        watchedFraction = watchProgress[index],
                        cover = cover,
                        selected = index == playIndex,
                        onClick = { vm.onEpisodeClick(index, layout.tablet) },
                    )
                } else {
                    EpisodeNameCard(
                        name = ep.name ?: (index + 1).toString(),
                        selected = index == playIndex,
                        onClick = { vm.onEpisodeClick(index, layout.tablet) },
                        modifier = Modifier.width(cardWidth),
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
    LaunchedEffect(vm, name, altName, year, episodeCount, seasonHint, sourceOrder, epoch, vm.artworkIdentity(vm.vodUi.collectAsState().value?.info)) {
        vm.ensureTmdbEpisodeMeta(name, altName, year, episodeCount, seasonHint, sourceOrder)
    }
    val meta by vm.tmdbEpisodeMeta.collectAsState()
    if (!enabled) return null
    return if (reversed) meta?.asReversed() else meta
}

@Composable
internal fun episodeThumbnailRequest(url: String, targetWidth: androidx.compose.ui.unit.Dp? = null): ImageRequest {
    val context = LocalContext.current
    val target = targetWidth ?: if (adaptive().split) 256.dp else EpisodeThumbWidth
    val width = with(LocalDensity.current) { target.roundToPx() }
    val height = (width * 9 / 16).coerceAtLeast(1)
    return remember(context, url, width, height) {
        ImageRequest.Builder(context).data(url).size(width, height)
            .scale(coil3.size.Scale.FILL).build()
    }
}

internal fun TmdbEpisode.thumbnailUrl(): String? = stillPath.takeIf { it.isNotBlank() }?.let {
    if (backdrop) TmdbImages.backdropUrl(it) else TmdbImages.stillUrl(it)
}

@Composable
internal fun PrefetchEpisodeThumbnails(episodes: List<TmdbEpisode>?, playIndex: Int) {
    val context = LocalContext.current
    val start = playIndex.coerceIn(0, (episodes.orEmpty().size - 1).coerceAtLeast(0))
    val requests = episodes.orEmpty().drop(start).take(3).mapNotNull { episode ->
        episode.thumbnailUrl()?.let { episodeThumbnailRequest(it) }
    }
    DisposableEffect(requests) {
        val jobs = requests.map { context.imageLoader.enqueue(it) }
        onDispose { jobs.forEach { it.dispose() } }
    }
}

internal fun episodeArtUrls(still: String?, cover: String?, matched: String?): List<String> =
    listOfNotNull(still, cover, matched).map(String::trim).filter(String::isNotEmpty).distinct()

@Composable
internal fun androidx.compose.foundation.layout.BoxScope.EpisodeThumbnail(
    episode: TmdbEpisode?,
    cover: String?,
    description: String?,
    targetWidth: androidx.compose.ui.unit.Dp? = null,
) {
    val entry = LocalDetailEntry.current
    val preview = entry?.image
    val context = LocalContext.current
    val painter = remember(context, preview) { preview?.asPainter(context) }
    val still = episode?.thumbnailUrl()
    val matched = entry?.matchedUrl
    val urls = remember(still, cover, matched) { episodeArtUrls(still, cover, matched) }
    var index by remember(entry, urls) { androidx.compose.runtime.mutableIntStateOf(0) }
    val attempt = index
    val url = urls.getOrNull(attempt)
    if (painter != null) {
        androidx.compose.foundation.Image(painter, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
    if (url != null) {
        androidx.compose.runtime.key(entry, url) {
            AsyncImage(
                model = episodeThumbnailRequest(url, targetWidth),
                contentDescription = description,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                onError = { if (index == attempt) index = attempt + 1 },
            )
        }
    } else if (painter == null) {
        Icon(painterResource(R.drawable.player_ic_menu_video), null,
            Modifier.align(Alignment.Center).size(20.dp), tint = Color.White.copy(.65f))
    }
}

@Composable
private fun EpisodeCard(
    movie: Boolean,
    cardWidth: androidx.compose.ui.unit.Dp,
    name: String,
    episodeNumber: Int,
    episode: TmdbEpisode?,
    watchedFraction: Float?,
    cover: String?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val number = episode?.episodeNumber?.takeIf { it > 0 } ?: episodeNumber
    val numberLabel = if (movie) stringResource(R.string.episode_main_label) else stringResource(R.string.detail_episode_cover_number, number)
    val rawTitle = episode?.name?.takeIf { it.isNotBlank() } ?: name
    val title = rawTitle.replace(Regex("^第[0-9零一二三四五六七八九十百]+[集话話]\\s*[·:：.、-]?\\s*"), "").trim()
    val heading = if (movie) name else if (title.isBlank() || title == number.toString()) numberLabel else "$numberLabel · $title"
    Column(
        modifier = Modifier
            .width(cardWidth)
            .clip(RoundedCornerShape(12.dp))
            .episodeTap(onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(12.dp))
                .background(detailCardColor())
                .then(
                    if (selected) {
                        Modifier.border(1.5.dp, Color.White.copy(alpha = .86f), RoundedCornerShape(12.dp))
                    } else {
                        Modifier
                    },
                ),
        ) {
            EpisodeThumbnail(episode, cover, title)
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.72f)),
                ),
            )
            if (selected) {
                Icon(
                    painterResource(R.drawable.player_ic_play),
                    contentDescription = numberLabel,
                    tint = Color.Black,
                    modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)
                        .size(22.dp).background(Color.White.copy(alpha = .92f), RoundedCornerShape(50)).padding(4.dp),
                )
            }
            Text(
                text = numberLabel,
                style = MaterialTheme.typography.labelMedium,
                color = Color.White,
                maxLines = 1,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 12.dp, bottom = 11.dp),
            )
            watchedFraction?.let { fraction ->
                androidx.compose.material3.LinearProgressIndicator(
                    progress = { fraction.coerceIn(0f, 1f) },
                    modifier = Modifier.align(Alignment.BottomCenter)
                        .padding(start = 8.dp, end = 8.dp, bottom = 5.dp)
                        .fillMaxWidth().height(3.dp),
                    color = Color(0xFFE0B35F),
                    trackColor = Color.White.copy(alpha = 0.3f),
                    gapSize = 0.dp,
                    drawStopIndicator = {},
                )
            }
        }
        val tablet = adaptive().tablet
        Text(
            text = heading,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = if (tablet) TextOverflow.Ellipsis else TextOverflow.Clip,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp)
                .then(
                    if (tablet) Modifier else Modifier.basicMarquee(
                        iterations = Int.MAX_VALUE,
                        initialDelayMillis = 1200,
                        repeatDelayMillis = 1600,
                        velocity = 30.dp,
                    )
                ),
        )
        episode?.seasonNumber?.takeIf { !movie && it > 0 }?.let { season ->
            Text(
                stringResource(R.string.detail_episode_season_metadata, season, number),
                style = MaterialTheme.typography.labelSmall,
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
                    Modifier.background(Color.White.copy(alpha = .92f), shape)
                } else {
                    Modifier
                },
            )
            .episodeTap(onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (selected) "▶ $name" else name,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) {
                Color.Black
            } else {
                LocalContentColor.current
            },
            maxLines = Int.MAX_VALUE,
            softWrap = true,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun EpisodeAction(iconRes: Int, text: String, onClick: () -> Unit) {
    val ink = LocalContentColor.current
    androidx.compose.material3.IconButton(onClick = onClick) {
        Icon(painterResource(iconRes), contentDescription = text, modifier = Modifier.size(18.dp),
            tint = ink)
    }
}

@Composable
private fun Modifier.episodeTap(action: () -> Unit): Modifier {
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed = interaction.collectIsPressedAsState()
    val scale = androidx.compose.animation.core.animateFloatAsState(
        if (pressed.value) .975f else 1f, androidx.compose.animation.core.tween(120), label = "episode")
    return graphicsLayer { scaleX = scale.value; scaleY = scale.value }
        .clickable(interactionSource = interaction, indication = null, onClick = action)
}

internal fun episodeColumns(widthDp: Float, tablet: Boolean): Int =
    if (tablet) ((widthDp - 16f) / 202f).toInt().coerceIn(2, 8) else 2

internal fun episodeCardWidthPx(available: Int, gap: Int, count: Int, columns: Int = 2): Int =
    if (count <= 1) available else ((available - gap * (columns - 1)) / columns).coerceAtLeast(1)
