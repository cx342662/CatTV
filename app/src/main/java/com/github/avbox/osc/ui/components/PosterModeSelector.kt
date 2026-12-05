package com.github.avbox.osc.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.avbox.osc.R
import com.github.avbox.osc.util.HeroPosterSettings

@Composable
internal fun PosterModeSelector() {
    val video by HeroPosterSettings.enabled.collectAsState()
    Row(Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)).padding(3.dp),
        verticalAlignment = Alignment.CenterVertically) {
        listOf(false, true).forEach { mode ->
            val selected = video == mode
            Box(Modifier.heightIn(min = 30.dp).clip(CircleShape)
                .background(if (selected) Color.White else Color.Transparent)
                .clickable { HeroPosterSettings.setEnabled(mode) }
                .padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(if (mode) R.string.poster_mode_video else R.string.poster_mode_image),
                    color = if (selected) Color.Black else Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
            }
        }
    }
}

@Composable
internal fun PosterSoundButton() {
    val video by HeroPosterSettings.enabled.collectAsState()
    val muted by HeroPosterSettings.muted.collectAsState()
    if (video) IconButton(onClick = HeroPosterSettings::toggleMuted,
        modifier = Modifier.size(48.dp)) {
        Box(Modifier.size(30.dp).background(Color.Black.copy(alpha = 0.45f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(painterResource(if (muted) R.drawable.ic_poster_muted else R.drawable.player_ic_volume),
                stringResource(if (muted) R.string.poster_unmute else R.string.poster_mute), tint = Color.White,
                modifier = Modifier.size(18.dp))
        }
    }
}
