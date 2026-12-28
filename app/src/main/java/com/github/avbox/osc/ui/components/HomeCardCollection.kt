package com.github.avbox.osc.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.remember
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import com.github.avbox.osc.util.CardPresentation
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.bean.Movie

internal val LocalCardPresentation = compositionLocalOf { CardPresentation() }
internal val CardPresentation.scale: Float get() = when(size) { 0 -> .8f; 2 -> 1.2f; else -> 1f }

@Composable
internal fun HomeCardCollection(layout: Int, videos: List<Movie.Video>, progress: (Movie.Video) -> Int?, onClick: (Movie.Video) -> Unit, onLongClick: (Movie.Video) -> Unit = {}, onActiveVideo: (Movie.Video) -> Unit = {}, edgePadding: androidx.compose.ui.unit.Dp = 16.dp, presentation: CardPresentation = CardPresentation(), collections: List<CardCollectionEntry> = emptyList(), onCollectionClick: (CardCollectionEntry) -> Unit = {}) {
    if (layout in com.github.avbox.osc.util.navigationCardLayouts) {
        val previewEntries = if (LocalCardPreviewMode.current) videos.chunked(3).mapIndexed { index, list -> CardCollectionEntry(index.toString(), listOf("Netflix", "Apple TV+", "HBO Max")[index % 3], list.map { it.name.orEmpty() }, list.size) } else collections
        CompositionLocalProvider(LocalCardPresentation provides presentation) { CollectionCards(layout, previewEntries, onCollectionClick) }
        return
    }
    if (videos.isEmpty()) return
    val itemKeys = remember(videos) {
        val occurrences = mutableMapOf<String, Int>()
        videos.map { video ->
            val identity = listOf(video.sourceKey, video.id, video.name).joinToString("|")
            val occurrence = occurrences.getOrDefault(identity, 0)
            occurrences[identity] = occurrence + 1
            "$identity#$occurrence"
        }
    }
    LaunchedEffect(layout, videos) { onActiveVideo(videos.first()) }
    CompositionLocalProvider(LocalCardPresentation provides presentation) {
    when (layout) {
        in com.github.avbox.osc.util.recommendationLayouts -> RecommendationCards(
            layout, videos, itemKeys, edgePadding, progress, onClick, onLongClick, onActiveVideo)
        in 20..37 -> ShowcaseCards(layout, videos, edgePadding, onClick, onLongClick, onActiveVideo)
        0, 1, 6, 7, 10, 11, 12 -> BoxWithConstraints(Modifier.fillMaxWidth()) {
            val available = (maxWidth - edgePadding * 2).coerceAtLeast(1.dp)
            val preferred = when (layout) {
                0 -> shelfPosterWidth(maxWidth, edgePadding, com.github.avbox.osc.ui.HomePosterPreference.count,
                    if (com.github.avbox.osc.ui.adaptive().tablet) 118.dp else null)
                7 -> 126.dp
                10 -> 320.dp
                11 -> 304.dp
                6 -> 230.dp
                else -> 248.dp
            }
            val width = (preferred * presentation.scale).coerceAtMost(available)
            val groups = remember(videos, layout) { videos.chunked(if (layout == 10) 3 else 1) }
            val row = rememberPosterRowState()
            LazyRow(state = row, contentPadding = PaddingValues(horizontal = edgePadding),
                horizontalArrangement = Arrangement.spacedBy(homeShelfGap)) {
                itemsIndexed(groups, key = { i, _ -> "$layout:" + itemKeys[if (layout == 10) i*3 else i] }) { i, group ->
                    @Composable
                    fun tile(video: Movie.Video, modifier: Modifier) {
                        LibraryCard(video, layout, modifier, { onClick(video) }, { onLongClick(video) },
                            rank = i+1, percent = if (layout == 12) progress(video) else null)
                    }
                    if (layout == 10) {
                        Row(Modifier.width(width).height(width*.72f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            tile(group.first(), Modifier.weight(1f).fillMaxHeight())
                            if (group.size > 1) Column(Modifier.weight(1.1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                group.drop(1).forEach { tile(it, Modifier.weight(1f).fillMaxWidth()) }
                            }
                        }
                    } else {
                        val card = Modifier.width(width)
                        tile(group.first(), if (layout == 0) card.shelfPosterMotion(row, i) else card)
                    }
                }
            }
        }
        2 -> ReferenceCardCarousel(videos, false, onClick, onLongClick, onActiveVideo, edgePadding)
        5 -> ReferenceCardCarousel(videos, true, onClick, onLongClick, onActiveVideo, edgePadding)
        8, 14 -> Box(Modifier.padding(horizontal = if (layout == 14) 0.dp else edgePadding)) { CardDeck(videos, layout == 14, onClick, onLongClick, onActiveVideo) }
    }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun rememberPosterRowState() = androidx.compose.foundation.lazy.rememberLazyListState(
    cacheWindow = androidx.compose.runtime.remember {
        androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow(ahead = 160.dp, behind = 80.dp)
    }
)
