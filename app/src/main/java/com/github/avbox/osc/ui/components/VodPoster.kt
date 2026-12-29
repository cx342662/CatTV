package com.github.avbox.osc.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.collectAsState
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
import com.github.avbox.osc.util.HomeSettings
import com.github.avbox.osc.util.KV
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

internal val LocalCardTypes = androidx.compose.runtime.compositionLocalOf<Map<Movie.Video, String>> { emptyMap() }

@Composable
internal fun cardPathFor(movie: Movie.Video, wide: Boolean = false, hero: Boolean = false): String? {
    val epoch by TmdbImages.configEpoch.collectAsState()
    val type = LocalCardTypes.current[movie] ?: movie.type
    return androidx.compose.runtime.key(movie.sourceKey, movie.id, movie.name, movie.en, movie.year, movie.skipMetadata, type, wide, hero, epoch) {
        produceState<String?>(null) {
            if (movie.sourceKey != TMDB_SOURCE_KEY) {
                value = withContext(Dispatchers.IO) { TmdbPoster.cardPath(movie, wide, hero, type) }
            }
        }.value
    }
}

@Composable
internal fun SmallPoster(movie: Movie.Video, pixels: IntSize? = null) {
    if (LocalCardPreviewMode.current) {
        LocalCardPreviewArtwork(movie.name, Modifier.fillMaxSize())
        return
    }
    val preferTmdb = if (KV.initialized) HomeSettings.smallPosters.collectAsState().value else false
    PosterThumbnail(movie, pixels, preferTmdb) {
        cardPathFor(movie)?.takeIf { it.isNotBlank() }?.let { tmdbUrlOf(it, PosterSize.THUMB) }
    }
}

// Only resolve a missing site cover after all of its thumbnail hosts have failed.
// Retain the last decoded image while a preferred replacement is loading.
@Composable
internal fun PosterThumbnail(
    movie: Movie.Video, pixels: IntSize?, preferTmdb: Boolean, resolve: @Composable () -> String?,
) = androidx.compose.runtime.key(movie.sourceKey, movie.id, movie.name, movie.pic, movie.year, movie.en) {
    val name = movie.name
    val pic = movie.pic?.trim()?.takeUnless { it.isBlank() || it.equals("null", true) }
    val sites = remember(pic) {
        if (movie.hasAnimePoster()) VodImages.animePosterUrls(pic)
        else listOfNotNull(VodImages.thumbnailUrl(pic), pic).distinct()
    }
    var failed by remember { mutableStateOf(emptySet<String>()) }
    val site = sites.firstOrNull { it !in failed }
    val tmdb = if ((preferTmdb || site == null) && movie.sourceKey != TMDB_SOURCE_KEY &&
        (movie.tag != "folder" || ((movie.year > 0 || movie.skipMetadata?.tmdb != null) &&
            com.github.avbox.osc.util.LibrarySources.privateKey(movie.sourceKey))) &&
        !name.isNullOrBlank()) resolve() else null
    val url = tmdb?.takeUnless { it.isBlank() || it in failed } ?: site
    val context = LocalPlatformContext.current
    var retained by remember { mutableStateOf(DisplayedPosters.get(name, pic)) }
    val preview = remember(context, retained) { retained?.asPainter(context) }
    if (url == null) {
        if (preview == null) PosterFallback(name)
        else androidx.compose.foundation.Image(preview, name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    } else androidx.compose.runtime.key(url) {
        val request = remember(context, pixels) {
            ImageRequest.Builder(context).data(url).apply {
                if (pixels != null) size(pixels.width.coerceAtLeast(1), pixels.height.coerceAtLeast(1))
            }.transitionFactory(Transition.Factory.NONE).build()
        }
        AsyncImage(
            model = request, contentDescription = name, modifier = Modifier.fillMaxSize(),
            placeholder = preview, error = preview, contentScale = ContentScale.Crop,
            onError = { failed = failed + url },
            onSuccess = {
                val image = it.result.image
                if (image.width in 1..2 || image.height in 1..2) {
                    failed = failed + url
                } else {
                    retained = image
                    DisplayedPosters.put(name, pic, image)
                }
            },
        )
    }
}

@Composable
internal fun CardArtwork(movie: Movie.Video, zoom: Float = 1f) {
    if (LocalCardPreviewMode.current) {
        LocalCardPreviewArtwork(movie.name, Modifier.fillMaxSize())
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = ceil(constraints.maxWidth * zoom).toInt()
        val height = ceil(constraints.maxHeight * zoom).toInt()
        val wide = width > height && width > 342
        val name = movie.name
        if (!wide && maxWidth < 200.dp) {
            SmallPoster(movie, IntSize(width, height))
            return@BoxWithConstraints
        }
        val path = cardPathFor(movie, wide)
        if (movie.hasAnimePoster() && path.isNullOrBlank()) {
            AnimePoster(movie.pic, movie.name, Modifier.fillMaxSize())
            return@BoxWithConstraints
        }
        val poster = path?.takeIf { it.isNotBlank() }
        val tier = cardPosterSize(width, wide && poster != null)
        val primary = poster?.let { tmdbUrlOf(it, tier) }
        val backup = poster?.takeIf { tier == PosterSize.FULL }?.let { tmdbUrlOf(it, PosterSize.LARGE) }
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
        if (cardPixels != null) VodImages.thumbnailUrl(pic)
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
    var retained by remember(name, pic, sourceKey, year) { mutableStateOf<Image?>(null) }
    val preview = remember(context, entryImage, name, pic, cardPixels, retained) {
        (retained ?: entryImage ?: if (cardPixels != null) DisplayedPosters.get(name, pic) else null)?.asPainter(context)
    }
    val baseUnderlay = preview == null && (cardPixels != null || preferLarge) &&
        !pic.isNullOrBlank() && posterUrl != pic && !highResolutionReady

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
                        if (!preferLarge || cardPixels != null) retained = state.result.image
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
