package com.github.avbox.osc.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.unit.IntSize
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.api.TmdbPoster
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil3.Image
import coil3.compose.AsyncImage
import coil3.compose.asPainter
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.request.transitionFactory
import coil3.transition.Transition
import com.github.avbox.osc.bean.TMDB_SOURCE_KEY
import com.github.avbox.osc.bean.TmdbPosterCache
import com.github.avbox.osc.util.VodImages
import com.github.avbox.osc.util.TmdbImages

internal object DisplayedPosters {
    private val recent = android.util.LruCache<Pair<String, String>, java.lang.ref.WeakReference<Image>>(128)

    fun put(name: String?, pic: String?, image: Image) {
        if (!pic.isNullOrBlank()) recent.put(name.orEmpty() to pic, java.lang.ref.WeakReference(image))
    }

    fun get(name: String?, pic: String?): Image? =
        if (pic.isNullOrBlank()) null else recent.get(name.orEmpty() to pic)?.get()
}

private const val UnnamedPosterKey = "！"

internal val LocalTmdbPosterLookup = staticCompositionLocalOf<(String?, Int, String?) -> String?> {
    { _, _, _ -> null }
}

internal val LocalTmdbRatingLookup = staticCompositionLocalOf<TmdbPosterCache?> { null }

@Composable
internal fun ProvideTmdbPosterLookup(cache: TmdbPosterCache, content: @Composable () -> Unit) {
    val lookup = remember(cache) {
        { name: String?, year: Int, altName: String? -> cache.tmdbCachedPoster(name, year, altName) }
    }
    CompositionLocalProvider(LocalTmdbPosterLookup provides lookup, LocalTmdbRatingLookup provides cache, content = content)
}

internal enum class PosterSize { THUMB, LARGE, WIDE, FULL }

internal const val HERO_IMAGE_LARGE_MAX_WIDTH_PX = 800

internal const val HERO_IMAGE_WIDE_MAX_WIDTH_PX = 1400

internal data class HeroImageSizes(val poster: PosterSize, val backdrop: PosterSize)

internal fun heroPosterSize(widthPx: Int): PosterSize =
    if (widthPx <= HERO_IMAGE_LARGE_MAX_WIDTH_PX) PosterSize.LARGE else PosterSize.FULL

internal fun heroBackdropSize(widthPx: Int): PosterSize = when {
    widthPx <= HERO_IMAGE_LARGE_MAX_WIDTH_PX -> PosterSize.LARGE
    widthPx <= HERO_IMAGE_WIDE_MAX_WIDTH_PX -> PosterSize.WIDE
    else -> PosterSize.FULL
}

@Composable
internal fun rememberHeroImageSizes(): HeroImageSizes {
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val widthPx = with(density) { configuration.screenWidthDp.dp.roundToPx() }
    return remember(widthPx) {
        HeroImageSizes(heroPosterSize(widthPx), heroBackdropSize(widthPx))
    }
}

private const val POSTER_CHAR_WIDTH_RATIO = 0.46f

private val PosterPalette = intArrayOf(
    0xFFEF5350.toInt(),
    0xFFEC407A.toInt(),
    0xFFAB47BC.toInt(),
    0xFF7E57C2.toInt(),
    0xFF5C6BC0.toInt(),
    0xFF42A5F5.toInt(),
    0xFF29B6F6.toInt(),
    0xFF26C6DA.toInt(),
    0xFF26A69A.toInt(),
    0xFF66BB6A.toInt(),
    0xFF9CCC65.toInt(),
    0xFFD4E157.toInt(),
    0xFFFFEE58.toInt(),
    0xFFFFCA28.toInt(),
    0xFFFFA726.toInt(),
    0xFFFF7043.toInt(),
    0xFF8D6E63.toInt(),
    0xFFBDBDBD.toInt(),
    0xFF78909C.toInt(),
)

internal fun posterSeedColor(name: String?): Int {
    val key = posterFirstChar(name)
    return PosterPalette[(key.hashCode() and Int.MAX_VALUE) % PosterPalette.size]
}

internal fun posterFirstChar(name: String?): String {
    val text = name?.trim().orEmpty()
    if (text.isEmpty()) return UnnamedPosterKey
    return text.take(if (text[0].isHighSurrogate()) 2 else 1)
}

internal fun cardPosterSize(widthPx: Int, backdrop: Boolean): PosterSize = when {
    backdrop -> if (widthPx > 1280) PosterSize.FULL else PosterSize.WIDE
    widthPx > 780 -> PosterSize.FULL
    widthPx > 220 -> PosterSize.LARGE
    else -> PosterSize.THUMB
}

internal fun Movie.Video.hasAnimePoster() = id.orEmpty().startsWith("msearch:douban:") && !pic.isNullOrBlank()

@Composable
internal fun AnimePoster(
    pic: String?,
    name: String?,
    modifier: Modifier,
) {
    val urls = remember(pic) { VodImages.animePosterUrls(pic) }
    var attempt by remember(pic) { androidx.compose.runtime.mutableIntStateOf(0) }
    val url = urls.getOrNull(attempt)
    if (url == null) {
        Box(modifier) { PosterFallback(name) }
        return
    }
    // Also handle failed decoding and stale cached responses, which bypass HTTP retries.
    androidx.compose.runtime.key(url) {
        val next = attempt + 1
        AsyncImage(
            model = url, contentDescription = name, modifier = modifier,
            contentScale = ContentScale.Crop,
            onError = { attempt = next },
            onSuccess = { DisplayedPosters.put(name, pic, it.result.image) },
        )
    }
}

@Composable
internal fun CardArtwork(movie: Movie.Video, zoom: Float = 1f) {
    if (LocalCardPreviewMode.current) {
        LocalCardPreviewArtwork(movie.name, Modifier.fillMaxSize())
        return
    }
    if (movie.hasAnimePoster()) {
        AnimePoster(movie.pic, movie.name, Modifier.fillMaxSize())
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = ceil(constraints.maxWidth * zoom).toInt()
        val height = ceil(constraints.maxHeight * zoom).toInt()
        val wide = width > height && width > 342
        val name = movie.name
        val year = movie.year
        val alt = movie.en
        val source = movie.sourceKey
        val lookup = LocalTmdbPosterLookup.current
        val poster = if (source != TMDB_SOURCE_KEY) lookup(name,year,alt) else null
        val backdrop = androidx.compose.runtime.key(name, year, alt, source, wide, poster) {
            produceState<String?>(null) {
                if (wide && !name.isNullOrBlank() && source != TMDB_SOURCE_KEY) {
                    value = withContext(Dispatchers.IO) {
                        TmdbPoster.cachedBackdrops(name,year,alt)?.firstOrNull { it.startsWith("/") }
                    }
                }
            }.value
        }
        val tier = cardPosterSize(width, backdrop != null)
        val primary = (backdrop ?: poster)?.takeIf { it.isNotBlank() }?.let { tmdbUrlOf(it,tier) }
        val backup = poster?.takeIf { it.isNotBlank() && (backdrop != null || tier == PosterSize.FULL) }
            ?.let { tmdbUrlOf(it,PosterSize.LARGE) }
        VodPoster(name, movie.pic, Modifier.fillMaxSize(), size=tier, resolveTmdb=false,
            preferredUrl=primary, backupUrl=backup, cardPixels=IntSize(width,height))
    }
}

@Composable
internal fun VodPoster(
    name: String?,
    pic: String?,
    modifier: Modifier = Modifier,
    size: PosterSize = PosterSize.THUMB,
    year: Int = 0,
    sourceKey: String? = null,
    resolveTmdb: Boolean = true,
    tmdbCacheOnly: Boolean = false,
    altName: String? = null,
    tmdbPath: String? = null,
    fadeImage: Boolean = true,
    preferredUrl: String? = null,
    tabletHero: Boolean = false,
    imageAlignment: Alignment = Alignment.Center,
    visibleHero: Boolean = false,
    cardPixels: IntSize? = null,
    backupUrl: String? = null,
    entryImage: Image? = null,
    onFailure: (() -> Unit)? = null,
    onImage: ((Image) -> Unit)? = null,
) {
    if (LocalCardPreviewMode.current) {
        LocalCardPreviewArtwork(name, modifier)
        return
    }
    val preferLarge = size != PosterSize.THUMB
    val tmdbUrl = preferredUrl ?: if (resolveTmdb && !name.isNullOrBlank() && sourceKey != TMDB_SOURCE_KEY) {
        val path = tmdbPath ?: if (tmdbCacheOnly) LocalTmdbPosterLookup.current(name, year, altName) else null
        path?.takeIf { it.isNotEmpty() }?.let { tmdbUrlOf(it, size) }
    } else {
        null
    }
    val siteUrl = remember(pic, preferLarge, cardPixels) {
        if (cardPixels != null && preferLarge) VodImages.cardPosterUrl(pic, cardPixels.width)
        else if (preferLarge) VodImages.largePosterUrl(pic) else VodImages.thumbnailUrl(pic)
    }
    var needsCover by remember(pic, name, year, tmdbUrl) { mutableStateOf(false) }
    var extra by remember(pic, name, year, tmdbUrl) { mutableStateOf<String?>(null) }
    if (visibleHero && needsCover && extra == null && tmdbUrl == null && year in 1888..2100 &&
        !name.isNullOrBlank() && name.length <= 60 && name.none { it in "/\\\\?#@=" } &&
        pic?.startsWith("https://") == true && !pic.contains('?') && !pic.contains('@')) {
        androidx.compose.runtime.LaunchedEffect(name, year, pic) {
            kotlinx.coroutines.delay(250)
            val hit = com.github.avbox.osc.api.DoubanSuggestion("hero-$year-$name", name, pic, year = year)
            extra = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { VodImages.largePosterUrl(heroCovers.cover(hit)) }?.takeUnless { it == siteUrl || it == pic }
        }
    }
    var showFallback by remember(pic, siteUrl, tmdbUrl, extra) { mutableStateOf(false) }
    var posterUrl by remember(pic, siteUrl, tmdbUrl, extra) {
        mutableStateOf(extra ?: tmdbUrl ?: siteUrl)
    }
    var highResolutionReady by remember(posterUrl) { mutableStateOf(false) }
    val context = LocalPlatformContext.current
    val request = remember(context, posterUrl, preferLarge, fadeImage, cardPixels) {
        ImageRequest.Builder(context)
            .data(posterUrl)
            .apply {
                if (cardPixels != null) size(cardPixels.width.coerceAtLeast(1), cardPixels.height.coerceAtLeast(1))
                if (preferLarge && fadeImage) crossfade(true) else transitionFactory(Transition.Factory.NONE)
            }
            .build()
    }
    val baseRequest = remember(context, pic) {
        ImageRequest.Builder(context)
            .data(pic)
            .transitionFactory(Transition.Factory.NONE)
            .build()
    }
    val preview = remember(context, entryImage) { entryImage?.asPainter(context) }
    val baseUnderlay = preview == null && cardPixels == null && preferLarge && !pic.isNullOrEmpty() && posterUrl != pic && !showFallback && !highResolutionReady

    val scale = if (tabletHero) TabletHeroScale else ContentScale.Crop
    val alignment = if (tabletHero) androidx.compose.ui.BiasAlignment(0f, -.55f) else imageAlignment
    Box(modifier = modifier) {
        if (tabletHero) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .24f)))
        if (showFallback && preview == null) PosterFallback(name)
        if (baseUnderlay) {
            AsyncImage(
                model = baseRequest,
                alignment = alignment,
                contentDescription = null,
                contentScale = scale,
                modifier = Modifier.fillMaxSize(),
            )
        }
        AsyncImage(
            model = request,
            transform = { state ->
                when {
                    preview == null -> state
                    state is AsyncImagePainter.State.Loading -> state.copy(painter = preview)
                    state is AsyncImagePainter.State.Error -> state.copy(painter = preview)
                    else -> state
                }
            },
            alignment = alignment,
            contentDescription = name,
            contentScale = scale,
            onState = { state ->
                if (state is AsyncImagePainter.State.Error) {
                    val fallback = when {
                        posterUrl == tmdbUrl && backupUrl != null && backupUrl != tmdbUrl -> backupUrl
                        backupUrl != null && posterUrl == backupUrl && siteUrl != backupUrl -> siteUrl
                        tmdbUrl != null && posterUrl == tmdbUrl && siteUrl != tmdbUrl -> siteUrl
                        posterUrl != pic -> pic
                        else -> null
                    }
                    if (fallback != null && fallback != posterUrl) posterUrl = fallback else { showFallback = true; needsCover = true; onFailure?.invoke() }
                } else {
                    showFallback = false
                    if (state is AsyncImagePainter.State.Success) {
                        highResolutionReady = true
                        if (cardPixels != null || size == PosterSize.THUMB || sourceKey != null) {
                            DisplayedPosters.put(name, pic, state.result.image)
                        }
                        if (state.result.image.width in 1..499) needsCover = true
                        onImage?.invoke(state.result.image)
                    }
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
        if (tabletHero) Box(Modifier.fillMaxSize().background(
            androidx.compose.ui.graphics.Brush.horizontalGradient(
                0f to Color.Black.copy(alpha = .42f), .65f to Color.Transparent
            )
        ))
    }
}

private val heroCovers by lazy { com.github.avbox.osc.api.DoubanPublicRatings() }

internal val TabletHeroScale = ContentScale.Crop

internal fun tmdbUrlOf(posterPath: String, size: PosterSize): String = when (size) {
    PosterSize.THUMB -> TmdbImages.imageUrl(posterPath, false)
    PosterSize.LARGE -> TmdbImages.imageUrl(posterPath, true)
    PosterSize.WIDE -> TmdbImages.backdropUrl(posterPath)
    PosterSize.FULL -> TmdbImages.fullPosterUrl(posterPath)
}

@Composable
private fun PosterFallback(name: String?) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(posterSeedColor(name))),
        contentAlignment = Alignment.Center,
    ) {
        val charHeight = minOf(maxWidth, maxHeight) * POSTER_CHAR_WIDTH_RATIO
        val charSize = with(LocalDensity.current) { charHeight.toSp() }
        Text(
            text = posterFirstChar(name),
            style = TextStyle(
                color = Color.White,
                fontSize = charSize,
                lineHeight = charSize,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                platformStyle = PlatformTextStyle(includeFontPadding = false),
            ),
            maxLines = 1,
            modifier = Modifier.padding(2.dp),
        )
    }
}
