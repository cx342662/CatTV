package com.github.avbox.osc.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.ui.components.PosterModeSelector
import com.github.avbox.osc.ui.components.PosterSoundButton
import com.github.avbox.osc.ui.components.glassTopBarSurface
import com.github.avbox.osc.ui.components.pressScale
import com.github.avbox.osc.ui.player.PLAYER_PRESS_SCALE
import java.util.Locale

internal class DetailHeroActions(
    val onBack: () -> Unit,
    val onPlay: () -> Unit,
    val onMusic: () -> Unit,
    val onCast: () -> Unit,
    val onCollect: () -> Unit,
    val onFollow: () -> Unit,
    val onMatch: () -> Unit,
    val onShare: () -> Unit,
)

@Composable
internal fun DetailBackButton(onBack: () -> Unit, modifier: Modifier = Modifier) {
    if (!adaptive().tablet) return
    Box(
        modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onBack),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.requiredSize(40.dp).clip(CircleShape)
                .border(.8.dp, Color.White.copy(alpha = .28f), CircleShape)
                .glassTopBarSurface(CircleShape, Color.Black.copy(.44f), pressEffect = false,
                    surfaceTint = Color.Black.copy(.24f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_arrow_left), stringResource(R.string.common_back), Modifier.size(21.dp), Color.White)
        }
    }
}

@Composable
internal fun DetailHeroTopActions(onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility)
            .padding(start = 12.dp, end = 16.dp, top = 2.dp, bottom = 2.dp).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DetailBackButton(onBack)
        PosterSoundButton()
        Spacer(Modifier.weight(1f))
        PosterModeSelector()
    }
}

@Composable
internal fun resumeCaption(info: VodInfo, resumeMs: Long): String? {
    if (resumeMs <= 0) return null
    val list = info.seriesMap?.get(info.playFlag).orEmpty()
    val episode = remember(list, info.playIndex, info.reverseSort) {
        if (list.size > 1) episodeLabels(episodeNumbersFor(list), info.reverseSort).getOrNull(info.playIndex) else null
    }
    val seconds = resumeMs / 1000
    val time = if (seconds >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
        else String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
    return if (episode != null) stringResource(R.string.detail_episode_cover_number, episode) + " · " + time
        else stringResource(R.string.detail_last_played_at, time)
}

@Composable
internal fun DetailPlayControls(
    actions: DetailHeroActions,
    collected: Boolean,
    followed: Boolean,
    caption: String?,
    progress: Float?,
    ink: Color,
    split: Boolean,
    modifier: Modifier = Modifier,
) {
    var more by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val fill = progress?.takeIf { it.isFinite() && caption != null }?.coerceIn(0f, 1f) ?: 0f
    val play = @Composable { buttonModifier: Modifier ->
        val background = if (split) Color(0xFFE4F0FF) else Color.White
        Box(
            buttonModifier.pressScale(interaction, PLAYER_PRESS_SCALE)
                .clip(CircleShape).background(background.copy(alpha = when {
                    fill > 0 -> .84f
                    split -> 1f
                    else -> .96f
                }))
                .combinedClickable(
                    interactionSource = interaction, indication = null, role = Role.Button,
                    onClick = actions.onPlay, onLongClickLabel = stringResource(R.string.player_menu_more),
                    onLongClick = { more = true },
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (fill > 0f) {
                Box(Modifier.matchParentSize()) {
                    Spacer(Modifier.fillMaxHeight().fillMaxWidth(fill).background(Color.White.copy(.86f)))
                }
            }
            if (split) {
                Column(
                    Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Icon(painterResource(R.drawable.player_ic_play), null, Modifier.size(20.dp), Color.Black)
                        Text(stringResource(if (caption == null) R.string.common_play else R.string.tablet_resume),
                            color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 15.sp, lineHeight = 19.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (caption != null) Text(caption, color = Color(0xFF253344), fontSize = 11.sp, lineHeight = 14.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            } else Row(
                Modifier.padding(horizontal = 16.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(painterResource(R.drawable.player_ic_play), null, Modifier.size(20.dp), Color.Black)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        stringResource(if (caption == null) R.string.common_play else R.string.tablet_resume),
                        color = Color.Black, fontFamily = FontFamily.SansSerif, fontSize = 14.sp,
                        lineHeight = 18.sp, fontWeight = FontWeight.Medium, maxLines = 1,
                    )
                    if (caption != null) {
                        Text(
                            caption, fontSize = 10.sp, lineHeight = 14.sp, letterSpacing = 0.sp,
                            fontWeight = FontWeight.Normal, color = Color.Black.copy(.8f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.common_cast)) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_detail_cast), null) },
                    onClick = { more = false; actions.onCast() },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.detail_share)) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_detail_share), null) },
                    onClick = { more = false; actions.onShare() },
                )
            }
        }
    }
    if (split) {
        Row(modifier.heightIn(min = 48.dp).height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
            play(Modifier.width(154.dp).fillMaxHeight())
            DetailActionRow(ink, collected, followed, actions,
                Modifier.width(194.dp).fillMaxHeight().background(ink.copy(alpha = .14f), CircleShape),
                fillCapsule = true)
        }
    } else {
        Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
            play(Modifier.fillMaxWidth().heightIn(min = 46.dp))
            DetailActionRow(ink, collected, followed, actions, Modifier.fillMaxWidth(.9f))
        }
    }
}

@Composable
internal fun DetailActionRow(
    ink: Color,
    collected: Boolean,
    followed: Boolean,
    actions: DetailHeroActions,
    modifier: Modifier = Modifier,
    fillCapsule: Boolean = false,
) {
    Row(modifier, horizontalArrangement = Arrangement.SpaceAround) {
        val target = if (fillCapsule) Modifier.weight(1f).fillMaxHeight() else Modifier
        DetailShortcut(R.drawable.ic_home_search, R.string.tablet_match_search, ink, actions.onMatch, target)
        DetailShortcut(R.drawable.ic_detail_music_player, R.string.detail_short_music, ink, actions.onMusic, target)
        DetailShortcut(
            if (collected) R.drawable.ic_tab_collect_filled else R.drawable.ic_tab_collect,
            if (collected) R.string.detail_uncollect else R.string.detail_collect,
            if (collected) Color(0xFFFFB648) else ink, actions.onCollect, target,
        )
        DetailShortcut(
            R.drawable.ic_tab_following, R.string.tab_following,
            if (followed) Color(0xFFFFB648) else ink, actions.onFollow, target,
        )
    }
}

@Composable
private fun DetailShortcut(icon: Int, label: Int, tint: Color, onClick: () -> Unit, modifier: Modifier) {
    IconButton(onClick, modifier) {
        Icon(painterResource(icon), stringResource(label), tint = tint, modifier = Modifier.size(20.dp))
    }
}
