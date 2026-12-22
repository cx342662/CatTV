package com.github.avbox.osc.ui.page

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.github.avbox.osc.R
import com.github.avbox.osc.ui.components.LocalCardPreviewMode
import com.github.avbox.osc.ui.components.PosterSize
import com.github.avbox.osc.ui.components.VodPoster
import com.github.avbox.osc.util.ShelfSize
import com.github.avbox.osc.util.TmdbImages
import kotlinx.coroutines.launch

internal data class Cover(
    val name: String, val path: String? = null, val picture: String? = null, val still: String? = null,
)

internal data class DiscoveryCard(
    val title: String, val covers: List<Cover>, val mark: PlatformMark? = null, val logo: String? = null,
    val hint: String? = null, val showRanks: Boolean = true, val open: (() -> Unit)? = null,
)

@Composable
internal fun <T : Any> DiscoveryRow(
    heading: String?, entries: List<T>, ranked: Boolean, gap: Dp,
    modifier: Modifier = Modifier, edge: Dp = 0.dp, platformStart: Int = 0,
    cardSize: ShelfSize = ShelfSize.MEDIUM, cardFor: @Composable (T) -> DiscoveryCard,
) {
    if (entries.isEmpty()) return
    val ink = MaterialTheme.colorScheme.onSurface
    val dark = ink.luminance() > .5f
    val compact = platformStart in 1 until entries.size
    val state = rememberLazyListState()
    val scale = LocalDensity.current.fontScale.coerceIn(1f, 1.4f)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val space = maxWidth - edge * 2
        val width = if (ranked) chartCardWidth(space, gap, compact, scale, cardSize)
            else platformCardWidth(space, gap, cardSize)
        val dense = cardSize == ShelfSize.SMALL || compact && cardSize == ShelfSize.MEDIUM
        Column {
            if (heading != null) {
                if (compact) ChartHeadings(heading, state, platformStart, ink)
                else Text(heading, Modifier.padding(start = edge, bottom = 10.dp), color = ink,
                    fontSize = 19.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold)
            }
            LazyRow(state = state, contentPadding = PaddingValues(horizontal = edge),
                horizontalArrangement = Arrangement.spacedBy(gap)) {
                items(entries) { entry ->
                    val card = cardFor(entry)
                    val shape = RoundedCornerShape(if (dense) 15.dp else 20.dp)
                    val accent = card.mark?.accent ?: MaterialTheme.colorScheme.primary
                    val base = if (dark) Color(0xFF101117) else Color(0xFFFBFAFF)
                    val glass = Brush.linearGradient(listOf(
                        lerp(base, accent, if (ranked) .08f else .1f).copy(if (dark) .76f else .87f),
                        base.copy(if (dark) .92f else .96f)))
                    Box(Modifier.width(width).clip(shape).background(glass)
                        .border(.65.dp, ink.copy(.09f), shape)
                        .then(if (card.open == null) Modifier else Modifier.clickable(role = Role.Button, onClick = card.open))) {
                        if (ranked) Ranking(card, width, ink, dark, dense) else Service(card, width, ink, dark)
                    }
                }
            }
        }
    }
}

@Composable
private fun ChartHeadings(title: String, list: LazyListState, split: Int, ink: Color) {
    val scope = rememberCoroutineScope()
    val onPlatform by remember(list, split) { derivedStateOf { list.firstVisibleItemIndex >= split } }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        listOf(title, stringResource(R.string.discovery_streaming)).forEachIndexed { i, name ->
            val active = onPlatform == (i == 1)
            Text(name, Modifier.weight(1f, fill = false).semantics { selected = active }.clickable(role = Role.Tab) {
                scope.launch { list.animateScrollToItem(if (i == 0) 0 else split) }
            }.padding(vertical = 10.dp), color = ink.copy(if (active) 1f else .58f),
                fontSize = 17.sp, lineHeight = 22.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun ServiceLogo(
    title: String, mark: PlatformMark?, logo: String?, modifier: Modifier, ink: Color, dark: Boolean,
) {
    Box(modifier.semantics { contentDescription = title }, contentAlignment = Alignment.Center) {
        var loaded by remember(logo) { mutableStateOf(false) }
        if (!loaded) Text(title, fontWeight = FontWeight.ExtraBold, maxLines = 1,
            color = if (dark && mark != null) lerp(mark.accent, Color.White, .4f) else ink,
            autoSize = TextAutoSize.StepBased(10.sp, if (title.length > 8) 14.sp else 19.sp, 1.sp),
            overflow = TextOverflow.Ellipsis)
        if (logo != null) {
            val lighten = mark?.lightenFrom?.takeIf { dark }
            val tint = if (lighten == null) Modifier else Modifier
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(Color.White, topLeft = Offset(size.width * lighten, 0f), blendMode = BlendMode.SrcAtop)
                }
            AsyncImage(logo, null, modifier = Modifier.fillMaxSize().then(tint), contentScale = ContentScale.Fit,
                onSuccess = { loaded = true }, onError = { loaded = false })
        }
    }
}

@Composable
private fun Service(card: DiscoveryCard, width: Dp, ink: Color, dark: Boolean) {
    Box(Modifier.fillMaxWidth().height(width * .51f)) {
        val poster = width * .236f
        val gap = width * .023f
        val artShape = RoundedCornerShape(width * .04f)
        if (card.covers.isNotEmpty()) {
            Row(Modifier.align(Alignment.CenterEnd).offset(x = width * .03f)
                .requiredSize(poster * 2 + gap, width * .82f).rotate(16f),
                horizontalArrangement = Arrangement.spacedBy(gap)) {
                for (column in 0..1) {
                    val pictures = card.covers.filterIndexed { i, _ -> i % 2 == column }.take(2)
                    Column(Modifier.width(poster).fillMaxHeight().offset(y = width * if (column == 0) .035f else -.035f),
                        verticalArrangement = Arrangement.spacedBy(gap, Alignment.CenterVertically)) {
                        for (cover in pictures) {
                            DiscoveryArtwork(cover, Modifier.size(poster, poster * 1.34f).clip(artShape), wide = false)
                        }
                    }
                }
            }
        }
        ServiceLogo(card.title, card.mark, card.logo, Modifier.align(Alignment.CenterStart)
            .padding(start = width * .064f).size(width * .395f, width * .223f), ink, dark)
    }
}

@Composable
private fun Ranking(card: DiscoveryCard, width: Dp, ink: Color, dark: Boolean, compact: Boolean) {
    val gold = if (dark) Color(0xFFFFCF84) else Color(0xFF995209)
    val pad = if (compact) 10.dp else 13.dp
    val lineSize = if (compact) 12.sp else 13.sp
    Column(Modifier.fillMaxWidth().padding(horizontal = pad).padding(top = 10.dp, bottom = 9.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val narrow = width < 178.dp && card.title.length > 6
            if (!narrow) Icon(Icons.Rounded.EmojiEvents, null, Modifier.size(if (compact) 16.dp else 18.dp), tint = gold)
            Text(card.title, Modifier.weight(1f).padding(start = if (narrow) 0.dp else 5.dp), color = ink,
                fontSize = if (compact) 14.sp else 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(16.dp), tint = ink.copy(.63f))
        }
        Spacer(Modifier.height(8.dp))
        ChartArt(card, width - pad * 2)
        Spacer(Modifier.height(7.dp))
        for (index in 0..2) {
            val cover = card.covers.getOrNull(index)
            val tint = if (index == 0) gold else ink.copy(.68f)
            Row(Modifier.fillMaxWidth().heightIn(min = if (compact) 20.dp else 23.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (cover != null) {
                    if (card.showRanks) {
                        Text((index + 1).toString(), Modifier.padding(end = 8.dp),
                            color = tint, fontSize = lineSize, lineHeight = 18.sp, fontWeight = FontWeight.Black)
                    }
                    Text(cover.name, Modifier.weight(1f), color = ink.copy(if (index == 0) 1f else .86f),
                        fontSize = lineSize, lineHeight = 18.sp, maxLines = 1,
                        fontWeight = if (index == 0) FontWeight.Bold else FontWeight.Medium,
                        overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun ChartArt(card: DiscoveryCard, width: Dp) {
    val count = minOf(card.covers.size, 3)
    val height = width * .44f
    Box(Modifier.size(width, height).clip(RoundedCornerShape(10.dp)).background(Color.Gray.copy(.15f))) {
        if (count > 0) {
            val slice = width / count
            val cut = height * .14f
            for (index in 0 until count) {
                val shape = remember(index, count) {
                    GenericShape { size, _ ->
                        val slant = size.height * .14f
                        val gap = size.height * .026f
                        moveTo(if (index == 0) 0f else slant + gap, 0f)
                        lineTo(size.width, 0f)
                        lineTo(if (index == count - 1) size.width else size.width - slant, size.height)
                        lineTo(if (index == 0) 0f else gap, size.height)
                        close()
                    }
                }
                DiscoveryArtwork(card.covers[index], Modifier.offset(x = slice * index - cut / 2)
                    .requiredSize(slice + cut, height).clip(shape), wide = count == 1)
            }
        }
        card.hint?.let {
            Text(it, Modifier.align(Alignment.BottomStart).padding(4.dp)
                .background(Color.Black.copy(.72f), RoundedCornerShape(6.dp)).padding(5.dp, 2.dp),
                color = Color.White, fontSize = 10.sp, lineHeight = 13.sp, maxLines = 1)
        }
    }
}

@Composable
internal fun DiscoveryArtwork(cover: Cover, modifier: Modifier, wide: Boolean, large: Boolean = false) {
    val poster = cover.path?.takeIf { it.isNotBlank() }
    val still = cover.still?.takeIf { it.isNotBlank() }
    val primary = if (wide) still ?: poster else poster ?: still
    val alternate = if (primary == still) poster else still
    val size = if (large) PosterSize.LARGE else PosterSize.THUMB
    if (primary == null || LocalCardPreviewMode.current) {
        VodPoster(cover.name, cover.picture, modifier, size = size, tmdbCacheOnly = true)
        return
    }
    val base = TmdbImages.discoveryBase()
    val url = if (primary == still && !large) TmdbImages.stillUrl(base, primary)
        else TmdbImages.imageUrl(base, primary, large)
    val backup = when {
        alternate == still && still != null -> TmdbImages.stillUrl(base, still)
        alternate != null -> TmdbImages.imageUrl(base, alternate, false)
        large -> TmdbImages.imageUrl(base, primary, false)
        else -> null
    }
    VodPoster(cover.name, cover.picture, modifier, size = size, preferredUrl = url, backupUrl = backup)
}
