package com.github.avbox.osc.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import coil3.compose.AsyncImage
import coil3.compose.asPainter
import com.github.avbox.osc.R
import com.github.avbox.osc.player.core.PlayState
import com.github.avbox.osc.player.state.DEFAULT_OPENING_MS
import com.github.avbox.osc.player.state.OpeningStyle
import com.github.avbox.osc.player.state.PlayerUiState
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal val PlayerUiState.readyForOpening: Boolean
    get() = playState == PlayState.PLAYING || playState == PlayState.BUFFERED

internal val PlayerUiState.canShowOpening: Boolean
    get() = !tipErr && !overlayPanelOpen && playState != PlayState.ERROR &&
        playState != PlayState.START_ABORT && playState != PlayState.PAUSED && playState != PlayState.COMPLETED

@Composable
internal fun FilmEntrance(
    entry: DetailEntryPreview, request: Int, state: PlayerUiState, visible: Boolean, settled: Boolean,
    title: String, picture: String, style: Int, durationMs: Int = DEFAULT_OPENING_MS,
    logoPath: String? = null, episode: String = "",
) {
    if (style == OpeningStyle.Original.id || request <= 0) return
    var finished by rememberSaveable(request) { mutableStateOf(false) }
    if (finished) return
    val show by rememberUpdatedState(visible && state.canShowOpening)
    val inPlace by rememberUpdatedState(settled)
    val progress = remember(request) { Animatable(0f) }
    LaunchedEffect(request, state) {
        if (coroutineContext[MotionDurationScale]?.scaleFactor != 0f) {
            withFrameNanos { }
            val reveal = launch {
                withTimeoutOrNull(9000L) {
                    snapshotFlow { state.readyForOpening }.first { it }
                } ?: return@launch
                withTimeoutOrNull(2500L) {
                    snapshotFlow { show && inPlace }.first { it }
                } ?: return@launch
                progress.animateTo(1f, tween(durationMs, easing = LinearEasing))
            }
            val interruption = launch {
                snapshotFlow { show }.dropWhile { !it }.first { !it }
                reveal.cancel()
            }
            reveal.join()
            interruption.cancel()
        }
        finished = true
    }
    if (!show) return
    val context = LocalContext.current
    val image = remember(request, entry) { entry.image } ?: entry.image
    val logo = remember(request, entry) { entry.logoFor(logoPath)?.asPainter(context) }
    val elapsed = remember(request) { Animatable(0f) }
    LaunchedEffect(elapsed) { elapsed.animateTo(11_000f, tween(11_000, easing = LinearEasing)) }
    OpeningFrame(
        style = OpeningStyle.stored(style), title = title, episode = episode, logo = logo,
        message = state.tipMsg.ifBlank { stringResource(R.string.film_loading) },
        elapsedMs = { elapsed.value }, reveal = { progress.value },
    ) {
        if (image != null) {
            val poster = remember(image, context) { image.asPainter(context) }
            Image(poster, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else if (picture.isNotBlank()) {
            AsyncImage(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}
