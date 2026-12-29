@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.github.avbox.osc.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.TextButton
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import coil3.compose.asPainter
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.R
import com.github.avbox.osc.api.ApiConfig
import com.github.avbox.osc.data.FollowDays
import com.github.avbox.osc.ui.components.FollowReminderSheet

internal val HeroScrollFadeDistance = 300.dp

internal fun heroScrollProgress(firstVisibleIndex: Int, firstVisibleOffset: Int, referencePx: Int): Float = when {
    firstVisibleIndex > 0 -> 1f
    firstVisibleIndex < 0 -> 0f
    referencePx <= 0 -> 0f
    else -> (firstVisibleOffset.toFloat() / referencePx).coerceIn(0f, 1f)
}

@Composable
internal fun DetailInlineSummary(data: DetailHeroData, actions: DetailHeroActions, cover: String?, preview: Painter?) {
    val foreground = LocalContentColor.current
    val info = data.info
    val detail = data.detail
    Row(Modifier.fillMaxWidth().padding(InlinePosterInset), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        AsyncImage(
            model = cover, contentDescription = null, contentScale = ContentScale.Crop,
            placeholder = preview, error = preview,
            modifier = Modifier.width(InlinePosterWidth).aspectRatio(InlinePosterRatio).clip(RoundedCornerShape(InlinePosterCorner)),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(info.name.orEmpty(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            val date = detail?.releaseDate?.takeIf { it.isNotBlank() } ?: info.year.takeIf { it > 0 }?.toString()
            val type = info.type?.takeIf { it.isNotBlank() }
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                if (date != null) Text(date, Modifier.align(Alignment.CenterVertically),
                    style = MaterialTheme.typography.labelMedium)
                AgeCertificationBadge(detail, foreground, Modifier.align(Alignment.CenterVertically))
                if (type != null) Text(type, Modifier.align(Alignment.CenterVertically),
                    style = MaterialTheme.typography.labelMedium)
            }
            DetailRatingBadges(data.ratings, foreground, detailPage = true)
            val synopsis = detail?.overview?.takeIf(String::isNotBlank) ?: data.description
            if (synopsis.isNotBlank()) Text(synopsis, maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        }
    }
    DetailActionRow(
        foreground, data.collected, data.followed, actions,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

@Composable
internal fun DetailContent(
    activity: DetailActivity,
    vm: DetailViewModel,
    listState: LazyListState,
    inlinePlayback: Boolean,
    inlineEntrance: InlineEntrance?,
    onPlay: () -> Unit,
    onPosterPic: (String) -> Unit,
    onSeed: (Int?) -> Unit,
) {
    val vodUi by vm.vodUi.collectAsState()
    val info = vodUi?.info ?: return

    val flags = info.seriesFlags.orEmpty()
    val currentFlag = info.playFlag
    val episodes = info.seriesMap?.get(currentFlag).orEmpty()
    val playIndex = info.playIndex
    val full by vm.fullScreen.collectAsState()
    androidx.compose.runtime.LaunchedEffect(info.sourceKey, info.id, currentFlag, info.reverseSort, playIndex, episodes.size, full) {
        if (!full) vm.loadEpisodeProgress(info)
    }
    var episodeCover by remember(info.id, info.sourceKey, info.name, info.pic) { mutableStateOf(info.pic) }
    val episodeNumbers = remember(episodes) {
        episodeNumbersFor(episodes)
    }
    val episodeMeta = rememberEpisodeMeta(
        vm, info.name, info.en, info.year, episodes.size,
        vm.seasonHintFor(info.name, currentFlag), episodeNumbers, info.reverseSort,
    )
    PrefetchEpisodeThumbnails(episodeMeta, playIndex)
    val doubanHits by vm.recommendations.collectAsState()
    val metadata = rememberTmdbDetail(vm, info.name, info.en, info.year)
    val portraits = rememberCastPortraits(metadata)
    val related by androidx.compose.runtime.key(info.id, info.name, info.year, metadata) {
        androidx.compose.runtime.produceState(metadata?.suggestions.orEmpty()) {
            if (value.isNotEmpty()) return@produceState
            val repo = com.github.avbox.osc.api.TmdbPoster
            if (metadata == null) kotlinx.coroutines.delay(1500)
            val match = if (metadata == null) repo.matchedTitle(info.name.orEmpty(), info.year) else null
            val type = metadata?.mediaType ?: match?.mediaType ?: return@produceState
            val id = metadata?.tmdbId ?: match?.id ?: return@produceState
            if (id > 0) value = repo.recommendations(type,id)
        }
    }
    val alternate=remember(related) {
        related.take(12).map { hit ->
            com.github.avbox.osc.api.DoubanSuggestion("tmdb-${hit.id}",hit.title,
                com.github.avbox.osc.util.TmdbImages.imageUrl(hit.posterPath,false), year = hit.year)
        }
    }
    val recommended=alternate.ifEmpty { doubanHits }
    androidx.compose.runtime.LaunchedEffect(recommended) {
        val context=activity.applicationContext
        val loader=coil3.SingletonImageLoader.get(context)
        val work=recommended.take(4).map { hit ->
            loader.enqueue(coil3.request.ImageRequest.Builder(context).data(hit.posterPath).size(360,540).build())
        }
        try { kotlinx.coroutines.awaitCancellation() } finally { work.forEach { it.dispose() } }
    }
    val collected by vm.collected.collectAsState()
    val followRecord by vm.follow.collectAsState()
    val description = remember(info.des) { removeHtmlTag(info.des) }
    var followScheduleOpen by rememberSaveable { mutableStateOf(false) }

    val currentSource = ApiConfig.get().getSource(vm.firstsourceKey)
    val displaySourceName = currentSource?.name ?: vm.firstsourceKey
    val heroRollPaused by vm.fullScreen.collectAsState()

    val whiteText by com.github.avbox.osc.util.HomeSettings.whiteText.collectAsState()
    var matchOpen by rememberSaveable(info.id, info.sourceKey) { mutableStateOf(false) }
    val layout = adaptive()
    if (matchOpen) TitleMatchDialog(vm, info.name.orEmpty(), info.year) { matchOpen = false }
    DetailPosterList(listState, layout.split && inlinePlayback, whiteText) {
        item(key = "hero") {
            val actions = DetailHeroActions(
                onBack = { activity.onBackPressedDispatcher.onBackPressed() },
                onPlay = onPlay,
                onMusic = activity::openMusicPlayer,
                onCast = activity::openCast,
                onCollect = vm::toggleCollect,
                onFollow = { followScheduleOpen = true },
                onMatch = { matchOpen = true },
                onShare = activity::shareCurrentFeature,
            )
            val ratings by vm.mdbListRatings.collectAsState()
            val douban by vm.doubanRating.collectAsState()
            val detailRatings = ratings + listOfNotNull(
                metadata?.rating?.takeIf { it > 0 && it <= 10 }?.let { "tmdb" to it },
                (douban ?: info.doubanScore)?.takeIf { it > 0 && it <= 10 }?.let { "douban" to it },
            )
            val data = DetailHeroData(info, metadata, detailRatings, description, collected, followRecord != null)
            val entry = LocalDetailEntry.current
            val context = LocalContext.current
            val poster = if (inlinePlayback) entry?.image else null
            val preview = remember(poster, context) {
                poster?.asPainter(context)
            }
            DetailHeaderTransition(
                inline = inlinePlayback, entrance = inlineEntrance,
                artworkHeight = detailImageHeight(), poster = preview,
                expanded = {
                    DetailHero(
                        vm = vm,
                        data = data,
                        actions = actions,
                        onPosterPic = { url ->
                            if (episodeCover.isNullOrBlank() && url.isNotBlank()) episodeCover = url
                            onPosterPic(url)
                        },
                        onSeed = onSeed,
                        scrollOffset = { listState.firstVisibleItemScrollOffset },
                        rollPaused = heroRollPaused || inlinePlayback || listState.firstVisibleItemIndex > 0 || listState.isScrollInProgress,
                    )
                },
            ) {
                val epoch by com.github.avbox.osc.util.TmdbImages.configEpoch.collectAsState()
                val match = remember(info.id, info.sourceKey, epoch) { vm.matchedItem(vm.matchKey(info.name.orEmpty(), info.year)) }
                val cover = match?.posterPath?.takeIf(String::isNotBlank)?.let { com.github.avbox.osc.util.TmdbImages.imageUrl(it, true) } ?: info.pic
                DetailInlineSummary(data, actions, cover, preview)
            }
        }

        if (episodes.isNotEmpty()) {
            item(key = "episodes") {
                EpisodeRow(vm, info, episodes, playIndex, currentFlag, episodeNumbers, episodeMeta, episodeCover, metadata?.mediaType) {
                    val shares = remember(info.id, info.seriesMap) { ShareCandidates.detail(info) }
                    DetailSelectionControls(activity, vm, displaySourceName, flags.map { it.name.orEmpty() }, currentFlag.orEmpty(), shares)
                }
            }
        }

        item(key = "tmdb_info") {
            TmdbCastSection(metadata, portraits, info.actor)
        }

        if (recommended.isNotEmpty()) item(key = "recommendations", contentType = "recommendations") {
            Column(Modifier.fillMaxWidth().padding(vertical = 16.dp)) {
                Text(stringResource(R.string.detail_recommendations), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    itemsIndexed(recommended, key = { _, hit -> hit.id }, contentType = { _, _ -> "recommendation" }) { _, hit ->
                        com.github.avbox.osc.ui.components.PressableCard(onClick = {
                            activity.startActivity(android.content.Intent(activity, SearchActivity::class.java).putExtra("title", hit.title))
                        }, modifier = Modifier.width(120.dp)) {
                            Column {
                                val source = info.sourceKey?.takeIf { it.isNotBlank() } ?: vm.firstsourceKey
                                var step by remember(source,hit) { mutableStateOf(0) }
                                var cover by remember(source,hit) { mutableStateOf<String?>(null) }
                                androidx.compose.runtime.LaunchedEffect(source, hit, step) {
                                    if (step == 1) {
                                        cover = vm.siteCover(source, hit)
                                        if (cover == null) step = 2
                                    } else if (step == 2) cover = vm.recommendationCover(hit)
                                }
                                val shown = cover
                                com.github.avbox.osc.ui.components.VodPoster(
                                    name = hit.title, pic = shown ?: hit.backup ?: hit.posterPath,
                                    preferredUrl = shown ?: hit.posterPath.takeIf { hit.backup != null },
                                    resolveTmdb = false, onFailure = {
                                        if (step == 0) step = 1
                                        else if (step == 1 && shown != null) step = 2
                                    },
                                    modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(16.dp)))
                                Text(hit.title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(vertical = 6.dp))
                            }
                        }
                    }
                }
            }
        }

        if (!info.name.isNullOrBlank()) item(key = "douban_reviews") {
            androidx.compose.runtime.key(info.sourceKey, info.id, info.name, info.year) {
                DoubanReviewLinks(vm, info.name.orEmpty())
            }
        }

    }

    if (followScheduleOpen) {
        FollowReminderSheet(
            initialDays = followRecord?.let { FollowDays.decode(it.updateDays) }?.takeIf { it.isNotEmpty() }
                ?: emptySet(),
            detectDays = { vm.suggestedUpdateDays(info) },
            initialHour = followRecord?.updateHour ?: 21,
            onDismissRequest = { followScheduleOpen = false },
            onSave = { days, hour -> vm.saveFollow(days, hour) },
        )
    }
}

// Poster captions can be white on a light theme (or black on a dark one).
// Leave the theme's surface/content pairs intact for dialogs and menus opened from list items.
@Composable
internal fun DetailPosterList(
    state: LazyListState,
    sidePanel: Boolean,
    whiteText: Boolean,
    content: LazyListScope.() -> Unit,
) {
    val caption = if (whiteText) Color.White else Color.Black
    CompositionLocalProvider(LocalContentColor provides caption) {
        LazyColumn(
            state = state,
            modifier = Modifier.fillMaxSize().navigationBarsPadding().then(if (sidePanel) Modifier.statusBarsPadding() else Modifier),
            contentPadding = PaddingValues(top = if (sidePanel) 54.dp else 0.dp, bottom = 32.dp),
            content = content,
        )
    }
}

@Composable
private fun LineCard(
    name: String,
    count: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    DetailItemCard(
        selected = selected,
        onClick = onClick,
        modifier = Modifier.width(DetailItemWidth),
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = stringResource(R.string.detail_line_video_count, count),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}
