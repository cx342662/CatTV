package com.github.avbox.osc.ui.music

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import coil3.size.Precision
import coil3.size.Scale

private val kuwoPhoto = Regex(
    """(https?://(?:[a-z0-9-]+\.)+kuwo\.cn/star/(?:starheads|albumcover)/)(120|150|180|200|240|300)/([^/?#@|]+)""",
    RegexOption.IGNORE_CASE,
)
private val qqPhoto = Regex(
    """(https?://y\.gtimg\.cn/music/photo_new/T00[12]R)(\d{2,3})x\2(M000[a-z0-9]+\.jpg)""",
    RegexOption.IGNORE_CASE,
)

internal fun musicCoverCandidates(url: String, fallback: String): List<String> = buildList {
    for (original in listOf(url, fallback)) {
        if (original.isBlank() || original in this) continue
        val kuwo = kuwoPhoto.matchEntire(original)
        val qq = qqPhoto.matchEntire(original)
        val larger = when {
            kuwo != null -> {
                val (path, size, file) = kuwo.destructured
                path + "500/" + file.replace("_$size.", "_500.")
            }
            qq != null && qq.groupValues[2].toInt() < 500 -> qq.groupValues[1] + "500x500" + qq.groupValues[3]
            else -> null
        }
        if (larger != null && larger !in this) add(larger)
        add(original)
    }
}

internal data class MusicCover(val painter: Painter, val width: Int, val height: Int, val image: coil3.Image? = null) {
    // Portrait photos tend to have faces near the top. Keep landscape artwork centered.
    val cropAlignment: Alignment get() = if (height > width) BiasAlignment(0f, -.76f) else Alignment.Center
}

@Composable
internal fun rememberMusicCover(
    url: String, preview: Painter?, fallback: String = "", maxPixels: Int = 640,
): MusicCover? {
    if (preview != null) {
        val size = preview.intrinsicSize
        return MusicCover(preview, size.width.toInt(), size.height.toInt())
    }
    val candidates = remember(url, fallback) { musicCoverCandidates(url, fallback) }
    var index by remember(candidates) { mutableIntStateOf(0) }
    val address = candidates.getOrNull(index) ?: return null
    val context = LocalContext.current
    val request = remember(context, address, maxPixels) {
        ImageRequest.Builder(context).data(address).size(maxPixels, maxPixels)
            .precision(Precision.INEXACT).scale(Scale.FIT)
            .memoryCacheKeyExtra("music-size", maxPixels.toString()).build()
    }
    return key(request) {
        val painter = rememberAsyncImagePainter(
            model = request, filterQuality = FilterQuality.High, contentScale = ContentScale.Fit,
        )
        val state by painter.state.collectAsState()
        if (state is AsyncImagePainter.State.Error) LaunchedEffect(request) { index++ }
        val image = (state as? AsyncImagePainter.State.Success)?.result?.image
        image?.let { MusicCover(painter, it.width, it.height, it) }
    }
}
