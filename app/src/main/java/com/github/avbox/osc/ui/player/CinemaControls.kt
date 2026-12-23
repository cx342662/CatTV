package com.github.avbox.osc.ui.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.avbox.osc.R
import com.github.avbox.osc.player.state.PlayerActions
import com.github.avbox.osc.player.state.PlayerUiState
import com.github.avbox.osc.ui.DetailActivity

@Composable
internal fun cinemaPlayerLayout(state: PlayerUiState): Boolean = !state.previewMode && LocalContext.current is DetailActivity

@Composable
internal fun playerControlScale(): Float {
    val layout = com.github.avbox.osc.ui.adaptive()
    return if (layout.tablet) minOf(layout.width / 1000f, layout.height / 660f).coerceIn(1f, 1.18f) else 1f
}

@Composable
internal fun CinemaButton(icon: Int, description: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.size(48.dp * playerControlScale()).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), description, Modifier.size(21.dp * playerControlScale()), tint = Color.White)
    }
}

internal enum class CinemaAction(val label: Int, val icon: Int) {
    Cast(R.string.common_cast, R.drawable.cinema_cast),
    Pip(R.string.player_picture_in_picture, R.drawable.cinema_pip),
    Danmu(R.string.player_menu_danmu, R.drawable.cinema_danmu),
    Subtitle(R.string.player_menu_subtitle, R.drawable.cinema_subtitle),
    Audio(R.string.player_menu_audio_track, R.drawable.cinema_music),
    Video(R.string.player_menu_video_track, R.drawable.cinema_film),
    Speed(R.string.player_params_speed, 0),
    Timer(R.string.detail_stop_timer, R.drawable.cinema_timer),
    Episodes(R.string.detail_episodes, R.drawable.cinema_list),
    More(R.string.player_menu_more, R.drawable.cinema_settings)
}

internal fun cinemaRows(raw: String): List<List<CinemaAction>> {
    val rows = raw.split('|').map { line ->
        line.split(',').mapNotNull { key -> CinemaAction.entries.find { it.name == key } }
    }
    val all = rows.flatten()
    return if (rows.size == 3 && all.size == CinemaAction.entries.size && all.toSet().size == all.size) rows
        else listOf(CinemaAction.entries.take(6), CinemaAction.entries.drop(6), emptyList())
}

@Composable
internal fun CinemaTopActions(actions: PlayerActions, onPip: (() -> Unit)?, danmuEnabled: Boolean = true,
    state: PlayerUiState? = null, layout: String = "") {
    CinemaActions(cinemaRows(layout)[0], actions, onPip, state, true)
}

@Composable
internal fun CinemaBottomActions(state: PlayerUiState, actions: PlayerActions,
    onPip: (() -> Unit)? = null, layout: String = "") {
    CinemaActions(cinemaRows(layout)[1], actions, onPip, state, false)
}

@Composable
private fun CinemaActions(items: List<CinemaAction>, actions: PlayerActions, pip: (() -> Unit)?,
    state: PlayerUiState?, top: Boolean) {
    val host = LocalContext.current as? DetailActivity
    val screen = LocalConfiguration.current
    val fraction = if (!top) .48f else if (screen.screenWidthDp < screen.screenHeightDp) .91f else .55f
    Row(Modifier.widthIn(max = screen.screenWidthDp.dp * fraction).horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (item in items) {
            val label = stringResource(item.label)
            val click: () -> Unit = when (item) {
                CinemaAction.Cast -> actions::onCastClicked
                CinemaAction.Pip -> { -> pip?.invoke() }
                CinemaAction.Danmu -> actions::onDanmuSettingClicked
                CinemaAction.Subtitle -> actions::onSubtitleClicked
                CinemaAction.Audio -> actions::onAudioTrackClicked
                CinemaAction.Video -> actions::onVideoTrackClicked
                CinemaAction.Speed -> actions::onSpeedClicked
                CinemaAction.Timer -> { -> host?.showPlaybackStopTimer() }
                CinemaAction.Episodes -> actions::onEpisodeClicked
                CinemaAction.More -> actions::onParamsClicked
            }
            val size = 48.dp * playerControlScale()
            when {
                item == CinemaAction.Speed -> Box(Modifier.height(size).widthIn(min = size).clickable(onClick = click),
                    contentAlignment = Alignment.Center) {
                    Text("${state?.playbackSpeed ?: 1f}x", color = Color.White, fontSize = 16.sp * playerControlScale(), maxLines = 1)
                }
                item == CinemaAction.Danmu -> Box(Modifier.size(size).clickable(onClick = click), contentAlignment = Alignment.Center) {
                    Icon(painterResource(item.icon), label, Modifier.size(19.dp * playerControlScale()), tint = Color.White)
                }
                item == CinemaAction.Episodes && com.github.avbox.osc.ui.adaptive().split ->
                    Text(label, color = Color.White, fontSize = 16.sp,
                        modifier = Modifier.clickable(onClick = click).padding(horizontal = 12.dp, vertical = 14.dp))
                else -> CinemaButton(item.icon, label, click)
            }
        }
    }
}
