package com.github.avbox.osc.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.avbox.osc.R
import com.github.avbox.osc.player.core.PlayState
import com.github.avbox.osc.ui.components.SettingsOptionMenuRow
import com.github.avbox.osc.ui.components.SettingsSwitchRow
import com.github.avbox.osc.util.AgeCert
import com.github.avbox.osc.util.KV
import kotlinx.coroutines.delay

internal object PlaybackRatings {
    var enabled by mutableStateOf(KV.get("play_rating_enabled", true))
        private set
    var always by mutableStateOf(KV.get("play_rating_always", false))
        private set
    fun enable(value: Boolean) {
        if (KV.put("play_rating_enabled", value)) enabled = value
    }
    fun keep(value: Boolean) {
        if (KV.put("play_rating_always", value)) always = value
    }
}

@Composable
internal fun PlaybackRatingSettings() {
    SettingsSwitchRow("点播分级角标", PlaybackRatings.enabled, PlaybackRatings::enable,
        subtitle = "仅在点播画面右下角显示台湾样式，缺少分级时显示未分級")
    if (PlaybackRatings.enabled) {
        val choices = listOf("显示 10 秒后淡出", "常驻显示")
        val index = if (PlaybackRatings.always) 1 else 0
        SettingsOptionMenuRow("角标显示时长", choices, index, { PlaybackRatings.keep(it == 1) },
            valueText = choices[index])
    }
}

internal fun vodRating(values: Map<String,String>, ageHint: Int? = null, genres: List<String> = emptyList()): Int? {
    AgeCert.tw(values["TW"])?.let { return AgeCert.BAND_AGE.indexOf(it[0]).takeIf { i -> i >= 0 } }
    return ratingFallback(values, ageHint, genres)
}

private val marks = intArrayOf(R.drawable.tw_rating_0, R.drawable.tw_rating_6,
    R.drawable.tw_rating_12, R.drawable.tw_rating_15, R.drawable.tw_rating_18)

@Composable
internal fun PlaybackRatingOverlay(identity: Any, state: PlayState, level: Int?, controls: Boolean,
    permanent: Boolean = PlaybackRatings.always) {
    val playing = state == PlayState.PLAYING || state == PlayState.BUFFERED
    var started by remember(identity) { mutableStateOf(playing) }
    if (playing && !started) SideEffect { started = true }
    if ((!started && !playing) || !state.isInPlaybackState) return
    var expired by remember(identity, permanent, level != null) { mutableStateOf(false) }
    LaunchedEffect(identity, permanent, level != null) {
        if (!permanent) {
            delay(10000)
            expired = true
        }
    }
    val opacity by animateFloatAsState(if (expired) 0f else 1f, tween(450), label="rating")
    if (controls || opacity <= 0f) return
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment=Alignment.BottomEnd) {
        val side = (minOf(maxHeight,maxWidth)*.075f).coerceIn(22.dp,64.dp)
        val bottom = maxHeight*.06f
        val frame = Modifier.padding(end=maxWidth*.035f,bottom=bottom).size(side).alpha(opacity)
        if (level != null && level in marks.indices) {
            Image(painterResource(marks[level]), AgeCert.BAND_NAME[level], frame, contentScale=ContentScale.FillBounds)
        } else {
            Box(frame.background(Color(0xA0353740)),contentAlignment=Alignment.Center) {
                Text("未分級",color=Color.White,fontSize=(side.value*.28f).sp,maxLines=1)
            }
        }
    }
}
