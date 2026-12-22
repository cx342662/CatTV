package com.github.avbox.osc.ui.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.avbox.osc.R
import com.github.avbox.osc.player.SkipLookup
import com.github.avbox.osc.player.SkipPlan
import com.github.avbox.osc.player.SkipSegment
import com.github.avbox.osc.player.SkipSegmentKind
import com.github.avbox.osc.player.SkipSegmentPolicy
import com.github.avbox.osc.player.core.PlayState
import com.github.avbox.osc.player.state.PlayerUiState
import com.github.avbox.osc.util.SmartSkipSettings
import kotlinx.coroutines.delay

@Composable
internal fun PlayerSkipOverlay(
    state: PlayerUiState,
    settings: SmartSkipSettings.Config,
    compact: Boolean,
    visible: Boolean,
    matchKey: Any,
    prepare: suspend () -> SkipPlan,
    seek: (SkipSegment) -> Boolean,
    modifier: Modifier = Modifier,
    undo: ((Long) -> Boolean)? = null,
) {
    val plan = key(matchKey) {
        produceState<SkipPlan?>(null) { value = prepare() }
    }.value
    val duration = state.duration
    if (duration <= 0) return
    val lookup = if (plan == null) SkipLookup.Loading else key(plan, duration) {
        produceState<SkipLookup>(SkipLookup.Loading) {
            value = plan.lookup(duration.toLong()) { value = it }
        }
    }.value
    val filtered = remember(lookup, settings.intro, settings.outro) {
        val result = lookup
        if (result !is SkipLookup.Found) result else {
            val enabled = result.segments.filter {
                if (it.kind == SkipSegmentKind.INTRO) settings.intro else settings.outro
            }
            if (enabled.isEmpty()) SkipLookup.DisabledSegments else SkipLookup.Found(enabled)
        }
    }
    DisposableEffect(state, filtered, duration) {
        state.updateSkipLookup(filtered, duration)
        onDispose { state.updateSkipLookup(null, 0) }
    }
    var dismissed by remember { mutableStateOf(emptySet<SkipSegment>()) }
    var notice by remember { mutableStateOf<Pair<SkipSegmentKind, Long>?>(null) }
    LaunchedEffect(notice) {
        if (notice != null) {
            delay(if (undo == null) 1800 else 5000)
            notice = null
        }
    }
    if (!visible || !state.playState.isInPlaybackState || state.dragging) return
    val segments = (filtered as? SkipLookup.Found)?.segments.orEmpty()
    val active = SkipSegmentPolicy.active(segments, state.position.toLong())?.takeUnless { candidate ->
        dismissed.any { it.kind == candidate.kind && candidate.startMs < it.endMs && it.startMs < candidate.endMs }
    }
    val automatic = when (active?.kind) {
        SkipSegmentKind.INTRO -> settings.autoIntro
        SkipSegmentKind.OUTRO -> settings.autoOutro
        null -> false
    }
    if (active != null && automatic && state.playState == PlayState.PLAYING) {
        LaunchedEffect(active, state.position) {
            val previous = state.position.toLong()
            if (seek(active)) {
                dismissed = dismissed + active
                if (settings.prompts) notice = active.kind to previous
            }
        }
    }
    if (!settings.prompts || state.locked || state.overlayPanelOpen) return
    val inset = modifier.padding(end = if (compact) 8.dp else 24.dp, bottom = if (compact) 48.dp else 110.dp)
    val feedback = notice
    if (feedback != null) {
        Row(inset.background(Color.Black.copy(alpha = .7f), CircleShape).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(if (feedback.first == SkipSegmentKind.INTRO) R.string.skip_auto_intro_done else R.string.skip_auto_outro_done),
                Modifier.padding(vertical = 9.dp), color = Color.White, fontSize = if (compact) 13.sp else 16.sp,
            )
            if (undo != null) Text(stringResource(R.string.skip_undo),
                Modifier.clickable { if (undo(feedback.second)) notice = null }.padding(12.dp),
                color = Color(0xFFFFD788), fontSize = if (compact) 13.sp else 16.sp, fontWeight = FontWeight.Bold)
        }
    } else if (active != null && !automatic) {
        SkipAction(
            active, state.position, compact, inset,
            onSkip = { if (seek(active)) dismissed = dismissed + active },
            onDismiss = { dismissed = dismissed + active },
        )
    }
}

@Composable
private fun SkipAction(
    segment: SkipSegment,
    position: Int,
    compact: Boolean,
    modifier: Modifier,
    onSkip: () -> Unit,
    onDismiss: () -> Unit,
) {
    val progress = (position - segment.startMs).toFloat() / (segment.endMs - segment.startMs)
    val fill by animateFloatAsState(progress.coerceIn(0f, 1f), tween(220), label = "skipProgress")
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Surface(onClick = onSkip, shape = CircleShape, color = Color.Black.copy(alpha = .58f)) {
            Box(
                Modifier.drawBehind {
                    drawRect(Color.White.copy(alpha = .24f), size = size.copy(width = size.width * fill))
                }.padding(horizontal = if (compact) 14.dp else 24.dp, vertical = if (compact) 8.dp else 13.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(if (segment.kind == SkipSegmentKind.INTRO) R.string.player_skip_intro else R.string.player_skip_outro),
                    color = Color.White, fontSize = if (compact) 13.sp else 16.sp,
                    lineHeight = if (compact) 18.sp else 22.sp, fontWeight = FontWeight.SemiBold,
                )
            }
        }
        IconButton(onClick = onDismiss) {
            Box(Modifier.size(if (compact) 26.dp else 32.dp).background(Color.Black.copy(alpha = .58f), CircleShape),
                contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.player_ic_close), stringResource(R.string.player_skip_dismiss),
                    Modifier.size(18.dp), tint = Color.White)
            }
        }
    }
}
