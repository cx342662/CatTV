package com.github.avbox.osc.ui.player

import androidx.compose.foundation.clickable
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

@Composable
internal fun CinemaTopActions(actions: PlayerActions, onPip: (() -> Unit)?, danmuEnabled: Boolean = true) {
    val danmuDescription = stringResource(R.string.player_menu_danmu)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        CinemaButton(R.drawable.cinema_cast, stringResource(R.string.common_cast), actions::onCastClicked)
        CinemaButton(R.drawable.cinema_pip, stringResource(R.string.player_picture_in_picture), { onPip?.invoke() })
        Box(Modifier.size(48.dp * playerControlScale()).clickable(onClick = actions::onDanmuSettingClicked), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.cinema_danmu), danmuDescription, Modifier.size(23.dp * playerControlScale()), tint = Color.White)
        }
        CinemaButton(R.drawable.cinema_subtitle, stringResource(R.string.player_menu_subtitle), actions::onSubtitleClicked)
        CinemaButton(R.drawable.cinema_music, stringResource(R.string.player_menu_audio_track), actions::onAudioTrackClicked)
        CinemaButton(R.drawable.cinema_film, stringResource(R.string.player_menu_video_track), actions::onVideoTrackClicked)
    }
}

@Composable
internal fun CinemaBottomActions(state: PlayerUiState, actions: PlayerActions) {
    val host = LocalContext.current as? DetailActivity
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val size = 48.dp * playerControlScale()
        Box(Modifier.height(size).widthIn(min = size).clickable(onClick = actions::onSpeedClicked), contentAlignment = Alignment.Center) {
            Text("${state.playbackSpeed}x", color = Color.White, fontSize = 16.sp * playerControlScale(), maxLines = 1)
        }
        CinemaButton(R.drawable.cinema_timer, stringResource(R.string.detail_stop_timer), { host?.showPlaybackStopTimer() })
        if (com.github.avbox.osc.ui.adaptive().split) {
            Text(stringResource(R.string.detail_episodes), color = Color.White, fontSize = 16.sp,
                modifier = Modifier.clickable(onClick = actions::onEpisodeClicked).padding(horizontal = 12.dp, vertical = 14.dp))
        } else {
            CinemaButton(R.drawable.cinema_list, stringResource(R.string.detail_episodes), actions::onEpisodeClicked)
        }
        CinemaButton(R.drawable.cinema_settings, stringResource(R.string.player_menu_more), actions::onParamsClicked)
    }
}
