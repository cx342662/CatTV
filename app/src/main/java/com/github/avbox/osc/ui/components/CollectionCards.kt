package com.github.avbox.osc.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import coil3.compose.AsyncImage
import com.github.avbox.osc.R

internal data class CardCollectionEntry(val key: String, val title: String, val pictures: List<String>, val loadedCount: Int, val logo: String? = null)

@Composable
internal fun CollectionCards(layout: Int, entries: List<CardCollectionEntry>, onClick: (CardCollectionEntry) -> Unit) {
    val options = LocalCardPresentation.current
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        items(entries, key = { it.key }) { entry ->
            val width = (when(layout) { 15 -> 128.dp; 18 -> 240.dp; 19 -> 220.dp; else -> 240.dp }) * options.scale
            PressableCard(onClick = { onClick(entry) }, modifier = Modifier.width(width), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow).padding(if(layout == 19) 16.dp else 0.dp)) {
                    if (layout == 19) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(entry.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(entry.loadedCount.toString(), style = MaterialTheme.typography.headlineLarge,
                                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            }
                            entry.pictures.firstOrNull()?.let {
                                CollectionPicture(it, Modifier.size(48.dp, 66.dp))
                            }
                        }
                        Text(stringResource(R.string.card_loaded_resources), Modifier.padding(top = 6.dp),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else if (layout == 17) {
                        Row(Modifier.fillMaxWidth().height(108.dp).background(MaterialTheme.colorScheme.secondaryContainer)
                            .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            PosterFan(entry.pictures, Modifier.width(98.dp).height(92.dp))
                            Text(entry.title, Modifier.weight(1f).padding(start = 8.dp),
                                color = MaterialTheme.colorScheme.onSecondaryContainer, style = MaterialTheme.typography.titleMedium,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    } else if (layout == 18) {
                        Row(Modifier.fillMaxWidth().height(116.dp).padding(6.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            CollectionPicture(entry.pictures.firstOrNull(), Modifier.weight(1.4f).fillMaxHeight())
                            if (entry.pictures.size > 1) Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                entry.pictures.drop(1).take(2).forEach {
                                    CollectionPicture(it, Modifier.weight(1f).fillMaxWidth())
                                }
                            }
                        }
                        if (options.title) Text(entry.title, Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                            style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    } else {
                        if (layout == 15) {
                            Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f)) {
                                CollectionPicture(entry.pictures.firstOrNull(), Modifier.fillMaxSize())
                                if (options.title) {
                                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                                        0f to Color.Transparent, .48f to Color.Transparent, 1f to Color(0xF009101D))))
                                    Column(Modifier.align(Alignment.BottomStart).padding(12.dp)) {
                                        Box(Modifier.size(18.dp, 3.dp).background(Color(0xFFF2C681), RoundedCornerShape(2.dp)))
                                        Text(entry.title, Modifier.padding(top = 6.dp), color = Color.White,
                                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        } else {
                            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                                .background(MaterialTheme.colorScheme.primaryContainer)) {
                                entry.pictures.firstOrNull()?.let { TileArtwork(it, Modifier.fillMaxSize()) }
                                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                                    0f to Color.Transparent, .34f to Color.Transparent, 1f to Color(0xEA080D17))))
                                if (!entry.logo.isNullOrBlank()) {
                                    AsyncImage(entry.logo, null, modifier = Modifier.align(Alignment.TopEnd)
                                        .padding(12.dp).widthIn(max = 86.dp).height(28.dp), contentScale = ContentScale.Fit)
                                }
                                if (options.title) Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Text(entry.title, Modifier.weight(1f), color = Color.White,
                                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("›", Modifier.padding(start = 8.dp), color = Color.White,
                                        style = MaterialTheme.typography.headlineSmall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun CollectionPicture(url: String?, modifier: Modifier) {
    Box(modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        if (LocalCardPreviewMode.current) LocalCardPreviewArtwork(url)
        else if (url != null && url in LocalAnimeArtwork.current) TileArtwork(url, Modifier.fillMaxSize())
        else if(!url.isNullOrBlank()) AsyncImage(url, null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}
