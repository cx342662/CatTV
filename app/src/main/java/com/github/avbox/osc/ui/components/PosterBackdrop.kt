package com.github.avbox.osc.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ColorFilter
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import coil3.request.transitionFactory
import coil3.transition.Transition
import coil3.Image
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter

private const val BackdropScale = 1.3f

private val BackdropBlurRadius = 40.dp

private val BackdropScrimAlphas = listOf(0.22f, 0.48f, 0.80f)

@Composable
internal fun PosterBackdrop(
    pic: String?,
    modifier: Modifier = Modifier,
    surfaceOpacity: Float = 1f,
    onImage: ((Image) -> Unit)? = null,
) {
    var retainedPainter by remember { mutableStateOf<androidx.compose.ui.graphics.painter.Painter?>(null) }
    Box(modifier = modifier.fillMaxSize()) {
        if (!pic.isNullOrEmpty()) {
            AsyncImage(
                model = pic,
                contentDescription = null,
                placeholder = retainedPainter,
                error = retainedPainter,
                contentScale = ContentScale.Crop,
                onSuccess = { state ->
                    retainedPainter = state.painter; onImage?.invoke(state.result.image)
                },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = BackdropScale
                        scaleY = BackdropScale
                    }
                    .blur(BackdropBlurRadius),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = BackdropScrimAlphas.map {
                            MaterialTheme.colorScheme.surface.copy(alpha = it * surfaceOpacity)
                        },
                    ),
                ),
        )
    }
}

@Composable
internal fun AmbientPoster(
    pic: String?,
    modifier: Modifier = Modifier,
    home: Boolean = false,
    fallback: String? = null,
    whiteText: Boolean = com.github.avbox.osc.util.HomeSettings.whiteText.collectAsState().value,
    onImage: ((Image) -> Unit)? = null,
) {
    val context = LocalPlatformContext.current
    val tint = if (whiteText) Color.Black else Color.White
    val filter = remember(whiteText) {
        val transform = ColorMatrix()
        transform.setToSaturation(if (whiteText) 1.4f else 1.45f)
        for (channel in 0..2) {
            if (whiteText) transform[channel, 4] = -46f
            else for (input in 0..2) transform[channel, input] *= .58f
        }
        ColorFilter.colorMatrix(transform)
    }
    var failed by remember(pic, fallback) { mutableStateOf(false) }
    val source = if (failed && !fallback.isNullOrBlank()) fallback else pic
    val request = remember(context, source) {
        ImageRequest.Builder(context).data(source).size(320)
            .transitionFactory(Transition.Factory.NONE).build()
    }
    val loader = rememberAsyncImagePainter(model = request, contentScale = ContentScale.Crop)
    val state by loader.state.collectAsState()
    var ready by remember { mutableStateOf<androidx.compose.ui.graphics.painter.Painter?>(null) }
    LaunchedEffect(state, request) {
        val error = state as? AsyncImagePainter.State.Error
        if (error != null && error.result.request.data == source) failed = true
        val loaded = state as? AsyncImagePainter.State.Success ?: return@LaunchedEffect
        ready = loaded.painter
        onImage?.invoke(loaded.result.image)
    }
    // Home-backed pages already paint the current surface. Crossfade only between loaded posters.
    if (home && ready == null) return
    Box(modifier.fillMaxSize().clipToBounds().background(if (whiteText) Color(0xFF202126) else Color(0xFFE3E1DD))) {
        Crossfade(
            targetState = ready,
            animationSpec = tween(700),
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = 1.4f
                scaleY = 1.28f
            }.blur(36.dp),
            label = "ambientPoster",
        ) { painter ->
            if (painter != null) androidx.compose.foundation.Image(
                painter = painter,
                colorFilter = filter,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(Modifier.fillMaxSize().background(tint.copy(
            alpha = if (!whiteText) .52f else if (home) .34f else .28f,
        )))
    }
}
