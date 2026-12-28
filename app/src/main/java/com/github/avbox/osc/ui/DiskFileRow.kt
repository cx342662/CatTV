package com.github.avbox.osc.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.DiskFileLabel
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.ui.page.isFolderCard

internal fun isDiskFileList(videos: List<Movie.Video>, folder: Boolean): Boolean =
    if (videos.any { com.github.avbox.osc.util.LibrarySources.privateKey(it.sourceKey) &&
            (!it.isFolderCard() || !it.pic.isNullOrBlank() || it.year > 0) }) false
    else videos.take(12).any { video ->
        video.tag == "file" || DiskFileLabel.isVideo(video.name) ||
            (folder && (video.isFolderCard() || video.pic.isNullOrBlank() ||
                DiskFileLabel.parse(video.name.orEmpty(), video.note).episode != null))
    }

internal fun diskFileColumns(widthDp: Int): Int = (widthDp / 380).coerceIn(1, 3)

@Composable
internal fun DiskFileRow(video: Movie.Video, onClick: () -> Unit, onLongClick: () -> Unit) {
    val name = video.name.orEmpty()
    val folder = video.isFolderCard()
    // A release name with dots and underscores is otherwise treated as one long
    // word and Android can wrap in the middle of the Chinese title.
    val wrapped = remember(name) { name.replace(".", ".\u200B").replace("_", "_\u200B") }
    val file = remember(folder, name, video.note) {
        if (folder) null else DiskFileLabel.parse(name, video.note)
    }
    val colors = MaterialTheme.colorScheme
    val ink = colors.onSurface
    val type = MaterialTheme.typography
    val number = file?.episode
    var expanded by remember(name) { mutableStateOf(false) }
    var clipped by remember(name) { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(ink.copy(alpha = .08f))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(start = 10.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier.sizeIn(minWidth = 68.dp, minHeight = 56.dp)
                .background(if (number != null) colors.primaryContainer else ink.copy(.08f), RoundedCornerShape(11.dp))
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (number != null) {
                file.season?.let {
                    Text(stringResource(R.string.poster_season, it), color = colors.onPrimaryContainer.copy(.72f),
                        style = type.labelSmall, maxLines = 1)
                }
                Text(stringResource(R.string.detail_episode_cover_number, number),
                    color = colors.onPrimaryContainer, style = type.labelLarge,
                    fontWeight = FontWeight.Bold, maxLines = 1)
            } else {
                Icon(painterResource(if (folder) R.drawable.ic_file_choose else R.drawable.player_ic_menu_video),
                    contentDescription = null, modifier = Modifier.size(25.dp), tint = ink.copy(.82f))
            }
        }
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 4.dp)) {
            Text(if (expanded) name else wrapped, style = type.bodyMedium, fontWeight = FontWeight.Medium, color = ink,
                maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
                onTextLayout = { if (!expanded) clipped = it.hasVisualOverflow })
            val note = video.note.orEmpty().trim()
            val meta = file?.metadata.orEmpty()
            val subtitle = when {
                note.isEmpty() || meta.contains(note, ignoreCase = true) -> meta
                meta.isEmpty() -> note
                else -> "$meta · $note"
            }
            if (subtitle.isNotBlank()) Text(subtitle, Modifier.padding(top = 4.dp),
                style = type.labelSmall, color = ink.copy(.72f),
                maxLines = if (expanded) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis)
        }
        if (clipped || expanded) {
            IconButton(onClick = { expanded = !expanded }) {
                Icon(painterResource(R.drawable.ic_arrow_down),
                    stringResource(if (expanded) R.string.detail_collapse else R.string.detail_expand),
                    Modifier.size(20.dp).rotate(if (expanded) 180f else 0f), tint = ink)
            }
        } else if (folder) {
            Icon(painterResource(R.drawable.ic_arrow_left), null, Modifier.padding(8.dp).size(18.dp).rotate(180f),
                tint = ink.copy(.65f))
        }
    }
}
