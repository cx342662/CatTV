package com.github.avbox.osc.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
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
    if (layout >= 15) {
        val previewEntries = if (LocalCardPreviewMode.current) videos.chunked(3).mapIndexed { index, list -> CardCollectionEntry(index.toString(), listOf("Netflix", "Apple TV+", "HBO Max")[index % 3], list.map { it.name.orEmpty() }, list.size) } else collections
        CompositionLocalProvider(LocalCardPresentation provides presentation) { CollectionCards(layout, previewEntries, onCollectionClick) }
        return
    }
    if (videos.isEmpty()) return
    LaunchedEffect(layout, videos) { onActiveVideo(videos.first()) }
    CompositionLocalProvider(LocalCardPresentation provides presentation) {
    when (layout) {
        0, 1 -> LazyRow(contentPadding = PaddingValues(horizontal = edgePadding), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            itemsIndexed(videos) { _, video ->
                VodCard(video, { onClick(video) }, { onLongClick(video) }, Modifier.width((if (layout == 0) 128.dp else 256.dp) * presentation.scale), if (layout == 0) VodCardStyle.Portrait else VodCardStyle.Landscape)
            }
        }
        6 -> LazyRow(contentPadding = PaddingValues(horizontal = edgePadding), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            itemsIndexed(videos) { _, video ->
                Column(Modifier.width(240.dp * presentation.scale)) {
                    VodCard(video, { onClick(video) }, { onLongClick(video) }, Modifier.fillMaxWidth(), VodCardStyle.Landscape)
                    video.des?.takeIf { it.isNotBlank() }?.let {
                        androidx.compose.material3.Text(it.replace(Regex("<[^>]*>"), ""),
                            style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                            color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
        }
        2 -> ReferenceCardCarousel(videos, false, onClick, onLongClick, onActiveVideo, edgePadding)
        5 -> ReferenceCardCarousel(videos, true, onClick, onLongClick, onActiveVideo, edgePadding)
        8, 14 -> Box(Modifier.padding(horizontal = edgePadding)) { CardDeck(videos, layout == 14, onClick, onLongClick, onActiveVideo) }
    }
    }
}
