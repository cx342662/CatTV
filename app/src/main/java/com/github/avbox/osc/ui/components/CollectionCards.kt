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
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import coil3.compose.AsyncImage
import com.github.avbox.osc.R

internal data class CardCollectionEntry(val key: String, val title: String, val pictures: List<String>, val loadedCount: Int)

@Composable
internal fun CollectionCards(layout: Int, entries: List<CardCollectionEntry>, onClick: (CardCollectionEntry) -> Unit) {
    val options = LocalCardPresentation.current
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        items(entries, key = { it.key }) { entry ->
            val width = (when(layout) { 15 -> 128.dp; 18 -> 240.dp; 19 -> 220.dp; else -> 240.dp }) * options.scale
            PressableCard(onClick = { onClick(entry) }, modifier = Modifier.width(width), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow).padding(if(layout == 19) 16.dp else 0.dp)) {
                    if (layout == 19) {
                        Text(entry.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(entry.loadedCount.toString(), style = MaterialTheme.typography.headlineLarge)
                        Text(stringResource(R.string.card_loaded_resources), style = MaterialTheme.typography.bodySmall)
                    } else if (layout == 17) {
                        Row(Modifier.fillMaxWidth().height(84.dp).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.width(96.dp).fillMaxHeight()) {
                                for (index in 2 downTo 0) CollectionPicture(entry.pictures.getOrNull(index),
                                    Modifier.offset(x = (index * 10).dp).width(54.dp).fillMaxHeight()
                                        .graphicsLayer { rotationZ = (index - 1) * 7f })
                            }
                            Text(entry.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    } else {
                        Box(Modifier.fillMaxWidth().aspectRatio(if(layout == 15) 2f / 3 else 16f / 9)) {
                            CollectionPicture(entry.pictures.firstOrNull(), Modifier.fillMaxSize())
                            if(options.title && layout != 18) Text(entry.title,
                                Modifier.align(if (layout == 16) Alignment.Center else Alignment.BottomCenter)
                                    .then(if (layout == 16) Modifier.clip(RoundedCornerShape(18.dp)) else Modifier.fillMaxWidth())
                                    .background(if (layout == 16) androidx.compose.ui.graphics.Color.White.copy(alpha = .24f) else MaterialTheme.colorScheme.surface.copy(alpha = .72f))
                                    .padding(horizontal = 20.dp, vertical = 12.dp),
                                color = if (layout == 16) androidx.compose.ui.graphics.Color.White else MaterialTheme.colorScheme.onSurface,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (layout == 18 && options.title) Text(entry.title, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun CollectionPicture(url: String?, modifier: Modifier) {
    Box(modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        if (LocalCardPreviewMode.current) LocalCardPreviewArtwork(url)
        else if(!url.isNullOrBlank()) AsyncImage(url, null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}
