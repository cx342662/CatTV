package com.github.avbox.osc.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.github.avbox.osc.bean.Movie
import kotlinx.coroutines.launch

private val gold = Color(0xFFFFDDA5)
private val paper = listOf(Color(0xFFFFF2DA), Color(0xFFDDEEE6), Color(0xFFECE4FC), Color(0xFFFDE1D9))
private val markup = Regex("<[^>]*>")

@Composable
internal fun RecommendationCards(
    layout: Int, videos: List<Movie.Video>, keys: List<String>, edge: Dp,
    progress: (Movie.Video) -> Int?, click: (Movie.Video) -> Unit,
    hold: (Movie.Video) -> Unit, active: (Movie.Video) -> Unit,
) {
    val scale = LocalCardPresentation.current.scale
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val space = (maxWidth - edge * 2).coerceAtLeast(1.dp)
        val width = minOf(space, when (layout) {
            38 -> minOf(space * .94f, 492.dp) * scale
            39 -> minOf(space * .9f, 358.dp) * scale
            40 -> minOf(space * .41f, 172.dp) * scale
            else -> minOf(space * .62f, 260.dp) * scale
        })
        if (layout == 38) {
            FilmStrip(videos, keys, edge, width, progress, click, hold, active)
        } else {
            val rows = if (layout == 41) 2 else 1
            val state = rememberPosterRowState()
            LaunchedEffect(state, layout, videos) {
                snapshotFlow { state.firstVisibleItemIndex }.collect { index ->
                    videos.getOrNull(index * rows)?.let(active)
                }
            }
            LazyRow(state = state, contentPadding = PaddingValues(horizontal = edge),
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items((videos.size + rows - 1) / rows, key = { keys[it * rows] }) { column ->
                    Column(Modifier.width(width), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        repeat(rows) { row ->
                            val index = column * rows + row
                            val video = videos.getOrNull(index) ?: return@repeat
                            val shape = if (layout == 40) RoundedCornerShape(width / 2, width / 2, 15.dp, 15.dp)
                                else RoundedCornerShape(16.dp)
                            PressableCard({ click(video) }, Modifier.fillMaxWidth(), shape, { hold(video) }) {
                                when (layout) {
                                    39 -> Journal(video, index, width)
                                    40 -> Arch(video, width, shape)
                                    41 -> Still(video, index, width)
                                }
                                WatchProgress(progress(video))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilmStrip(
    videos: List<Movie.Video>, keys: List<String>, edge: Dp, width: Dp, progress: (Movie.Video) -> Int?,
    click: (Movie.Video) -> Unit, hold: (Movie.Video) -> Unit, active: (Movie.Video) -> Unit,
) {
    val pager = rememberPagerState { videos.size }
    val strip = rememberPosterRowState()
    val scope = rememberCoroutineScope()
    val current = pager.settledPage.coerceIn(videos.indices)
    LaunchedEffect(current, videos) {
        active(videos[current])
        val visible = strip.layoutInfo.visibleItemsInfo
        if (visible.none { it.index == current && it.offset >= 0 && it.offset + it.size <= strip.layoutInfo.viewportEndOffset }) {
            strip.animateScrollToItem((current - 1).coerceAtLeast(0))
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        HorizontalPager(state = pager, key = { keys[it] }, contentPadding = PaddingValues(horizontal = edge),
            pageSize = PageSize.Fixed(width), pageSpacing = 10.dp) { index ->
            val video = videos[index]
            PressableCard({ click(video) }, Modifier.fillMaxWidth().height(width * .57f),
                RoundedCornerShape(19.dp), { hold(video) }) {
                CardArtwork(video)
                Shade()
                Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.Bottom) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        DateLine(video, gold)
                        Name(video, 19.sp)
                    }
                    Text("${index + 1} / ${videos.size}", color = Color.White,
                        fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                WatchProgress(progress(video))
            }
        }
        if (videos.size > 1) LazyRow(state = strip, contentPadding = PaddingValues(horizontal = edge),
            horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            itemsIndexed(videos, key = { i, _ -> keys[i] }) { i, video ->
                val shape = RoundedCornerShape(11.dp)
                val border = if (i == current) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, shape) else Modifier
                PressableCard({
                    if (current == i) click(video) else scope.launch { pager.animateScrollToPage(i) }
                }, Modifier.height((width * .165f).coerceIn(48.dp, 68.dp)).aspectRatio(1.48f)
                    .semantics { selected = i == current }.then(border).padding(3.dp),
                    RoundedCornerShape(8.dp), { hold(video) }) {
                    CardArtwork(video)
                }
            }
        }
    }
}

@Composable
private fun Journal(video: Movie.Video, index: Int, width: Dp) {
    val ink = Color(0xFF28221F)
    val prefs = LocalCardPresentation.current
    val synopsis = remember(video.des) { video.des.orEmpty().take(500).replace(markup, "").trim() }
    val info = prefs.title || prefs.year && video.year > 0 || synopsis.isNotEmpty()
    Row(Modifier.fillMaxWidth().background(paper[index % paper.size]).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box((if (info) Modifier.fillMaxWidth(.39f).aspectRatio(2f / 3) else Modifier.fillMaxWidth().aspectRatio(1.8f))
            .clip(RoundedCornerShape(10.dp))) { CardArtwork(video) }
        if (info) Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text((index + 1).toString().padStart(2, '0'), color = ink, fontWeight = FontWeight.Black,
                    fontSize = 15.sp, fontFamily = FontFamily.Serif)
                Box(Modifier.weight(1f).padding(horizontal = 7.dp).height(1.dp).background(ink.copy(.25f)))
                DateLine(video, ink.copy(.78f))
            }
            Name(video, if (width < 240.dp) 15.sp else 18.sp, ink, 2)
            if (synopsis.isNotEmpty()) Text(synopsis, color = ink.copy(.8f), fontSize = 12.sp,
                lineHeight = 17.sp, maxLines = if (width < 250.dp) 2 else 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Arch(video: Movie.Video, width: Dp, shape: RoundedCornerShape) {
    Box(Modifier.fillMaxWidth().height(width * 1.53f).background(Color(0xFF161824))) {
        CardArtwork(video)
        Shade()
        Box(Modifier.matchParentSize().padding(4.dp).border(1.dp, gold.copy(.55f), shape))
        Column(Modifier.align(Alignment.BottomCenter).padding(horizontal = 10.dp, vertical = 13.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            DateLine(video, gold)
            Name(video, 14.sp)
        }
    }
}

@Composable
private fun Still(video: Movie.Video, index: Int, width: Dp) {
    Box(Modifier.fillMaxWidth().height(width * .56f)) {
        CardArtwork(video)
        Shade()
        Row(Modifier.align(Alignment.BottomStart).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text((index + 1).toString().padStart(2, '0'), color = paper[index % paper.size], fontSize = 23.sp,
                fontWeight = FontWeight.Black, fontFamily = FontFamily.Serif)
            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                Name(video, 13.sp)
                DateLine(video, Color.White.copy(.85f))
            }
        }
    }
}

@Composable
private fun BoxScope.Shade() {
    val prefs = LocalCardPresentation.current
    if (prefs.title || prefs.year) Box(Modifier.matchParentSize().background(Brush.verticalGradient(
        0f to Color.Transparent, .38f to Color.Transparent, .8f to Color(0xBB080B13), 1f to Color(0xFC060712))))
}

@Composable
private fun DateLine(video: Movie.Video, ink: Color) {
    if (LocalCardPresentation.current.year && video.year > 0) Text(video.year.toString(), color = ink,
        fontSize = 11.sp, lineHeight = 15.sp, letterSpacing = 1.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun Name(video: Movie.Video, size: TextUnit, ink: Color = Color.White, lines: Int = 1) {
    if (LocalCardPresentation.current.title && !video.name.isNullOrBlank()) Text(video.name.orEmpty(),
        color = ink, fontWeight = FontWeight.Bold, fontSize = size, lineHeight = size * 1.28f,
        maxLines = lines, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun BoxScope.WatchProgress(percent: Int?) {
    if (percent == null || percent <= 0) return
    Box(Modifier.align(Alignment.BottomCenter).padding(horizontal = 14.dp, vertical = 5.dp)
        .fillMaxWidth().height(2.dp).background(Color.Black.copy(.3f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(percent.coerceAtMost(100) / 100f).background(gold))
    }
}
