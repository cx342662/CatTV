package com.github.avbox.osc.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.TmdbEpisode
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.util.TmdbImages
import kotlinx.coroutines.launch

private val gold = Color(0xFFFFD788)
private val cardShape = RoundedCornerShape(10.dp)
private val fileSize = Regex("""(?i)\b\d+(?:\.\d+)?\s*(?:[GM]i?B)\b""")

internal fun tabletCardWidth(width: Float) = ((width - 84f) / 5f).coerceIn(155f, 300f)

internal fun tabletDetailHeight(width: Int, height: Int): Float {
    val thumbnail = tabletCardWidth(width.toFloat()) * 9f / 16f
    return (height - 138f - thumbnail).coerceIn(height * .53f, height * .735f)
}

internal fun episodeLabels(numbers: List<Int>, reversed: Boolean): List<Int> =
    numbers.mapIndexed { i, n -> if (n > 0) n else if (reversed) numbers.size - i else i + 1 }

internal fun episodeRanges(numbers: List<Int>): List<String> = numbers.chunked(10).map {
    if (it.size == 1) it.first().toString() else it.first().toString() + "–" + it.last()
}

@Composable
internal fun EpisodeTool(icon: Int, label: Int, onClick: () -> Unit) {
    IconButton(onClick, Modifier.size(44.dp)) {
        Icon(painterResource(icon), stringResource(label), modifier = Modifier.size(20.dp))
    }
}

@Composable
internal fun EpisodePosition(onClick: () -> Unit) {
    IconButton(onClick, Modifier.size(44.dp)) {
        Icon(painterResource(R.drawable.ic_episode_locate), stringResource(R.string.tablet_current), Modifier.size(20.dp))
    }
}

@Composable
internal fun EpisodeTabs(labels: List<String>, active: Int, modifier: Modifier = Modifier, indicator: Color = gold, onClick: (Int) -> Unit) {
    val state = rememberLazyListState()
    LaunchedEffect(active, labels) {
        if (active in labels.indices && state.layoutInfo.visibleItemsInfo.none { it.index == active && it.offset >= 0 && it.offset + it.size <= state.layoutInfo.viewportEndOffset }) {
            state.scrollToItem(active)
        }
    }
    LazyRow(modifier, state = state) {
        items(labels.size) { i ->
            val ink = LocalContentColor.current
            Column(Modifier.clickable { onClick(i) }.padding(horizontal = 12.dp).height(42.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(labels[i], color = ink.copy(alpha = if (active == i) 1f else .8f), fontSize = 13.sp, maxLines = 1)
                Spacer(Modifier.height(3.dp))
                Box(Modifier.size(26.dp, 2.dp).background(if (active == i) indicator else Color.Transparent, cardShape))
            }
        }
    }
}

@Composable
internal fun EpisodeArt(
    meta: TmdbEpisode?, raw: String?, cover: String?, modifier: Modifier,
    badge: String? = null, targetWidth: androidx.compose.ui.unit.Dp? = null,
) {
    Box(modifier.clip(cardShape).background(Color(0xFF272936))) {
        val still = meta?.stillPath?.takeIf { it.isNotBlank() }?.let { TmdbImages.stillUrl(it) }
        var artwork by remember(still, cover) { mutableStateOf(still ?: cover) }
        val image = artwork
        if (!image.isNullOrBlank()) AsyncImage(
            model = episodeThumbnailRequest(image, targetWidth), contentDescription = null,
            modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
            onError = { artwork = cover?.takeUnless { it == image } },
        ) else Icon(
            painterResource(R.drawable.player_ic_menu_video), null,
            Modifier.align(Alignment.Center).size(20.dp), tint = Color.White.copy(.65f),
        )
        if (badge != null) Text(badge, Modifier.align(Alignment.TopStart).padding(5.dp)
            .background(Color.Black.copy(.62f), RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
            color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        val size = remember(raw) { fileSize.find(raw.orEmpty())?.value }
        if (size != null) Text(size, Modifier.align(Alignment.TopEnd).padding(4.dp)
            .background(Color.Black.copy(.64f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
            color = Color.White, fontSize = 10.sp, maxLines = 1)
    }
}

@Composable
internal fun TabletEpisodes(
    vm: DetailViewModel, info: VodInfo, episodes: List<VodInfo.VodSeries>, numbers: List<Int>,
    meta: List<TmdbEpisode>?, cover: String?, progress: Map<Int, Float>,
) {
    val scope = rememberCoroutineScope()
    val state = rememberLazyListState()
    val labels = remember(numbers, info.reverseSort) { episodeLabels(numbers, info.reverseSort) }
    val ranges = remember(labels) { episodeRanges(labels) }
    val target = info.playIndex.coerceIn(0, episodes.lastIndex.coerceAtLeast(0))
    LaunchedEffect(info.playFlag, target, info.reverseSort, episodes.size) { state.scrollToItem(target) }
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.tablet_episode_count, episodes.size), fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        val active by remember(state, episodes.size) {
            derivedStateOf { if (state.canScrollForward) state.firstVisibleItemIndex / 10 else episodes.lastIndex / 10 }
        }
        if (ranges.size > 1) EpisodeTabs(ranges, active, Modifier.weight(1f).padding(start = 10.dp)) { group ->
            scope.launch { state.scrollToItem(group * 10) }
        } else Spacer(Modifier.weight(1f))
        EpisodePosition { scope.launch { state.scrollToItem(target) } }
        EpisodeTool(R.drawable.ic_episode_reverse, if (info.reverseSort) R.string.detail_order_asc else R.string.detail_order_desc, vm::toggleReverse)
        EpisodeTool(R.drawable.ic_episode_grid_all, R.string.detail_episodes, vm::showEpisodeSheet)
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = tabletCardWidth(maxWidth.value).dp
        LazyRow(state = state, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(episodes.size) { i ->
                val selected = i == info.playIndex
                val item = meta?.getOrNull(i)
                val name = episodes[i].name
                val n = labels[i]
                Column(Modifier.width(width).clip(cardShape).background(Color.White.copy(.09f))
                    .border(1.dp, if (selected) Color.White else Color.White.copy(.1f), cardShape)
                    .clickable { vm.onEpisodeClick(i, tablet = true) }) {
                    Box {
                        EpisodeArt(item, name, cover, Modifier.fillMaxWidth().aspectRatio(16f / 9), n.toString())
                        progress[i]?.let { value ->
                            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 9.dp, vertical = 6.dp)
                                .height(3.dp).clip(cardShape).background(Color.White.copy(.35f))) {
                                Box(Modifier.fillMaxHeight().fillMaxWidth(value.coerceIn(0f, 1f)).background(gold))
                            }
                        }
                    }
                    Text(item?.name?.takeIf { it.isNotBlank() } ?: name?.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.detail_episode_cover_number, n), Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp)
                }
            }
        }
    }
}
