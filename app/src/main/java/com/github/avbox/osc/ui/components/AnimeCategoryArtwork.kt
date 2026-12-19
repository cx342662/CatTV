package com.github.avbox.osc.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import coil3.Image
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.github.avbox.osc.util.HomeSettings
import com.github.avbox.osc.util.VodImages
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal val LocalAnimeArtwork = compositionLocalOf<Map<String, Image>> { emptyMap() }

private const val COVER_COUNT = 5

// Workers run on the caller's main dispatcher. Failed covers release their slot to the next title.
internal suspend fun <T : Any> loadAnimeCovers(
    candidates: List<List<String>>,
    decode: suspend (String) -> T?,
    publish: (Map<String, T>) -> Unit,
) = coroutineScope {
    val queue = candidates.withIndex().iterator()
    val ready = sortedMapOf<Int, Pair<String, T>>()
    repeat(minOf(COVER_COUNT, candidates.size)) {
        launch {
            while (queue.hasNext()) {
                val (index, urls) = queue.next()
                for (url in urls) {
                    val image = decode(url) ?: continue
                    ready[index] = url to image
                    publish(ready.values.toMap())
                    return@launch
                }
            }
        }
    }
}

@Composable
internal fun rememberAnimeArtwork(pictures: List<String>): Map<String, Image> {
    val context = LocalContext.current
    var cached by remember { mutableStateOf(emptyMap<String, Image>()) }
    var current by remember { mutableStateOf(emptyMap<String, Image>()) }
    val candidates = remember(pictures) {
        pictures.map(VodImages::animePosterUrls).filter { it.isNotEmpty() }.distinctBy { it.first() }.take(20)
    }
    LaunchedEffect(context) {
        val loader = SingletonImageLoader.get(context)
        loadAnimeCovers(HomeSettings.cachedAnimeCovers().map { listOf(it) }, { url ->
            val request = ImageRequest.Builder(context).data(url).size(240, 360)
                .networkCachePolicy(CachePolicy.DISABLED).build()
            (loader.execute(request) as? SuccessResult)?.image
        }) { cached = it }
    }
    LaunchedEffect(context, candidates) {
        if (candidates.isEmpty()) return@LaunchedEffect
        val loader = SingletonImageLoader.get(context)
        loadAnimeCovers(candidates, { url ->
            withTimeoutOrNull(4000) {
                val request = ImageRequest.Builder(context).data(url).size(240, 360).build()
                (loader.execute(request) as? SuccessResult)?.image
            }
        }) { current = it }
        HomeSettings.saveAnimeCovers(current.keys.toList())
    }
    return current.ifEmpty { cached }
}
