package com.github.avbox.osc.ui.player

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.avbox.osc.R
import com.github.avbox.osc.player.state.PlayerActions
import com.github.avbox.osc.player.state.PlayerUiState
import com.github.avbox.osc.ui.DetailActivity
import com.github.avbox.osc.util.DanmuSettingsState

@Composable
internal fun cinemaPlayerLayout(state: PlayerUiState): Boolean = !state.previewMode && LocalContext.current is DetailActivity

@Composable
internal fun CinemaButton(icon: Int, description: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.size(48.dp).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), description, Modifier.size(21.dp), tint = Color.White)
    }
}

@Composable
internal fun CinemaTopActions(actions: PlayerActions, onPip: (() -> Unit)?, danmuEnabled: Boolean = true) {
    val danmuDescription = stringResource(R.string.player_menu_danmu)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        CinemaButton(R.drawable.cinema_cast, stringResource(R.string.common_cast), actions::onCastClicked)
        CinemaButton(R.drawable.cinema_pip, stringResource(R.string.player_picture_in_picture), { onPip?.invoke() })
        Box(Modifier.size(48.dp).semantics { contentDescription = danmuDescription }.clickable(onClick = actions::onDanmuSettingClicked), contentAlignment = Alignment.Center) {
            Text("弹", color = Color.White, fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                modifier = Modifier.size(23.dp).border(1.8.dp, Color.White, CircleShape).wrapContentSize(Alignment.Center))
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
        Box(Modifier.size(48.dp).clickable(onClick = actions::onSpeedClicked), contentAlignment = Alignment.Center) {
            Text(String.format(java.util.Locale.ROOT, "%.1fx", state.speedOld), color = Color.White, fontSize = 16.sp)
        }
        CinemaButton(R.drawable.cinema_timer, stringResource(R.string.detail_stop_timer), { host?.showPlaybackStopTimer() })
        CinemaButton(R.drawable.cinema_list, stringResource(R.string.detail_episodes), actions::onEpisodeClicked)
        CinemaButton(R.drawable.cinema_settings, stringResource(R.string.player_menu_more), actions::onParamsClicked)
    }
}
