package com.github.avbox.osc.ui.music

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.avbox.osc.R
import kotlin.math.PI
import kotlin.math.sin

private val QueueBackground = Color(0xFF150E10)
private val QueueMuted = Color(0xFFBDA9AE)
private val QueueAccent = Color(0xFFFFA49D)
private val QueuePill = Color.White.copy(alpha = .09f)

internal fun musicQueueIndices(queue: List<String>, query: String, segment: Int, groupSize: Int): List<Int> {
    val term = query.trim()
    if (term.isNotEmpty()) return queue.indices.filter { queue[it].contains(term, ignoreCase = true) }
    if (segment == 0) return queue.indices.toList()
    val start = (segment - 1) * groupSize
    return (start until minOf(start + groupSize, queue.size)).toList()
}

internal fun musicTrackCover(artwork: String?, albumArtwork: String): String =
    artwork.orEmpty().trim().takeUnless { it == albumArtwork.trim() }.orEmpty()

@Composable
internal fun MusicQueueScreen(
    state: MusicPlayerState,
    search: Boolean,
    onBack: () -> Unit,
    onSelect: (Int) -> Unit,
    onToggleCollect: () -> Unit,
    onCast: () -> Unit,
    onTimer: () -> Unit,
    timerActive: Boolean,
    artworkPreview: Painter? = null,
) {
    var searching by rememberSaveable(search) { mutableStateOf(search) }
    var query by rememberSaveable(search) { mutableStateOf("") }
    val queue = state.queue
    val current = state.queueIndex
    val groupSize = when {
        queue.size > 50 -> 20
        queue.size > 10 -> 10
        else -> 5
    }
    var segment by rememberSaveable(queue.size) { mutableIntStateOf(0) }
    val indices = remember(queue, query, segment, searching) {
        musicQueueIndices(queue, query, if (searching) 0 else segment, groupSize)
    }
    val focus = LocalFocusManager.current
    val queueList = rememberLazyListState()
    val resultList = rememberLazyListState()
    val leave: () -> Unit = {
        focus.clearFocus()
        if (searching && !search) {
            searching = false
            query = ""
            resultList.requestScrollToItem(0)
        } else onBack()
    }
    BackHandler(enabled = searching && !search, onBack = leave)
    val select: (Int) -> Unit = {
        focus.clearFocus()
        onSelect(it)
    }
    Surface(Modifier.fillMaxSize(), color = QueueBackground, contentColor = Color.White) {
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(0f to Color(0xFF321C22), .40f to QueueBackground, 1f to QueueBackground),
            ).safeDrawingPadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(Modifier.widthIn(max = 840.dp).fillMaxSize()) {
                QueueToolbar(
                    state = state, query = if (searching) query else null,
                    onBack = leave, onSearch = { searching = true }, onToggleCollect = onToggleCollect,
                    onQuery = {
                        query = it
                        resultList.requestScrollToItem(0)
                    },
                )
                LazyColumn(
                    state = if (searching) resultList else queueList,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 20.dp),
                ) {
                    if (!searching) {
                        item(key = "header") {
                            Column {
                                QueueCurrentCard(state, artworkPreview, onBack)
                                Row(
                                    Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp, top = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            stringResource(R.string.music_queue), Modifier.weight(1f, fill = false),
                                            fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            stringResource(R.string.music_queue_count, queue.size),
                                            Modifier.padding(start = 8.dp), color = QueueMuted, fontSize = 13.sp,
                                        )
                                    }
                                    QueueButton(R.drawable.ic_detail_cast, stringResource(R.string.common_cast), onCast)
                                    QueueButton(R.drawable.cinema_timer, stringResource(R.string.detail_stop_timer), onTimer, timerActive)
                                    if (current in queue.indices) {
                                        QueueButton(R.drawable.ic_episode_locate, stringResource(R.string.music_queue_locate), {
                                            segment = 0
                                            queueList.requestScrollToItem(current + 1)
                                        })
                                    }
                                }
                                QueueGroups(queue.size, groupSize, segment) { segment = it }
                            }
                        }
                    }
                    if (indices.isEmpty()) {
                        item {
                            Text(
                                if (query.isBlank()) stringResource(R.string.common_empty_content)
                                else stringResource(R.string.search_no_result, query.trim()),
                                Modifier.padding(24.dp), color = QueueMuted, maxLines = 3, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    items(indices, key = { it }) { index ->
                        Box(Modifier.padding(horizontal = 18.dp)) {
                            MusicTrackRow(
                                label = state.trackLabel(index), number = index + 1, current = index == current,
                                playing = state.playing, onClick = { select(index) },
                                artwork = musicTrackCover(state.queueArtwork.getOrNull(index), state.albumArtwork),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QueueToolbar(
    state: MusicPlayerState,
    query: String?,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onToggleCollect: () -> Unit,
    onQuery: (String) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        QueueButton(R.drawable.ic_arrow_left, stringResource(R.string.common_back), onBack)
        if (query != null) {
            QueueSearch(query, onQuery, Modifier.weight(1f))
        } else {
            Text(
                state.artist.ifBlank { state.title }.ifBlank { stringResource(R.string.music_default_name) },
                Modifier.weight(1f).padding(end = 6.dp),
                fontWeight = FontWeight.SemiBold, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Row(
                Modifier.clip(CircleShape).background(QueuePill).clickable(onClick = onSearch)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(painterResource(R.drawable.ic_home_search), stringResource(R.string.common_search), Modifier.size(18.dp))
                Text(stringResource(R.string.common_search), fontSize = 13.sp)
            }
        }
        QueueButton(
            if (state.collected) R.drawable.ic_tab_collect_filled else R.drawable.ic_tab_collect,
            stringResource(if (state.collected) R.string.detail_uncollect else R.string.common_collect),
            onToggleCollect, state.collected,
        )
    }
}

@Composable
private fun QueueCurrentCard(state: MusicPlayerState, artworkPreview: Painter?, onBack: () -> Unit) {
    val current = state.queueIndex
    if (current !in state.queue.indices) return
    val label = state.trackLabel(current)
    val shape = RoundedCornerShape(22.dp)
    val background = Brush.horizontalGradient(listOf(Color(0xFF522B31), Color(0xFF321D24), Color(0xFF24191D)))
    BoxWithConstraints(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 7.dp)
            .clip(shape).background(background).border(1.dp, Color.White.copy(alpha = .055f), shape)
            .clickable(onClick = onBack).padding(start = 18.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
    ) {
        val coverSize = (maxWidth * .33f).coerceIn(78.dp, 122.dp)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.size(5.dp).background(QueueAccent, CircleShape))
                    Text(
                        stringResource(if (state.playing) R.string.music_queue_now else R.string.music_queue_paused),
                        Modifier.padding(start = 6.dp), color = QueueAccent, fontSize = 12.sp,
                        fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    label.title.ifBlank { stringResource(R.string.music_song_index, current + 1) },
                    fontSize = 21.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                if (label.subtitle.isNotBlank()) {
                    Text(
                        label.subtitle, Modifier.padding(top = 3.dp), color = Color(0xFFDFCBCE),
                        fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            VinylSleeve(state.artwork.ifBlank { state.albumArtwork }, artworkPreview, coverSize)
        }
    }
}

@Composable
private fun QueueGroups(count: Int, groupSize: Int, segment: Int, onSegment: (Int) -> Unit) {
    if (count <= groupSize) return
    LazyRow(
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items(1 + (count + groupSize - 1) / groupSize) { part ->
            val active = segment == part
            val label = if (part == 0) stringResource(R.string.common_all)
            else {
                val first = (part - 1) * groupSize + 1
                val last = minOf(part * groupSize, count)
                if (first == last) first.toString() else "$first–$last"
            }
            Box(
                Modifier.heightIn(min = 40.dp).clip(CircleShape)
                    .semantics { selected = active }.clickable { onSegment(part) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label, Modifier.background(if (active) QueueAccent.copy(alpha = .15f) else Color.Transparent, CircleShape)
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                    color = if (active) QueueAccent else QueueMuted,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal, fontSize = 13.sp,
                )
            }
        }
    }
}

@Composable
internal fun MusicTrackRow(
    label: MusicTrackLabel,
    number: Int,
    current: Boolean,
    playing: Boolean,
    onClick: () -> Unit,
    artwork: String = "",
    artworkPreview: Painter? = null,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 54.dp).semantics { selected = current }
            .clickable(onClick = onClick).padding(vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.widthIn(min = 26.dp), contentAlignment = Alignment.Center) {
            if (current) QueueEqualizer(playing)
            else Text(number.toString().padStart(2, '0'), color = QueueMuted, fontSize = 13.sp)
        }
        if (artwork.isNotBlank() || artworkPreview != null) {
            QueueCover(artwork, artworkPreview, Modifier.size(40.dp).clip(RoundedCornerShape(9.dp)))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                label.title.ifBlank { stringResource(R.string.music_song_index, number) },
                color = if (current) QueueAccent else Color(0xFFFFF6F5),
                fontWeight = if (current) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 16.sp, lineHeight = 21.sp,
            )
            if (label.subtitle.isNotBlank()) {
                Text(
                    label.subtitle, color = QueueMuted, fontSize = 13.sp, lineHeight = 17.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        val tint = if (current) QueueAccent else QueueMuted
        Box(
            Modifier.size(24.dp).border(1.dp, tint.copy(alpha = .48f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Default.PlayArrow, null, Modifier.size(16.dp), tint = tint)
        }
    }
}

@Composable
private fun QueueEqualizer(playing: Boolean) {
    val phase = if (playing) {
        rememberInfiniteTransition(label = "equalizer").animateFloat(
            initialValue = 0f, targetValue = (2 * PI).toFloat(),
            animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing)), label = "level",
        )
    } else null
    Canvas(Modifier.size(18.dp)) {
        repeat(4) { i ->
            val x = size.width * (i + .5f) / 4
            val level = if (phase == null) .22f else .54f + .32f * sin(phase.value * (1 + i % 2) + 2.4f * i)
            val half = size.height * level / 2
            drawLine(
                QueueAccent, Offset(x, center.y - half), Offset(x, center.y + half),
                strokeWidth = 2.25.dp.toPx(), cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
internal fun QueueButton(@DrawableRes icon: Int, label: String, onClick: () -> Unit, active: Boolean = false) {
    IconButton(onClick = onClick) {
        Icon(painterResource(icon), label, Modifier.size(22.dp), tint = if (active) QueueAccent else Color.White)
    }
}

@Composable
internal fun QueueSearch(query: String, onChange: (String) -> Unit, modifier: Modifier) {
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    LaunchedEffect(requester) { requester.requestFocus() }
    Row(
        modifier.background(QueuePill, CircleShape).heightIn(min = 44.dp).padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_home_search), null, Modifier.size(18.dp), tint = QueueMuted)
        BasicTextField(
            value = query,
            onValueChange = onChange,
            modifier = Modifier.weight(1f).focusRequester(requester).padding(8.dp),
            textStyle = TextStyle(color = Color.White, fontSize = 16.sp),
            cursorBrush = SolidColor(QueueAccent),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            decorationBox = { inner ->
                Box {
                    if (query.isEmpty()) Text(stringResource(R.string.common_search), color = QueueMuted, fontSize = 16.sp)
                    inner()
                }
            },
        )
        if (query.isNotEmpty()) {
            QueueButton(R.drawable.player_ic_close, stringResource(R.string.common_clear), {
                onChange("")
                requester.requestFocus()
            })
        }
    }
}

@Composable
internal fun QueueCover(artwork: String, preview: Painter?, modifier: Modifier) {
    Box(
        modifier.background(Brush.linearGradient(listOf(Color(0xFF7A454C), Color(0xFF3D2228)))),
        contentAlignment = Alignment.Center,
    ) {
        val cover = rememberMusicCover(artwork, preview)
        if (cover != null) {
            val imageLimit = with(androidx.compose.ui.platform.LocalDensity.current) {
                (minOf(cover.width, cover.height) * 1.45f).toDp()
            }
            Image(cover.painter, null, Modifier.size(imageLimit).clip(RoundedCornerShape(12)),
                alignment = cover.cropAlignment, contentScale = ContentScale.Crop)
        } else {
            Icon(Icons.Default.MusicNote, null, Modifier.fillMaxSize(.45f), tint = QueueMuted)
        }
    }
}

@Composable
internal fun MusicVinylCard(
    title: String,
    subtitle: String,
    artwork: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    artworkPreview: Painter? = null,
    onLongClick: (() -> Unit)? = null,
    actionIcon: ImageVector = Icons.Default.PlayArrow,
) {
    val background = Brush.horizontalGradient(listOf(Color(0xFF382B2E), Color(0xFF21191B)))
    Row(
        modifier.width(274.dp).heightIn(min = 120.dp).clip(RoundedCornerShape(23.dp))
            .background(background).combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(start = 14.dp, end = 7.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 4.dp)) {
            Text(title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(5.dp))
            Text(subtitle, color = QueueMuted, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(10.dp))
            Box(Modifier.size(24.dp).background(QueuePill, CircleShape), contentAlignment = Alignment.Center) {
                Icon(actionIcon, null, Modifier.size(16.dp), tint = Color.White)
            }
        }
        VinylSleeve(artwork, artworkPreview, 106.dp)
    }
}

@Composable
private fun VinylSleeve(artwork: String, preview: Painter?, coverSize: Dp) {
    Box(Modifier.width(coverSize * 1.39f).height(coverSize), contentAlignment = Alignment.CenterStart) {
        Canvas(Modifier.size(coverSize * .90f)) {
            val black = Color(0xFF110F10)
            val sheen = Color(0xFF706A6B)
            val radius = size.minDimension / 2
            drawCircle(Brush.sweepGradient(listOf(black, sheen, black, black, sheen, black, black)))
            repeat(13) { i ->
                drawCircle(Color.Black.copy(alpha = .28f), radius * (.5f + i * .039f), style = Stroke(.7.dp.toPx()))
            }
            drawCircle(Color.White.copy(alpha = .12f), radius * .99f, style = Stroke(.6.dp.toPx()))
            drawCircle(Color(0xFF191619), radius * .48f)
            drawCircle(Color(0xFFE9515C), radius * .32f)
            drawCircle(black, radius * .07f)
        }
        QueueCover(
            artwork, preview, Modifier.align(Alignment.CenterEnd).size(coverSize).clip(RoundedCornerShape(16.dp)),
        )
    }
}
