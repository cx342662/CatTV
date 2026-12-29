package com.github.avbox.osc.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.avbox.osc.R
import com.github.avbox.osc.ui.music.MusicTrackRow
import com.github.avbox.osc.ui.music.QueueButton
import com.github.avbox.osc.ui.music.QueueCover
import com.github.avbox.osc.ui.music.QueueSearch
import com.github.avbox.osc.ui.music.musicTrackCover
import com.github.avbox.osc.ui.music.musicTrackLabel

private val ArtistWine = Color(0xFF150E10)
private val ArtistCoral = Color(0xFFFFA49D)
private val ArtistMuted = Color(0xFFC2ADB2)

@Composable
internal fun MusicArtistPage(
    artist: String,
    artwork: String,
    bio: String,
    tracks: List<String>,
    currentIndex: Int,
    collected: Boolean,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    onSelect: (Int) -> Unit,
    onToggleCollect: () -> Unit,
    onCast: () -> Unit,
    lines: List<String> = emptyList(),
    lineIndex: Int = 0,
    onLine: (Int) -> Unit = {},
    loading: Boolean = false,
    playing: Boolean = false,
    listState: LazyListState = rememberLazyListState(),
    trackArtwork: List<String> = emptyList(),
    artworkPreview: Painter? = null,
) {
    var query by rememberSaveable(artist, lineIndex) { mutableStateOf<String?>(null) }
    var reversed by rememberSaveable(artist, lineIndex) { mutableStateOf(false) }
    val searching = query != null
    val results = rememberLazyListState()
    val scroll = if (searching) results else listState
    val indices = remember(tracks, query, reversed) {
        val term = query.orEmpty().trim()
        val order = if (reversed) tracks.indices.reversed() else tracks.indices
        order.filter { term.isEmpty() || tracks[it].contains(term, ignoreCase = true) }
    }
    val focus = LocalFocusManager.current
    val close: () -> Unit = {
        if (searching) {
            focus.clearFocus()
            query = null
        } else onBack()
    }
    BackHandler(enabled = searching, onBack = close)
    val headerGone by remember(listState) { derivedStateOf { listState.firstVisibleItemIndex > 0 } }
    Surface(Modifier.fillMaxSize(), color = ArtistWine, contentColor = Color.White) {
        BoxWithConstraints(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(0f to Color(0xFF49252C), .42f to Color(0xFF221418), .72f to ArtistWine, 1f to ArtistWine),
            ).safeDrawingPadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            val horizontal = maxWidth >= 540.dp || maxHeight < 680.dp
            val size = if (horizontal) (maxWidth * .32f).coerceIn(94.dp, 176.dp)
                else (maxWidth * .43f).coerceIn(136.dp, 184.dp)
            Column(Modifier.widthIn(max = 800.dp).fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    QueueButton(R.drawable.ic_arrow_left, stringResource(R.string.common_back), close)
                    if (searching) {
                        QueueSearch(query.orEmpty(), {
                            query = it
                            results.requestScrollToItem(0)
                        }, Modifier.weight(1f).padding(end = 10.dp))
                    } else {
                        Text(
                            if (headerGone) artist else "", Modifier.weight(1f), fontWeight = FontWeight.SemiBold,
                            fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        if (!loading) {
                            QueueButton(R.drawable.ic_home_search, stringResource(R.string.common_search), {
                                query = ""
                                results.requestScrollToItem(0)
                            })
                            QueueButton(
                                if (collected) R.drawable.ic_tab_collect_filled else R.drawable.ic_tab_collect,
                                stringResource(if (collected) R.string.detail_uncollect else R.string.common_collect),
                                onToggleCollect, collected,
                            )
                            if (tracks.isNotEmpty()) QueueButton(R.drawable.ic_detail_cast, stringResource(R.string.common_cast), onCast)
                        }
                    }
                }
                if (loading) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(32.dp), color = ArtistCoral, strokeWidth = 3.dp)
                    }
                } else {
                    LazyColumn(
                        state = scroll, modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
                    ) {
                        if (!searching) {
                            item(key = "artist") {
                                ArtistHeader(artist, artwork, bio, tracks.isNotEmpty(), onPlay, horizontal, size, artworkPreview)
                                if (lines.size > 1) ArtistLines(lines, lineIndex, onLine)
                            }
                        }
                        item(key = "songs") {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.music_artist_tracks), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    stringResource(R.string.music_queue_count, indices.size),
                                    Modifier.weight(1f).padding(start = 8.dp), fontSize = 13.sp, color = ArtistMuted,
                                )
                                if (indices.size > 1) {
                                    QueueButton(
                                        R.drawable.ic_episode_reverse,
                                        stringResource(if (reversed) R.string.detail_order_asc else R.string.detail_order_desc),
                                        {
                                            reversed = !reversed
                                            scroll.requestScrollToItem(scroll.firstVisibleItemIndex, scroll.firstVisibleItemScrollOffset)
                                        }, reversed,
                                    )
                                } else Spacer(Modifier.height(48.dp))
                            }
                        }
                        if (indices.isEmpty()) {
                            item {
                                Text(
                                    if (query.isNullOrBlank()) stringResource(R.string.music_artist_empty)
                                    else stringResource(R.string.search_no_result, query.orEmpty().trim()),
                                    Modifier.fillMaxWidth().padding(vertical = 28.dp), color = ArtistMuted,
                                    textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        items(indices, key = { it }) { index ->
                            MusicTrackRow(
                                label = musicTrackLabel(tracks[index], artist), number = index + 1,
                                current = index == currentIndex, playing = playing,
                                onClick = {
                                    focus.clearFocus()
                                    onSelect(index)
                                },
                                artwork = musicTrackCover(trackArtwork.getOrNull(index), artwork),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ArtistHeader(
    artist: String,
    artwork: String,
    bio: String,
    playable: Boolean,
    onPlay: () -> Unit,
    horizontal: Boolean,
    size: Dp,
    preview: Painter?,
) {
    val shape = RoundedCornerShape(22.dp)
    val cover: @Composable () -> Unit = {
        QueueCover(
            artwork, preview, Modifier.size(size).shadow(16.dp, shape).clip(shape)
                .border(1.dp, Color.White.copy(alpha = .13f), shape),
        )
    }
    val info: @Composable () -> Unit = {
        Column(horizontalAlignment = if (horizontal) Alignment.Start else Alignment.CenterHorizontally) {
            Text(
                artist.ifBlank { stringResource(R.string.music_default_name) },
                fontSize = 25.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold,
                textAlign = if (horizontal) TextAlign.Start else TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (bio.isNotBlank()) ArtistBio(bio, horizontal)
            if (playable) {
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = onPlay, modifier = Modifier.widthIn(min = if (horizontal) 116.dp else 150.dp),
                    shape = CircleShape, colors = ButtonDefaults.buttonColors(containerColor = ArtistCoral, contentColor = ArtistWine),
                ) {
                    Icon(Icons.Default.PlayArrow, null, Modifier.size(21.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(stringResource(R.string.common_play), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
    if (horizontal) {
        Row(Modifier.fillMaxWidth().padding(bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            cover()
            Spacer(Modifier.width(18.dp))
            info()
        }
    } else {
        Column(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            cover()
            Spacer(Modifier.height(15.dp))
            info()
        }
    }
}

@Composable
private fun ArtistBio(text: String, horizontal: Boolean) {
    var expanded by rememberSaveable(text) { mutableStateOf(false) }
    var clipped by remember(text) { mutableStateOf(false) }
    val expandable = expanded || clipped
    Row(
        Modifier.padding(top = 6.dp).clickable(enabled = expandable) { expanded = !expanded },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text, Modifier.weight(1f, fill = false), color = ArtistMuted, fontSize = 13.sp, lineHeight = 19.sp,
            maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
            textAlign = if (horizontal || expanded) TextAlign.Start else TextAlign.Center,
            onTextLayout = { if (!expanded) clipped = it.hasVisualOverflow },
        )
        if (expandable) {
            Icon(
                painterResource(R.drawable.ic_arrow_down), stringResource(if (expanded) R.string.detail_collapse else R.string.detail_expand),
                Modifier.padding(start = 4.dp).size(16.dp).rotate(if (expanded) 180f else 0f), tint = ArtistMuted,
            )
        }
    }
}

@Composable
private fun ArtistLines(lines: List<String>, current: Int, onLine: (Int) -> Unit) {
    LazyRow(
        state = rememberLazyListState(initialFirstVisibleItemIndex = current.coerceIn(lines.indices)),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        items(lines.size) { index ->
            val active = index == current
            Text(
                lines[index].ifBlank { stringResource(R.string.music_artist_line, index + 1) },
                Modifier.widthIn(max = 200.dp).padding(vertical = 5.dp).clip(CircleShape)
                    .background(if (active) ArtistCoral.copy(alpha = .15f) else Color.White.copy(alpha = .06f))
                    .semantics { selected = active }.clickable { if (!active) onLine(index) }
                    .padding(horizontal = 13.dp, vertical = 7.dp),
                color = if (active) ArtistCoral else ArtistMuted, fontSize = 13.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
