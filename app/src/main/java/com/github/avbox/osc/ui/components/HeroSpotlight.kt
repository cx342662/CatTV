package com.github.avbox.osc.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.avbox.osc.R
import com.github.avbox.osc.ui.DetailRatingBadges
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.TMDB_SOURCE_KEY
import com.github.avbox.osc.util.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

private const val HERO_SPOTLIGHT_PAGES_PER_SET = 100_000

private const val HERO_SPOTLIGHT_HEIGHT_RATIO = 0.58f

internal val TabletFadeStops = arrayOf(0f to 0f, .8f to 0f, .91f to .22f, 1f to 1f)

internal val HeroSpotlightFadeStops = arrayOf(
    0.52f to 0f,
    0.60f to 0.08f,
    0.69f to 0.29f,
    0.78f to 0.60f,
    0.86f to 0.85f,
    0.93f to 0.975f,
    1f to 1f,
)

internal val AmbientFadeStops = arrayOf(
    0f to 0f,
    .38f to 0f,
    .58f to .22f,
    .78f to .65f,
    .96f to 1f,
)

private val HeroSpotlightMinHeight = 360.dp

private val HeroSpotlightMaxHeight = 560.dp

internal fun pinnedArtworkOpacity(offset: Int, height: Float): Float {
    if (height <= 0f) return 1f
    val progress = (offset / (height * .52f)).coerceIn(0f, 1f)
    return 1f - progress * progress * (3f - 2f * progress)
}

internal fun posterShift(page: Int, current: Int, fraction: Float, width: Float): Float =
    ((current - page) + fraction).coerceIn(-1f, 1f) * width * .5f

internal fun Modifier.posterParallax(pager: androidx.compose.foundation.pager.PagerState, page: Int): Modifier =
    clipToBounds().graphicsLayer {
        translationX = posterShift(page, pager.currentPage, pager.currentPageOffsetFraction, size.width)
    }

@Composable
internal fun responsiveHeroHeight(height: Int, dual: Boolean = false): Dp {
    val layout = com.github.avbox.osc.ui.adaptive()
    return if (layout.tablet) layout.hero.dp else heroSpotlightHeight(height, dual)
}

internal fun heroSpotlightHeight(screenHeightDp: Int, dual: Boolean = false): Dp =
    (screenHeightDp * (if (dual) 0.68f else HERO_SPOTLIGHT_HEIGHT_RATIO)).dp
        .coerceIn(HeroSpotlightMinHeight, HeroSpotlightMaxHeight)

@Composable
internal fun rememberHeroPager(count: Int): androidx.compose.foundation.pager.PagerState {
    return rememberPagerState(
        initialPage = count * (HERO_SPOTLIGHT_PAGES_PER_SET / 2),
        pageCount = { count * HERO_SPOTLIGHT_PAGES_PER_SET },
    )
}

// Keep the active recommendation set alive across lazy item disposal on tablets.
// A slow original can take longer than the slideshow interval. Do not cancel
// it every five seconds, but always move on if a provider never responds.
internal suspend fun awaitHeroTurn(ready: () -> Boolean) {
    kotlinx.coroutines.withTimeoutOrNull(12_000L) { snapshotFlow(ready).first { it } }
    delay(5_000L)
}

internal class HeroSession {
    val artwork = androidx.compose.runtime.mutableStateMapOf<Movie.Video, String>()
    val captions = mutableMapOf<Movie.Video, Caption>()
    class Caption {
        var ratings by mutableStateOf(emptyMap<String, Double>())
        var certs by mutableStateOf<com.github.avbox.osc.bean.TmdbDetail?>(null)
        var douban by mutableStateOf<Double?>(null)
        var overview by mutableStateOf("")
        var loaded = false
        var doubanLoaded = false
    }
}

@Composable
internal fun HeroSpotlight(
    session: HeroSession?,
    pagerState: androidx.compose.foundation.pager.PagerState,
    videos: List<Movie.Video>,
    backdropColor: Color,
    onBackdropSeed: (Int?) -> Unit,
    onPosterPic: (String, String?) -> Unit,
    onCardClick: (Movie.Video) -> Unit,
    modifier: Modifier = Modifier,
    fadeToBackdrop: Boolean = false,
    scrollOffset: () -> Int = { 0 },
    loadRatings: suspend (Movie.Video, (Map<String, Double>, com.github.avbox.osc.bean.TmdbDetail) -> Unit) -> Unit = { _, _ -> },
    cachedOverview: (Movie.Video) -> String = { "" },
    loadArtwork: suspend (Movie.Video) -> String = { "" },
    loadLogo: suspend (Movie.Video) -> String = { "" },
    loadDoubanRating: suspend (Movie.Video) -> Double? = { null },
    sitePosterOnly: Boolean = false,
) {
    if (videos.isEmpty()) return
    val events = com.github.avbox.osc.ui.page.LocalEvents.current
    val hasBulletin = events != null && events.visible.isNotEmpty()
    val count = videos.size
    val dual by com.github.avbox.osc.util.HomeSettings.dualAtmosphere.collectAsState()
    val immersive = dual && fadeToBackdrop
    val lifecycleOwner = LocalLifecycleOwner.current
    val dragging by pagerState.interactionSource.collectIsDraggedAsState()
    val completedPages = remember(videos) { androidx.compose.runtime.mutableStateMapOf<Int, Int>() }
    LaunchedEffect(lifecycleOwner, pagerState, videos, dragging, pagerState.settledPage, immersive) {
        if (count <= 1 || dragging) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val page = pagerState.settledPage
                awaitHeroTurn { completedPages[page % count] == page }
                if (!pagerState.isScrollInProgress && (!immersive || scrollOffset() == 0)) {
                    val next = (pagerState.currentPage + 1).takeIf { it < pagerState.pageCount } ?: count * (HERO_SPOTLIGHT_PAGES_PER_SET / 2)
                    pagerState.animateScrollToPage(next)
                }
            }
        }
    }
    val window = com.github.avbox.osc.ui.adaptive()
    val split = window.split
    val extension = window.heroExtension.dp
    val heroHeight = responsiveHeroHeight(LocalConfiguration.current.screenHeightDp, dual && fadeToBackdrop)
    val scope = rememberCoroutineScope()
    var pendingPic by remember { mutableStateOf<String?>(null) }
    val settledPage = pagerState.settledPage
    val settledVideo = videos[settledPage % count]
    val captions = session?.captions ?: remember(videos) { mutableMapOf<Movie.Video, HeroSession.Caption>() }
    // Keep the same effects alive as an adjacent poster becomes the current one.
    val artTitles by com.github.avbox.osc.util.HomeSettings.artTitles.collectAsState()
    val tablet = com.github.avbox.osc.ui.adaptive().tablet
    val heroSize = rememberHeroImageSizes().let { if (tablet) it.backdrop else it.poster }
    val imageWidth = if (tablet) with(androidx.compose.ui.platform.LocalDensity.current) {
        LocalConfiguration.current.screenWidthDp.dp.roundToPx().coerceIn(640, 1920)
    } else 480
    val imageHeight = if (tablet) imageWidth * 9 / 16 else 720
    val artworkCache = session?.artwork ?: remember(videos, artTitles, tablet) { androidx.compose.runtime.mutableStateMapOf<Movie.Video, String>() }
    val logoEpoch by com.github.avbox.osc.util.TmdbImages.configEpoch.collectAsState()
    val logos = remember(videos, artTitles, logoEpoch) { androidx.compose.runtime.mutableStateMapOf<Movie.Video, String>() }
    val heroArtwork = artworkCache[settledVideo].orEmpty()
    // Give the visible page the path right away. VodPoster retains the site
    // artwork while fetching the preview and full image at the display size.
    LaunchedEffect(settledVideo, artTitles, tablet) {
        if (!sitePosterOnly && (tablet || artTitles) && !artworkCache.containsKey(settledVideo)) {
            val artwork = loadArtwork(settledVideo)
            snapshotFlow { pagerState.isScrollInProgress }.first { !it }
            if (!artworkCache.containsKey(settledVideo)) artworkCache[settledVideo] = artwork
        }
    }
    LaunchedEffect(settledVideo, logos, artTitles, logoEpoch) {
        if (!sitePosterOnly && artTitles && logos[settledVideo] == null) {
            loadLogo(settledVideo).takeIf { it.isNotBlank() }?.let { logos[settledVideo] = it }
        }
    }
    val ratingSlots = remember { kotlinx.coroutines.sync.Semaphore(2) }
    val doubanSlots = remember { kotlinx.coroutines.sync.Semaphore(2) }
    if (!sitePosterOnly) for (index in heroRatingWindow(pagerState.currentPage, count)) {
        val item = videos[index]
        val entry = captions.getOrPut(item) { HeroSession.Caption() }
        androidx.compose.runtime.key(entry) {
            LaunchedEffect(entry) {
                if (!entry.loaded) {
                    ratingSlots.withPermit {
                        loadRatings(item) { ratings, certs ->
                            entry.ratings = entry.ratings + ratings
                            entry.certs = certs
                        }
                    }
                    entry.loaded = entry.certs != null
                }
            }
            LaunchedEffect(entry) {
                if (!entry.doubanLoaded && item.doubanScore == null) {
                    entry.douban = doubanSlots.withPermit { loadDoubanRating(item) }
                    entry.doubanLoaded = entry.douban != null
                }
            }
        }
    }
    val imageContext = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(settledVideo, artTitles, videos, tablet, logoEpoch) {
        if (count < 2) return@LaunchedEffect
        delay(800)
        val next = videos[(settledPage + 1) % count]
        val loader = coil3.SingletonImageLoader.get(imageContext)
        val requests = mutableListOf<coil3.request.Disposable>()
        try {
            com.github.avbox.osc.util.VodImages.largePosterUrl(next.pic)?.takeIf { it.isNotBlank() }?.let {
                val preview = com.github.avbox.osc.util.VodImages.heroPreviewUrl(it, next.pic) ?: it
                requests += loader.enqueue(coil3.request.ImageRequest.Builder(imageContext).data(preview).size(imageWidth, imageHeight).build())
            }
            if ((tablet || artTitles) && !artworkCache.containsKey(next)) {
                val artwork = loadArtwork(next)
                if (artwork.isNotEmpty()) {
                    val url = tmdbUrlOf(artwork, heroSize)
                    val preview = com.github.avbox.osc.util.VodImages.heroPreviewUrl(url, null) ?: url
                    requests += loader.enqueue(coil3.request.ImageRequest.Builder(imageContext)
                        .data(preview).size(imageWidth, imageHeight).build())
                }
                snapshotFlow { pagerState.isScrollInProgress }.first { !it }
                if (!artworkCache.containsKey(next)) artworkCache[next] = artwork
            }
            if (artTitles) (logos[next] ?: loadLogo(next)).takeIf { it.isNotBlank() }?.let {
                logos[next] = it
                requests += loader.enqueue(coil3.request.ImageRequest.Builder(imageContext).data(com.github.avbox.osc.util.TmdbImages.logoCandidates(it).first()).size(600, 240).build())
            }
            kotlinx.coroutines.awaitCancellation()
        } finally {
            requests.forEach { it.dispose() }
        }
    }
    val settledPic = settledVideo.pic

    val settledTmdbPath = if (sitePosterOnly || settledVideo.sourceKey == TMDB_SOURCE_KEY) {
        null
    } else {
        LocalTmdbPosterLookup.current(settledVideo.name, settledVideo.year, settledVideo.en)
    }
    val pinnedPaths = remember(videos, tablet, artTitles) { mutableMapOf<Movie.Video, String>() }
    fun stablePath(video: Movie.Video, candidate: String?): String? {
        if (tablet) {
            val pinned = pinnedPaths[video]
            if (pinned != null) return pinned.takeIf { it.isNotEmpty() }
            if (!candidate.isNullOrBlank() && artworkCache[video] == candidate) {
                pinnedPaths[video] = candidate
                return candidate
            }
            return null
        }
        if (video.pic.isNullOrBlank()) return candidate
        if (!candidate.isNullOrBlank() && artworkCache[video] == candidate) return candidate
        return pinnedPaths[video] ?: candidate?.takeIf { it.isNotBlank() }?.also { pinnedPaths[video] = it }
    }
    val overridePath = if (sitePosterOnly) null else cardPathFor(settledVideo, tablet, hero = true)
    val settledPath = if (overridePath != null) overridePath.takeIf { it.isNotBlank() } else stablePath(settledVideo, heroArtwork.takeIf { it.isNotEmpty() } ?: settledTmdbPath?.takeIf { it.isNotEmpty() })
    val settledUrl = settledPath?.let { tmdbUrlOf(it, heroSize) } ?: settledPic

    LaunchedEffect(settledPage, settledUrl) {
        if (!settledUrl.isNullOrBlank()) onPosterPic(settledUrl, settledPic)
        val hit = HomeBackdrop.has(settledUrl)
        AppLog.i("echo-home-backdrop settle page=$settledPage hit=$hit pic=${settledPic.orEmpty().takeLast(24)}")

        if (hit) {
            pendingPic = null
            onBackdropSeed(HomeBackdrop.seedOf(settledUrl))
        } else {
            pendingPic = settledUrl
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(heroHeight),
    ) {
        val noticeGlass = hasBulletin && com.github.avbox.osc.ui.theme.LiquidGlassState.config.navbarEnabled &&
            android.os.Build.VERSION.SDK_INT >= 31
        val noticeLayer = if (noticeGlass) rememberLayerBackdrop() else null
        val bandHeight = with(androidx.compose.ui.platform.LocalDensity.current) { 86.dp.toPx() }
        val band: (androidx.compose.ui.geometry.Size) -> androidx.compose.ui.geometry.Rect? = remember(bandHeight) {
            { size -> androidx.compose.ui.geometry.Rect(0f, (size.height - bandHeight).coerceAtLeast(0f), size.width, size.height) }
        }
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize()
                .then(if (noticeLayer != null) Modifier.layerBackdrop(noticeLayer, band, { false }) else Modifier)
                .then(if (split) Modifier.wrapContentHeight(Alignment.Top, unbounded = true)
                    .requiredHeight(heroHeight + extension) else Modifier)
                .then(
                if (immersive) Modifier.drawWithContent {
                    val offset = scrollOffset().toFloat()
                    drawContext.canvas.save()
                    try {
                        drawContext.canvas.translate(0f, offset)
                        drawContent()
                    } finally {
                        drawContext.canvas.restore()
                    }
                } else Modifier,
            ),
            beyondViewportPageCount = 0,
        ) { page ->
            val video = videos[page % count]
            val candidatePath = artworkCache[video]?.takeIf { it.isNotEmpty() }
                ?: if (sitePosterOnly || video.sourceKey == TMDB_SOURCE_KEY) null else LocalTmdbPosterLookup.current(video.name, video.year, video.en)?.takeIf { it.isNotEmpty() }
            val override = if (video == settledVideo) overridePath else cardPathFor(video, tablet, hero = true)
            val pagePath = if (override != null) override.takeIf { it.isNotBlank() } else stablePath(video, candidatePath)
            val pageUrl = pagePath?.let { tmdbUrlOf(it, heroSize) } ?: video.pic

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable { onCardClick(video) },
            ) {
                VodPoster(
                    name = video.name,
                    pic = video.pic,
                    tmdbPath = pagePath,
                    preferredUrl = if (tablet && pagePath != null) pageUrl else null,
                    tabletHero = tablet,
            fadeImage = false,
                    modifier = Modifier.fillMaxSize().posterParallax(pagerState, page).then(
                        if (fadeToBackdrop) {
                            Modifier
                                .graphicsLayer {
                                    compositingStrategy = CompositingStrategy.Offscreen
                                    if (immersive) {
                                        alpha = pinnedArtworkOpacity(scrollOffset(), size.height)
                                    } else alpha = 1f
                                }
                                .drawWithContent {
                                    drawContent()
                                    drawRect(
                                        brush = Brush.verticalGradient(
                                            *(if (tablet) TabletFadeStops else if (immersive) AmbientFadeStops else HeroSpotlightFadeStops)
                                                .map { (position, alpha) ->
                                                    position to Color.White.copy(alpha = 1f - alpha)
                                                }
                                                .toTypedArray(),
                                        ),
                                        blendMode = BlendMode.DstIn,
                                    )
                                }
                        } else {
                            Modifier
                        },
                    ),
                    size = heroSize,
                    visibleHero = !sitePosterOnly && page == pagerState.settledPage,
                    year = video.year,
                    sourceKey = video.sourceKey,
                    resolveTmdb = !sitePosterOnly,
                    tmdbCacheOnly = false,
                    altName = video.en,
                    onFailure = { completedPages[page % count] = page },
                    onImage = { image ->
                        completedPages[page % count] = page
                        val pic = pageUrl
                        if (!HomeBackdrop.has(pic)) {
                            scope.launch {
                                val seed = withContext(Dispatchers.Default) { ImagePalette.seedOf(image) }
                                HomeBackdrop.put(pic, seed)
                                AppLog.i("echo-home-backdrop seed=${seed ?: -1} pic=${pic.orEmpty().takeLast(24)}")
                                if (pic == pendingPic) { pendingPic = null; onBackdropSeed(seed) }
                            }
                        }
                    },
                )
                if (!fadeToBackdrop) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    *(if (tablet) TabletFadeStops else HeroSpotlightFadeStops)
                                        .map { (position, alpha) ->
                                            position to backdropColor.copy(alpha = alpha)
                                        }
                                        .toTypedArray(),
                                ),
                            ),
                    )
                }
        Column(
            modifier = Modifier
                .align(if (split) Alignment.BottomStart else Alignment.BottomCenter)
                .graphicsLayer {
                    translationY = if (immersive) -scrollOffset().toFloat() else 0f
                }
                .fillMaxWidth(if (split) .44f else 1f)
                .padding(start = if (split) window.homeInset.dp + 8.dp else 0.dp)
                .padding(bottom = extension + if (hasBulletin) 39.dp else if (count > 1) 34.dp else 12.dp),
            horizontalAlignment = if (split) Alignment.Start else Alignment.CenterHorizontally,
        ) {
            val info = captions.getOrPut(video) { HeroSession.Caption() }
            HeroSpotlightCaption(
                video, info.certs, info.ratings, info.douban,
                if (artTitles) logos[video].orEmpty() else "",
                sitePosterOnly,
            )
            if (immersive || split) {
                val overview = info.overview
                LaunchedEffect(video, info.ratings, artworkCache[video]) {
                    if (!sitePosterOnly && overview.isEmpty()) info.overview = withContext(Dispatchers.IO) { cachedOverview(video) }
                }
                val white by com.github.avbox.osc.util.HomeSettings.whiteText.collectAsState()
                val summary = overview.ifBlank { if (split) video.des.orEmpty().trim() else "" }
                if (summary.isNotBlank()) {
                    Text(
                        text = summary,
                        color = if (white) Color.White else Color.Black,
                        fontSize = if (split) 13.sp else 12.sp,
                        lineHeight = if (split) 20.sp else 17.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = if (split) 0.dp else 24.dp, vertical = 8.dp),
                    )
                } else {
                    androidx.compose.foundation.layout.Spacer(Modifier.height(24.dp))
                }
            }
        }
            }
        }
        if (hasBulletin) {
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 2.dp)) {
                androidx.compose.runtime.CompositionLocalProvider(LocalTopBarGlassBackdrop provides noticeLayer) {
                    com.github.avbox.osc.ui.page.BulletinStrip()
                }
            }
        } else if (count > 1) {
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp)) {
                HeroSpotlightDots(count, pagerState.currentPage % count)
            }
        }
    }
}

@Composable
private fun HeroSpotlightCaption(video: Movie.Video, certifications: com.github.avbox.osc.bean.TmdbDetail?, fetchedRatings: Map<String, Double>, fetchedDouban: Double?, logo: String, sitePosterOnly: Boolean) {
    val whiteText by com.github.avbox.osc.util.HomeSettings.whiteText.collectAsState()
    val split = com.github.avbox.osc.ui.adaptive().split
    val captionColor = if (whiteText) Color.White else Color.Black
    val urls = com.github.avbox.osc.util.TmdbImages.logoCandidates(logo)
    var attempt by remember(urls) { mutableStateOf(0) }
    var logoFailed by remember(urls) { mutableStateOf(false) }
    var logoReady by remember(urls) { mutableStateOf(false) }
    androidx.compose.foundation.layout.Box(contentAlignment = if (split) Alignment.CenterStart else Alignment.Center, modifier = Modifier.fillMaxWidth()) {
        if (!logoReady || logoFailed || logo.isEmpty()) {
    Text(
        text = video.name ?: "",
        style = if (split) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight(800),
        color = captionColor,
        textAlign = if (split) TextAlign.Start else TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = if (split) 0.dp else 24.dp),
    )
        }
        if (logo.isNotEmpty() && !logoFailed) coil3.compose.AsyncImage(
            model = urls[attempt],
            contentDescription = video.name,
            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
            onSuccess = { logoReady = true },
            onError = { if (attempt < urls.lastIndex) attempt++ else logoFailed = true },
            alignment = if (split) Alignment.CenterStart else Alignment.Center,
            modifier = Modifier.fillMaxWidth(if (split) .55f else .65f).height(if (split) 86.dp else 76.dp),
        )
    }
    if (com.github.avbox.osc.ui.adaptive().tablet) {
        val meta = listOfNotNull(video.year.takeIf { it > 0 }?.toString(), video.type?.takeIf { it.isNotBlank() }).joinToString(" · ")
        if (meta.isNotBlank()) androidx.compose.material3.Text(meta, color = captionColor, maxLines = 1)
    }
    if (sitePosterOnly) return
    val tmdb = fetchedRatings["tmdb"]
        ?: LocalTmdbRatingLookup.current?.tmdbCachedRating(video.name, video.year, video.en)
    val douban = video.doubanScore ?: fetchedDouban
    val badges = fetchedRatings + listOfNotNull(
        tmdb?.takeIf { it > 0 && it <= 10 }?.let { "tmdb" to it },
        douban?.takeIf { it > 0 && it <= 10 }?.let { "douban" to it },
    )
    val rating = ratingBadgeText(video.note)
    androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth(), contentAlignment = if (split) Alignment.CenterStart else Alignment.Center) {
        com.github.avbox.osc.ui.AgeCertificationBadge(certifications, captionColor)
    }
    DetailRatingBadges(badges, captionColor, compact = split, startAligned = split)
    if (badges.isEmpty() && !rating.isNullOrBlank()) {
        Text(
            text = if (rating != video.note?.trim()) stringResource(R.string.detail_rating, rating) else rating,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = captionColor,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp, start = 24.dp, end = 24.dp),
        )
    }
}

@Composable
private fun HeroSpotlightDots(count: Int, selected: Int) {
    val split = com.github.avbox.osc.ui.adaptive().split
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(count) { index ->
            val active = index == selected
            Box(
                modifier = Modifier
                    .padding(horizontal = 3.dp)
                    .size(width = if (active) 18.dp else 6.dp, height = 6.dp)
                    .clip(RoundedCornerShape(50))
                    .background(
                        if (active) {
                            if (split) Color(0xFF65C6F4) else MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.24f)
                        },
                    ),
            )
        }
    }
}

internal fun heroRatingWindow(page: Int, count: Int): List<Int> {
    if (count <= 0) return emptyList()
    val current = page % count
    return listOf(0, 1, -1, 2, -2).map { (current + it + 2 * count) % count }.distinct()
}
