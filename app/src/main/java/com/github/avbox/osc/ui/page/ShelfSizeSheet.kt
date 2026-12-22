@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.github.avbox.osc.ui.page

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.ChartFeed
import com.github.avbox.osc.ui.adaptive
import com.github.avbox.osc.ui.components.CategoryTile
import com.github.avbox.osc.ui.components.LocalCardPreviewMode
import com.github.avbox.osc.ui.theme.ControlSizeState
import com.github.avbox.osc.util.CategoryStyle
import com.github.avbox.osc.util.ShelfArea
import com.github.avbox.osc.util.ShelfSize
import com.github.avbox.osc.util.shelfSize

internal fun categoryCardWidth(width: Dp, gap: Dp, tablet: Boolean, size: ShelfSize): Dp {
    val space = (width - 32.dp).coerceAtLeast(1.dp)
    val target = when (size) {
        ShelfSize.SMALL -> if (tablet) 122.dp else ((space - gap * 3) / 4).coerceIn(64.dp, 108.dp)
        ShelfSize.MEDIUM -> if (tablet) 164.dp else ((space - gap * 2) / 3).coerceIn(72.dp, 144.dp)
        ShelfSize.LARGE -> if (tablet) 212.dp else ((space - gap) / 2).coerceIn(106.dp, 195.dp)
    }
    return target.coerceAtMost(space)
}

internal fun platformCardWidth(space: Dp, gap: Dp, size: ShelfSize): Dp {
    val available = space.coerceAtLeast(1.dp)
    return when (size) {
        ShelfSize.SMALL -> ((available - gap) / 2).coerceIn(128.dp, 208.dp).coerceAtMost(available * .6f)
        // Keep the previous card width except in very narrow split-screen windows.
        ShelfSize.MEDIUM -> (available * .753f).coerceIn(204.dp, 292.dp).coerceAtMost(available * .83f)
        ShelfSize.LARGE -> (available * .94f).coerceAtMost(384.dp)
    }
}

internal fun chartCardWidth(space: Dp, gap: Dp, brands: Boolean, scale: Float, size: ShelfSize): Dp {
    val target = if (brands) when (size) {
        ShelfSize.SMALL -> ((space - gap) / 2.36f).coerceIn(132.dp * scale, 188.dp)
        ShelfSize.MEDIUM -> ((space - gap) / 2).coerceIn(146.dp * scale, 206.dp)
        ShelfSize.LARGE -> (space * .67f).coerceIn(176.dp * scale, 266.dp)
    } else when (size) {
        ShelfSize.SMALL -> ((space - gap) / 2).coerceIn(146.dp * scale, 208.dp)
        ShelfSize.MEDIUM -> (space * .64f).coerceIn(175.dp * scale, 248.dp)
        ShelfSize.LARGE -> (space * .86f).coerceIn(204.dp * scale, 328.dp)
    }
    return target.coerceAtMost(space.coerceAtLeast(1.dp))
}

@Composable
internal fun ShelfSizeSheet(
    config: String, style: CategoryStyle, dismiss: () -> Unit, change: (ShelfArea, ShelfSize) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(true),
        containerColor = colors.surfaceContainerLow, contentColor = colors.onSurface) {
        ShelfSizeContent(config, style, dismiss, change)
    }
}

@Composable
internal fun ShelfSizeContent(
    config: String, style: CategoryStyle, dismiss: () -> Unit, change: (ShelfArea, ShelfSize) -> Unit,
) {
    var active by rememberSaveable { mutableStateOf(ShelfArea.CATEGORIES) }
    val colors = MaterialTheme.colorScheme
    val labels = stringArrayResource(R.array.card_sizes)
    val sizes = remember(config) { ShelfArea.entries.associateWith { shelfSize(config, it) } }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 20.dp)) {
        Row(Modifier.padding(start = 18.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.discovery_chart_size), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton(dismiss) { Text(stringResource(R.string.common_done)) }
        }
        ShelfArea.entries.forEach { area ->
            val name = stringResource(when (area) {
                ShelfArea.CATEGORIES -> R.string.home_all_categories
                ShelfArea.PLATFORMS -> R.string.discovery_platforms
                ShelfArea.POPULAR -> R.string.discovery_charts
                ShelfArea.STREAMING -> R.string.discovery_streaming
                ShelfArea.BRANDS -> R.string.discovery_brand_charts
            })
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(name, Modifier.weight(1f).padding(end = 6.dp), style = MaterialTheme.typography.bodyLarge,
                    color = if (area == active) colors.primary else colors.onSurface,
                    fontWeight = if (area == active) FontWeight.Bold else FontWeight.Normal)
                Row(Modifier.weight(1.55f).clip(RoundedCornerShape(15.dp)).background(colors.surfaceContainerHigh)
                    .selectableGroup().padding(3.dp)) {
                    ShelfSize.entries.forEach { size ->
                        val selected = sizes[area] == size
                        val description = name + " · " + labels[size.ordinal]
                        Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                            .then(if (selected) Modifier.background(colors.primaryContainer) else Modifier)
                            .semantics { contentDescription = description }
                            .selectable(selected, role = Role.RadioButton) {
                                active = area
                                if (!selected) change(area, size)
                            }.heightIn(min = 42.dp).padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
                            Text(labels[size.ordinal], style = MaterialTheme.typography.labelLarge,
                                color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        Text(stringResource(R.string.discovery_size_preview), Modifier.padding(18.dp, 12.dp),
            color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
        CompositionLocalProvider(LocalCardPreviewMode provides true) {
            key(active) { ShelfPreview(active, sizes.getValue(active), style) }
        }
    }
}

@Composable
private fun ShelfPreview(area: ShelfArea, size: ShelfSize, style: CategoryStyle) {
    val gap = ControlSizeState.iconGap.dp
    val posters = stringArrayResource(R.array.card_local_sample_titles)
    if (area == ShelfArea.CATEGORIES) {
        val labels = stringArrayResource(R.array.category_samples)
        val visibleStyle = style.takeUnless { it == CategoryStyle.Hidden } ?: CategoryStyle.Classic
        val tablet = adaptive().tablet
        var picking by remember { mutableStateOf(false) }
        if (picking) CategoryStylePicker { picking = false }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val width = categoryCardWidth(maxWidth, gap, tablet, size)
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(gap)) {
                itemsIndexed(labels) { i, title ->
                    val pictures = List(visibleStyle.pictureLimit) { posters[(3 * i + it) % posters.size] }
                    CategoryTile(visibleStyle, title, pictures, i, width) { picking = true }
                }
            }
        }
    } else if (area == ShelfArea.PLATFORMS) {
        // Local artwork and text marks keep the size picker usable offline.
        DiscoveryRow(null, ChartFeed.platforms.take(4), false, gap, edge = 16.dp, cardSize = size) { feed ->
            val start = ChartFeed.platforms.indexOf(feed) * 4
            DiscoveryCard(feed.title(), List(4) { Cover(posters[(start + it) % posters.size]) }, platformMarks[feed])
        }
    } else {
        val titles = if (area == ShelfArea.STREAMING) listOf("Netflix", "Hulu", "Prime Video").map {
            stringResource(R.string.discovery_hot_by, it)
        } else listOf(stringResource(R.string.discovery_movies), stringResource(R.string.discovery_series),
            stringResource(R.string.discovery_trending))
        DiscoveryRow(null, titles.indices.toList(), true, gap, edge = 16.dp,
            platformStart = if (area == ShelfArea.BRANDS) 1 else 0, cardSize = size) { i ->
            DiscoveryCard(titles[i], List(3) { Cover(posters[(3 * i + it) % posters.size]) })
        }
    }
}
