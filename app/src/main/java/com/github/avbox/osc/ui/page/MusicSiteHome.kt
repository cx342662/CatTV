package com.github.avbox.osc.ui.page

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.MovieSort
import com.github.avbox.osc.ui.components.LocalCardPreviewMode
import com.github.avbox.osc.ui.components.categoryPlaceholder
import com.github.avbox.osc.ui.music.MusicVinylCard
import com.github.avbox.osc.ui.music.QueueCover
import com.github.avbox.osc.ui.page.HomeViewModel.Partition
import com.github.avbox.osc.ui.page.HomeViewModel.PartitionState
import com.github.avbox.osc.util.isArtistCategory
import kotlinx.coroutines.flow.first

private val MusicInset = 20.dp
private val MusicMuted = Color(0xFFBAABAE)
private val MusicPanel = Color(0xFF251B1D)
private val ListeningName = Regex("推荐|推薦|大家都在[听聽]|recommend", RegexOption.IGNORE_CASE)
private val TrendingName = Regex("[热熱](播|歌|榜|门|門|听|聽)|trending|popular|\\bhot\\b", RegexOption.IGNORE_CASE)

private fun Partition.isArtistCategory() = isArtistCategory(sort.name)

@Composable
internal fun MusicSiteHome(
    rec: List<Movie.Video>,
    partitions: List<Partition>,
    topPadding: Dp,
    bottomPadding: Dp,
    onClick: (Movie.Video) -> Unit,
    onLongClick: (Movie.Video) -> Unit,
    onCategory: (MovieSort.SortData) -> Unit,
    onLoad: (String) -> Unit,
    modifier: Modifier = Modifier,
    artworkPreview: Painter? = null,
    onLoadMore: (Partition) -> Unit = {},
) {
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val listening = if (rec.isEmpty() && partitions.size > 1) partitions.firstOrNull {
        ListeningName.containsMatchIn(it.sort.name.orEmpty())
    } else null
    val trending = partitions.firstOrNull {
        partitions.size > 1 && it !== listening && TrendingName.containsMatchIn(it.sort.name.orEmpty())
    }
    val categories = partitions.filterNot { it === listening || it === trending }
    val selected = categories.firstOrNull { it.sort.id == selectedId } ?: categories.firstOrNull()
    val artist = selected?.isArtistCategory() == true
    val mixed = categories.any { it.isArtistCategory() } && categories.any { !it.isArtistCategory() }
    val useCategoryPicks = rec.isEmpty() && listening == null
    val shelves = remember(selected, partitions, rec) {
        // A site may have only a directory, only a home feed, or both. Fill missing
        // rows from the active tab without turning its entries into a popularity chart.
        musicShelves(
            videos = selected?.videos ?: if (partitions.isEmpty()) rec else emptyList(),
            feature = useCategoryPicks || partitions.isEmpty(),
            listRemaining = trending == null,
            otherArtists = if (artist) categories.filter { it !== selected && it.isArtistCategory() } else emptyList(),
        )
    }
    val recommendations = when {
        partitions.isEmpty() || useCategoryPicks -> shelves.featured
        else -> listening?.videos ?: rec
    }
    val showArtistPicks = artist && useCategoryPicks
    val list = rememberLazyListState()
    if (trending == null && selected != null) {
        val requested = remember { mutableMapOf<String?, Int>() }
        val id = selected.sort.id
        LaunchedEffect(id, shelves.size, selected.state, selected.hasMore) {
            // Some sources have no page count and repeat the last page indefinitely.
            if (selected.state != PartitionState.Ready || !selected.hasMore || shelves.size == 0 ||
                requested[id] == shelves.size) return@LaunchedEffect
            snapshotFlow {
                val layout = list.layoutInfo
                val last = layout.visibleItemsInfo.lastOrNull()?.index ?: -1
                last >= 0 && last >= layout.totalItemsCount - 2
            }.first { it }
            requested[id] = shelves.size
            onLoadMore(selected)
        }
    }

    LazyColumn(
        modifier.fillMaxSize().background(Color(0xFF150E10)).padding(top = topPadding),
        state = list,
        contentPadding = PaddingValues(top = 8.dp, bottom = bottomPadding + 12.dp),
    ) {
        if (recommendations.isNotEmpty() || listening != null) {
            item(if (useCategoryPicks) "featured:${selected?.sort?.id}" else "listening") {
                val title = when {
                    showArtistPicks -> R.string.music_site_artist_picks
                    useCategoryPicks -> R.string.music_site_picks
                    else -> R.string.music_site_listening
                }
                MusicSectionHeader(stringResource(title), listening, onCategory)
                if (recommendations.isNotEmpty()) {
                    LazyRow(contentPadding = PaddingValues(horizontal = MusicInset),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(recommendations) { video ->
                            MusicVinylCard(
                                title = video.name.orEmpty(), subtitle = video.musicSubtitle(),
                                artwork = video.pic.orEmpty(), artworkPreview = video.preview(artworkPreview),
                                onClick = { onClick(video) }, onLongClick = { onLongClick(video) },
                                actionIcon = musicBadgeIcon(showArtistPicks),
                            )
                        }
                    }
                } else if (listening != null) MusicPartitionStatus(listening, onLoad)
                Spacer(Modifier.height(16.dp))
            }
        }

        if (selected != null || shelves.covers.isNotEmpty()) {
            item("categories") {
                val title = when {
                    selected == null -> R.string.music_site_picks
                    mixed || (useCategoryPicks && !artist) -> R.string.music_site_categories
                    artist -> R.string.music_site_artists
                    else -> R.string.music_site_playlists
                }
                MusicSectionHeader(stringResource(title), selected, onCategory)
                if (selected != null) MusicCategoryChips(categories, selected) {
                    selectedId = it
                    if (useCategoryPicks) list.requestScrollToItem(0)
                }
                Spacer(Modifier.height(14.dp))
            }
            item("albums:${selected?.sort?.id}") {
                val covers = shelves.covers
                if (covers.isEmpty() && selected != null) MusicPartitionStatus(selected, onLoad)
                else BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val side = if (maxWidth >= 700.dp) ((maxWidth - 88.dp) / 5).coerceAtMost(180.dp)
                        else (maxWidth * .37f).coerceIn(124.dp, 180.dp)
                    LazyRow(contentPadding = PaddingValues(horizontal = MusicInset),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(covers) { video ->
                            Column(Modifier.width(side).clip(RoundedCornerShape(18.dp))
                                .combinedClickable(onClick = { onClick(video) }, onLongClick = { onLongClick(video) })) {
                                Box(Modifier.size(side)) {
                                    QueueCover(video.pic.orEmpty(), video.preview(artworkPreview),
                                        Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp)))
                                    MusicBadge(artist, Modifier.align(Alignment.BottomStart).padding(8.dp))
                                }
                                MusicCaption(video, artist, Modifier.padding(start = 5.dp, top = 7.dp, end = 5.dp))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
        }

        if (trending != null || shelves.more.isNotEmpty()) {
            val moreArtists = artist && trending == null
            item("track-list") {
                val title = when {
                    trending != null -> R.string.music_site_trending
                    moreArtists -> R.string.music_site_more_artists
                    else -> R.string.music_site_more
                }
                MusicSectionHeader(stringResource(title), trending ?: selected, onCategory)
                if (trending != null && trending.videos.isEmpty()) MusicPartitionStatus(trending, onLoad)
            }
            items(trending?.videos ?: shelves.more) { video ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = MusicInset).padding(bottom = 10.dp)
                        .clip(RoundedCornerShape(18.dp)).background(MusicPanel)
                        .combinedClickable(onClick = { onClick(video) }, onLongClick = { onLongClick(video) })
                        .padding(start = 8.dp, top = 8.dp, bottom = 8.dp, end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    QueueCover(video.pic.orEmpty(), video.preview(artworkPreview), Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)))
                    MusicCaption(video, moreArtists, Modifier.weight(1f))
                    MusicBadge(moreArtists)
                }
            }
        }
        if (partitions.isEmpty() && rec.isEmpty()) {
            item { Text(stringResource(R.string.common_empty_content), Modifier.padding(MusicInset), color = MusicMuted) }
        }
    }
}

@Composable
private fun MusicCategoryChips(categories: List<Partition>, selected: Partition, onSelect: (String?) -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = MusicInset),
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(categories) { partition ->
            val active = partition === selected
            Text(
                partition.sort.name.orEmpty().ifBlank { partition.sort.id.orEmpty() },
                Modifier.clip(CircleShape).background(if (active) Color.White else MusicPanel)
                    .selectable(active, role = Role.Tab) { onSelect(partition.sort.id) }
                    .padding(horizontal = 16.dp, vertical = 7.dp),
                color = if (active) Color.Black else Color.White, fontSize = 14.sp,
                lineHeight = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1,
            )
        }
    }
}

private data class MusicShelves(
    val featured: List<Movie.Video>,
    val covers: List<Movie.Video>,
    val more: List<Movie.Video>,
    val size: Int,
)

private fun musicShelves(
    videos: List<Movie.Video>, feature: Boolean, listRemaining: Boolean, otherArtists: List<Partition>,
): MusicShelves {
    val entries = videos.distinctBy { it.id to it.name }
    val lead = if (!feature) 0 else when (entries.size) {
        0, 1 -> 0
        in 2..7 -> 1
        else -> 2
    }
    val featured = entries.take(lead).toMutableList()
    if (lead > 0 && otherArtists.isNotEmpty()) {
        val seen = entries.mapTo(mutableSetOf()) { it.name }
        for (section in otherArtists) section.videos.firstOrNull { seen.add(it.name) }?.let(featured::add)
    }
    val rest = entries.drop(lead)
    val covers = if (listRemaining) rest.take((rest.size - 1).coerceIn(1, 6)) else rest
    return MusicShelves(featured, covers, rest.drop(covers.size), entries.size)
}

@Composable
private fun MusicSectionHeader(title: String, partition: Partition?, onCategory: (MovieSort.SortData) -> Unit) {
    val open = if (partition == null) Modifier else Modifier.clickable { onCategory(partition.sort) }
    Row(Modifier.fillMaxWidth().then(open).heightIn(min = 48.dp).padding(horizontal = MusicInset),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        if (partition != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight,
            stringResource(R.string.player_menu_more), Modifier.size(20.dp), tint = MusicMuted)
    }
}

@Composable
private fun MusicPartitionStatus(partition: Partition, onLoad: (String) -> Unit) {
    val id = partition.sort.id
    val state = partition.state
    LaunchedEffect(id, state) {
        if (state == PartitionState.Idle && id != null) onLoad(id)
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = MusicInset),
        verticalAlignment = Alignment.CenterVertically) {
        val message = when (state) {
            PartitionState.Idle, PartitionState.Loading -> R.string.common_loading_more
            PartitionState.Error -> R.string.common_load_failed_network
            else -> R.string.common_empty_content
        }
        Text(stringResource(message), Modifier.weight(1f), color = MusicMuted, fontSize = 14.sp)
        if (state == PartitionState.Error && id != null) {
            Text(stringResource(R.string.common_retry), Modifier.clickable { onLoad(id) }.padding(12.dp), color = Color.White)
        }
    }
}

private fun Movie.Video.musicSubtitle() = actor.orEmpty().ifBlank { note.orEmpty() }.ifBlank { type.orEmpty() }

@Composable
private fun Movie.Video.preview(artwork: Painter?): Painter? =
    if (LocalCardPreviewMode.current) painterResource(categoryPlaceholder(name.hashCode())) else artwork

@Composable
private fun MusicCaption(video: Movie.Video, artist: Boolean, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(video.name.orEmpty(), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
            fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 18.sp)
        val subtitle = if (artist) listOfNotNull(video.note, video.en).firstOrNull {
            it.isNotBlank() && it != video.name && it != video.type
        }.orEmpty() else video.musicSubtitle()
        if (subtitle.isNotBlank()) Text(subtitle, color = MusicMuted, fontSize = 12.sp,
            lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun musicBadgeIcon(artist: Boolean) =
    if (artist) Icons.AutoMirrored.Filled.KeyboardArrowRight else Icons.Default.PlayArrow

@Composable
private fun MusicBadge(artist: Boolean, modifier: Modifier = Modifier) {
    Box(modifier.size(30.dp).background(Color(0x803F383A), CircleShape),
        contentAlignment = Alignment.Center) {
        Icon(musicBadgeIcon(artist), null, Modifier.size(19.dp), tint = Color.White)
    }
}
