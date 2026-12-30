package com.github.avbox.osc.ui.music

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.avbox.osc.R
import com.github.avbox.osc.ui.components.AVBoxOptionMenu
import com.github.avbox.osc.ui.player.CastSheet
import com.github.avbox.osc.ui.player.PlayerTipState

private val Wine = Color(0xFF150E10)
private val Glass = Color(0x4011273A)
private enum class MusicPage { Playing, Queue, Search }

@Composable
internal fun MusicPlayerScreen(
    state: MusicPlayerState,
    onBack: () -> Unit,
    onTogglePlay: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onSelectQueue: (Int) -> Unit,
    onCyclePlayMode: () -> Unit,
    onToggleCollect: () -> Unit,
    onCast: () -> Unit,
    onTimer: (Long?) -> Unit,
    artworkPreview: Painter? = null,
    onImportLyrics: () -> Unit = {},
    onRemoveLyrics: () -> Unit = {},
    onPasteLyrics: (String) -> Unit = {},
    onToggleCoverStyle: () -> Unit = {},
) {
    var timerOpen by rememberSaveable { mutableStateOf(false) }
    val deadline by com.github.avbox.osc.player.PlaybackStopTimerState.deadline.collectAsState()
    val remaining = rememberTimerSeconds(deadline)
    val openTimer = { timerOpen = true }
    var page by rememberSaveable { mutableStateOf(MusicPage.Playing) }
    var lyricsOpen by rememberSaveable { mutableStateOf(false) }
    var confirmRemove by remember(state.waveSeed) { mutableStateOf(false) }
    var pasteOpen by remember(state.waveSeed) { mutableStateOf(false) }
    if (confirmRemove && state.localLyrics) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text(stringResource(R.string.music_lyrics_remove)) },
            text = { Text(stringResource(R.string.music_lyrics_confirm)) },
            confirmButton = {
                TextButton(onClick = { confirmRemove = false; onRemoveLyrics() }) {
                    Text(stringResource(R.string.common_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemove = false }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }
    val expanded = lyricsOpen && state.lyrics.isNotEmpty()
    val back = {
        if (page != MusicPage.Playing) page = MusicPage.Playing
        else if (expanded) lyricsOpen = false
        else onBack()
    }
    BackHandler(enabled = page != MusicPage.Playing || expanded, onBack = back)
    Box(Modifier.fillMaxSize().background(Wine)) {
        AnimatedContent(
            targetState = page,
            transitionSpec = {
                val direction = if (targetState != MusicPage.Playing) 1 else -1
                (slideInVertically(tween(265)) { direction * it / 8 } + fadeIn(tween(210))) togetherWith
                    (slideOutVertically(tween(210)) { -direction * it / 12 } + fadeOut(tween(180)))
            },
            label = "musicPage",
        ) { target ->
            if (target == MusicPage.Playing) {
                val cover = rememberMusicCover(state.artwork, artworkPreview, state.albumArtwork, maxPixels = 1024)
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val wide = maxWidth >= 560.dp && maxWidth > maxHeight
                    val moving = state.playing && !state.buffering
                    val angle = rememberRecordAngle(moving)
                    val immersive = state.immersive && cover != null
                    MusicBackdrop(cover, wide, expanded, immersive, angle)
                    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                        MusicToolbar(state, expanded, back, { page = MusicPage.Search }, onImportLyrics,
                            { pasteOpen = true }, { confirmRemove = true },
                            onCast, openTimer, deadline > 0, onToggleCoverStyle)
                        val label = stringResource(R.string.music_show_lyrics)
                        val tapCover = if (!expanded && state.lyrics.isNotEmpty()) {
                            Modifier.semantics { contentDescription = label }.clickable(
                                interactionSource = null, indication = null,
                            ) { lyricsOpen = true }
                        } else Modifier
                        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.Center) {
                            if (wide) {
                                val artwork = Modifier.weight(1f).fillMaxHeight().then(tapCover)
                                if (immersive) Spacer(artwork) else MusicTurntable(cover, moving, angle, artwork)
                            }
                            BoxWithConstraints(if (wide) Modifier.fillMaxWidth(.51f).fillMaxHeight()
                                else Modifier.widthIn(max = 620.dp).fillMaxSize()) {
                                val panelHeight = maxHeight
                                val compact = panelHeight < 470.dp
                                val side = (maxWidth * .07f).coerceAtMost(46.dp)
                                Column(Modifier.fillMaxSize().padding(bottom =
                                    if (compact) 4.dp else (panelHeight * .067f).coerceAtMost(68.dp))) {
                                    if (!expanded) {
                                        if (wide) Spacer(Modifier.weight(1f))
                                        else {
                                            val artwork = Modifier.weight(1f).fillMaxWidth().then(tapCover)
                                            if (immersive) Spacer(artwork) else MusicTurntable(cover, moving, angle, artwork)
                                        }
                                    }
                                    Column(Modifier.fillMaxWidth().padding(horizontal = side)
                                        .then(if (expanded) Modifier.weight(1f) else Modifier)) {
                                        MusicTrackInfo(state, expanded, compact, onSeek, onToggleCollect,
                                            deadline > 0, openTimer)
                                    }
                                    if (!compact) Spacer(Modifier.height((panelHeight * .012f).coerceAtMost(12.dp)))
                                    Box(Modifier.padding(horizontal = side)) {
                                        key(state.waveSeed) {
                                            MusicSeekBar(state.positionMs, state.durationMs, onSeek, remaining)
                                        }
                                    }
                                    if (!compact) Spacer(Modifier.height((panelHeight * .032f).coerceAtMost(28.dp)))
                                    Box(Modifier.padding(horizontal = (side - 9.dp).coerceAtLeast(0.dp))) {
                                        MusicControls(state, compact, onTogglePlay, onPrevious, onNext, onCyclePlayMode) {
                                            page = MusicPage.Queue
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                MusicQueueScreen(
                    state = state, search = target == MusicPage.Search, onBack = back,
                    onSelect = { index ->
                        page = MusicPage.Playing
                        onSelectQueue(index)
                    },
                    onToggleCollect = onToggleCollect, onCast = onCast, onTimer = openTimer,
                    timerActive = deadline > 0, artworkPreview = artworkPreview,
                )
            }
        }
        MusicTipOverlay(state.tip)
        if (pasteOpen) PasteLyricsDialog(
            onDismiss = { pasteOpen = false },
            onSave = { pasteOpen = false; onPasteLyrics(it) },
        )
    }
    state.castSheet?.let { sheet -> CastSheet(sheet) { state.dismissCastSheet() } }
    if (timerOpen) MusicTimerSheet(deadline, remaining, { timerOpen = false }, onTimer)
}

@Composable
private fun MusicToolbar(
    state: MusicPlayerState, expanded: Boolean, onBack: () -> Unit, onSearch: () -> Unit,
    onImport: () -> Unit, onPaste: () -> Unit, onRemove: () -> Unit,
    onCast: () -> Unit, onTimer: () -> Unit, timerActive: Boolean, onToggleCoverStyle: () -> Unit,
) {
    var menu by remember(state.waveSeed) { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MusicAction(
            if (expanded) R.drawable.player_ic_close else R.drawable.ic_arrow_left,
            stringResource(if (expanded) R.string.music_hide_lyrics else R.string.common_back),
            onBack, 21.dp, Glass,
        )
        Spacer(Modifier.weight(1f))
        Box(Modifier.height(48.dp).clip(CircleShape).clickable(onClick = onSearch), contentAlignment = Alignment.Center) {
            Row(
                Modifier.height(32.dp).background(Glass, CircleShape).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(painterResource(R.drawable.ic_home_search), null, Modifier.size(16.dp), tint = Color.White)
                Text(stringResource(R.string.common_search), color = Color.White, fontSize = 12.sp, maxLines = 1)
            }
        }
        Box {
            MusicAction(R.drawable.ic_more_vert, stringResource(R.string.player_menu_more), { menu = true }, 21.dp, Glass)
            val actions = buildList {
                add((if (state.immersive) R.string.music_style_disc else R.string.music_style_cover) to onToggleCoverStyle)
                add(R.string.music_lyrics_import to onImport)
                add(R.string.music_lyrics_paste to onPaste)
                if (state.localLyrics) add(R.string.music_lyrics_remove to onRemove)
                add(R.string.common_cast to onCast)
                add((if (timerActive) R.string.stop_timer_active else R.string.music_sleep_timer) to onTimer)
            }
            AVBoxOptionMenu(
                expanded = menu, options = actions.map { stringResource(it.first) }, selectedIndex = -1,
                onSelect = { index -> menu = false; actions[index].second() },
                onDismissRequest = { menu = false },
            )
        }
    }
}

@Composable
private fun MusicAction(
    @DrawableRes icon: Int, label: String, click: () -> Unit, size: Dp, fill: Color = Color.Transparent,
    tint: Color = Color.White,
) {
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = click), contentAlignment = Alignment.Center) {
        if (fill != Color.Transparent) Box(Modifier.size(32.dp).background(fill, CircleShape))
        Icon(painterResource(icon), label, Modifier.size(size), tint = tint)
    }
}

@Composable
private fun ColumnScope.MusicTrackInfo(
    state: MusicPlayerState, expanded: Boolean, compact: Boolean, seek: (Long) -> Unit, collect: () -> Unit,
    timerActive: Boolean, onTimer: () -> Unit,
) {
    val lines = state.lyrics
    val current = lyricIndex(lines, state.positionMs)
    val track = state.subtitle.trim()
    val generic = track.isBlank() || (state.queue.size <= 1 && (
        track.all(Char::isDigit) || track == stringResource(R.string.common_play) ||
            track == stringResource(R.string.episode_main_label)
        ))
    val label = remember(track, state.artist, state.title) { musicTrackLabel(track, state.artist.ifBlank { state.title }) }
    val title = if (generic) state.title else label.title
    val artist = listOf(state.artist.ifBlank { if (title == state.title) state.sourceName else state.title }, label.subtitle)
        .filter { it.isNotBlank() && it != title }.distinct().joinToString(" · ")
    if (!expanded && lines.isNotEmpty()) {
        key(state.waveSeed) { LyricPreview(lines, current, state.positionMs, compact, seek) }
        Spacer(Modifier.height(if (compact) 6.dp else 16.dp))
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                title, color = Color.White, fontWeight = FontWeight.Bold,
                fontSize = if (compact) 20.sp else 26.sp, lineHeight = if (compact) 25.sp else 33.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (artist.isNotBlank()) {
                Spacer(Modifier.height(if (compact) 1.dp else 4.dp))
                Text(artist, color = Color.White.copy(.80f), fontSize = if (compact) 13.sp else 15.sp,
                    lineHeight = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        MusicAction(
            R.drawable.cinema_timer,
            stringResource(if (timerActive) R.string.stop_timer_active else R.string.music_sleep_timer),
            onTimer, 23.dp, fill = if (timerActive) Color.White else Color.Transparent,
            tint = if (timerActive) Wine else Color.White,
        )
        MusicAction(
            if (state.collected) R.drawable.ic_tab_collect_filled else R.drawable.ic_tab_collect,
            stringResource(if (state.collected) R.string.detail_uncollect else R.string.common_collect),
            collect, 24.dp,
        )
    }
    if (expanded) {
        val list = key(state.waveSeed) { rememberLazyListState() }
        val timed = lines.first().timeMs >= 0
        LaunchedEffect(lines, current) {
            if (!timed) return@LaunchedEffect
            val target = current.coerceAtLeast(0)
            if (kotlin.math.abs(list.firstVisibleItemIndex - target) > 5) list.scrollToItem(target)
            else list.animateScrollToItem(target)
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                Modifier.fillMaxSize(), state = list,
                contentPadding = PaddingValues(vertical = if (timed) (maxHeight / 2 - 22.dp).coerceAtLeast(0.dp) else 12.dp),
            ) {
                itemsIndexed(lines) { index, line ->
                    val distance = if (timed && current >= 0) kotlin.math.abs(index - current) else 0
                    val emphasis by animateFloatAsState(
                        when (distance) { 0 -> 1f; 1 -> .68f; 2 -> .52f; else -> .36f },
                        tween(290), label = "lyricEmphasis",
                    )
                    val scale by animateFloatAsState(if (distance == 0) 1f else .91f,
                        tween(300), label = "lyricScale")
                    val soften = if (distance > 2 && !list.isScrollInProgress) Modifier.blur(.85.dp) else Modifier
                    Text(
                        lyricText(line, index == current, state.positionMs), color = Color.White,
                        fontSize = if (timed) 19.sp else 17.sp, lineHeight = 26.sp, textAlign = TextAlign.Center,
                        fontWeight = if (timed) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.fillMaxWidth().clickable(enabled = timed) { seek(line.timeMs) }
                            .graphicsLayer { alpha = emphasis; scaleX = scale; scaleY = scale }
                            .then(soften).padding(vertical = 9.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun lyricText(line: LyricLine, active: Boolean, positionMs: Long): AnnotatedString {
    val end = if (active) line.sungEnd(positionMs) else line.text.length
    return remember(line, end) {
        buildAnnotatedString {
            append(line.text)
            if (end < length) addStyle(SpanStyle(color = Color.White.copy(.48f)), end, length)
        }
    }
}

@Composable
private fun LyricPreview(lines: List<LyricLine>, current: Int, positionMs: Long, compact: Boolean, seek: (Long) -> Unit) {
    AnimatedContent(
        targetState = current.coerceAtLeast(0),
        transitionSpec = {
            (slideInVertically { it / 3 } + fadeIn()) togetherWith
                (slideOutVertically { -it / 3 } + fadeOut())
        }, label = "lyrics",
    ) { index ->
        Column(Modifier.fillMaxWidth()) {
            repeat(2) { row ->
                val line = lines.getOrNull(index + row)
                val height = if (compact) 22.dp else 27.dp
                if (line == null) Spacer(Modifier.height(height)) else Box(
                    Modifier.fillMaxWidth().height(height).clickable(enabled = line.timeMs >= 0) { seek(line.timeMs) },
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(lyricText(line, row == 0 && current >= 0, positionMs),
                        fontSize = if (compact) 14.sp else 16.sp, maxLines = 1,
                        color = Color.White.copy(if (row == 0 && current >= 0) 1f else .63f),
                        overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MusicSeekBar(position: Long, duration: Long, seek: (Long) -> Unit, remaining: State<Long>) {
    var drag by remember(duration) { mutableStateOf<Float?>(null) }
    val end = duration.coerceAtLeast(1L)
    val positionMs = drag?.let { (it * end).toLong() } ?: position.coerceAtLeast(0L)
    val fraction = drag ?: (positionMs.toFloat() / end).coerceIn(0f, 1f)
    Box(Modifier.fillMaxWidth().height(54.dp)) {
        Slider(
            state = remember { SliderState() }.apply { value = if (duration > 0) fraction else 0f },
            onValueChange = { drag = it },
            onValueChangeFinished = {
                drag?.let { seek((it * end).toLong()) }
                drag = null
            },
            enabled = duration > 0,
            thumb = { Spacer(Modifier.size(8.dp)) },
            track = {
                Canvas(Modifier.fillMaxWidth().height(8.dp)) {
                    val start = Offset(0f, center.y)
                    val endPoint = Offset(size.width, center.y)
                    val width = 6.dp.toPx()
                    drawLine(Color.White.copy(.24f), start, endPoint, width, cap = StrokeCap.Round)
                    if (duration > 0) {
                        val dot = Offset(size.width * fraction, center.y)
                        if (dot.x > 0) drawLine(
                            Brush.horizontalGradient(listOf(Color.White.copy(.88f), Color.White), endX = dot.x),
                            start, dot, width, cap = StrokeCap.Round,
                        )
                    }
                }
            },
        )
        Row(Modifier.fillMaxWidth().align(Alignment.BottomCenter), verticalAlignment = Alignment.CenterVertically) {
            Text(formatDuration(positionMs), color = Color.White.copy(.82f), fontSize = 12.sp, lineHeight = 14.sp)
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                MusicTimerCaption(remaining)
            }
            Text(formatDuration(duration), color = Color.White.copy(.82f), fontSize = 12.sp, lineHeight = 14.sp)
        }
    }
}

@Composable
private fun MusicControls(
    state: MusicPlayerState, compact: Boolean, toggle: () -> Unit, previous: () -> Unit, next: () -> Unit,
    cycle: () -> Unit, openQueue: () -> Unit,
) {
    val mode = when (state.playMode) {
        MusicPlayMode.SINGLE -> R.drawable.ic_repeat_one
        MusicPlayMode.LIST -> R.drawable.ic_repeat
        MusicPlayMode.ORDER -> R.drawable.ic_order_play
    }
    Row(
        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MusicAction(mode, stringResource(state.playMode.labelRes), cycle, 26.dp)
        MusicAction(R.drawable.player_ic_prev, stringResource(R.string.music_previous), previous, 40.dp)
        Box(
            Modifier.size(if (compact) 52.dp else 62.dp).clip(CircleShape)
                .clickable(role = Role.Button, onClick = toggle),
            contentAlignment = Alignment.Center,
        ) {
            if (state.buffering) {
                CircularProgressIndicator(Modifier.fillMaxSize(), color = Color.White.copy(.7f), strokeWidth = 2.dp)
            }
            Icon(
                painterResource(if (state.playing) R.drawable.player_ic_pause else R.drawable.player_ic_play),
                stringResource(if (state.playing) R.string.common_pause else R.string.common_play),
                Modifier.size(if (compact) 40.dp else 50.dp), tint = Color.White,
            )
        }
        MusicAction(R.drawable.player_ic_next, stringResource(R.string.music_next), next, 40.dp)
        MusicAction(R.drawable.ic_music_queue, stringResource(R.string.music_queue), openQueue, 26.dp)
    }
}

@Composable
private fun MusicTipOverlay(tip: PlayerTipState) {
    if (tip.msg.isEmpty()) return
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (tip.loading) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                }
                Text(
                    text = tip.msg,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (tip.err) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

internal fun lyricIndex(lines: List<LyricLine>, positionMs: Long): Int {
    if (lines.isEmpty() || lines.first().timeMs < 0) return -1
    var low = 0
    var high = lines.size - 1
    var result = -1
    while (low <= high) {
        val mid = (low + high) / 2
        if (lines[mid].timeMs <= positionMs) {
            result = mid
            low = mid + 1
        } else {
            high = mid - 1
        }
    }
    return result
}

internal fun formatDuration(ms: Long): String {
    val safe = ms.coerceAtLeast(0L) / 1000
    val minute = safe / 60
    val second = safe % 60
    return "%d:%02d".format(minute, second)
}
