package com.github.avbox.osc.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import coil3.Image
import coil3.compose.asPainter
import com.github.avbox.osc.player.VideoOrientation
import com.github.avbox.osc.player.state.OpeningStyle
import com.github.avbox.osc.player.state.PlaybackSettingsConfig
import com.github.avbox.osc.player.state.PlayerUiState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal class DiscLaunch(
    val image: Image,
    val source: Rect,
    val previousSignal: Int,
    val durationMs: Int,
    val topAligned: Boolean,
    val expectLandscape: Boolean,
    val clickedAtMs: Long = android.os.SystemClock.elapsedRealtime(),
)

internal fun DetailEntryPreview.discLaunch(
    settings: PlaybackSettingsConfig, signal: Int, tablet: Boolean, landscape: Boolean, phone: Boolean,
): DiscLaunch? {
    if (settings.posterTransition != OpeningStyle.Disc.id) return null
    val plan = DetailPlaybackPolicy.plan(DetailPlaybackEntry.PlayCapsule,
        playFullscreen = settings.detailPlayFullscreen, tablet = tablet)
    if (!plan.enterFullScreen) return null
    val poster = image ?: return null
    val bounds = artworkBounds?.takeUnless { it.isEmpty } ?: return null
    val mode = VideoOrientation.entryMode(phone, settings.followDeviceFullscreen, settings.shortDramaMode)
    return DiscLaunch(poster, bounds, signal, settings.posterTransitionMs, !tablet && !landscape,
        mode != VideoOrientation.Mode.Video)
}

@Composable
internal fun discInterrupted(state: PlayerUiState?): Boolean {
    var previous by remember { mutableStateOf(state?.takeUnless { it.canShowOpening }?.playState) }
    if (previous != null && (state?.playState != previous || state?.canShowOpening == true)) {
        SideEffect { previous = null }
    }
    return state != null && !state.canShowOpening && (state.playState != previous || state.overlayPanelOpen)
}

@Composable
internal fun DetailDiscOverlay(
    launch: DiscLaunch, signal: Int, visible: Boolean, settled: Boolean, state: PlayerUiState?,
    onPlay: () -> Boolean, onFinished: () -> Unit,
) {
    val gathering = signal == launch.previousSignal
    val interrupted = discInterrupted(state)
    if (!visible || (!gathering && (signal != launch.previousSignal + 1 || interrupted))) {
        LaunchedEffect(launch) { onFinished() }
        return
    }
    BackHandler(enabled = gathering, onBack = onFinished)
    val context = LocalContext.current
    val poster = remember(launch, context) { launch.image.asPainter(context) }
    DiscEntrance(
        durationMs = launch.durationMs,
        settled = settled,
        ready = state?.readyForOpening == true,
        onPlay = onPlay,
        onFinished = onFinished,
    ) { progress, spin ->
        Box(Modifier.fillMaxSize().discMotion(progress, launch.source, poster, spin, launch.topAligned))
    }
}

@Composable
internal fun DiscEntrance(
    durationMs: Int, settled: Boolean, ready: Boolean, onPlay: () -> Boolean, onFinished: () -> Unit,
    content: @Composable (progress: () -> Float, spin: () -> Float) -> Unit,
) {
    val progress = remember { Animatable(0f) }
    val spin = remember { Animatable(0f) }
    val reveal by rememberUpdatedState(settled && ready)
    val play by rememberUpdatedState(onPlay)
    val finish by rememberUpdatedState(onFinished)
    LaunchedEffect(Unit) {
        if (coroutineContext[MotionDurationScale]?.scaleFactor == 0f || durationMs <= 0) {
            play()
            finish()
            return@LaunchedEffect
        }
        val gatherMs = (durationMs * DiscHandoff).toInt()
        progress.animateTo(DiscHandoff, tween(gatherMs, easing = LinearEasing))
        withFrameNanos { }
        if (play()) {
            val rotation = launch { spin.animateTo(700f, tween(4000, easing = LinearEasing)) }
            withTimeoutOrNull(1500L) { snapshotFlow { reveal }.first { it } }
            progress.animateTo(1f, tween(durationMs - gatherMs, easing = LinearEasing))
            rotation.cancel()
        }
        finish()
    }
    content({ progress.value }, { spin.value })
}
