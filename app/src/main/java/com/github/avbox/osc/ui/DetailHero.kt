package com.github.avbox.osc.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.foundation.combinedClickable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import com.github.avbox.osc.ui.components.posterParallax
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import coil3.Image
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.TmdbDetail
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.ui.player.playerPressEffect
import com.github.avbox.osc.ui.components.HeroImageSizes
import com.github.avbox.osc.ui.components.awaitHeroTurn
import com.github.avbox.osc.ui.components.ImagePalette
import com.github.avbox.osc.ui.components.LocalTopBarGlassBackdrop
import com.github.avbox.osc.ui.components.PosterSize
import com.github.avbox.osc.ui.components.VodPoster
import com.github.avbox.osc.ui.components.rememberHeroImageSizes
import com.github.avbox.osc.ui.components.tmdbUrlOf
import com.github.avbox.osc.ui.page.TmdbPosterStyle
import com.github.avbox.osc.util.TmdbImages
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val DetailTopScrimAlpha = 0.32f

private const val PhonePortraitHeroRatio = .49f
private const val PhoneLandscapeHeroRatio = .4f

private val DetailHeroFadeStops = arrayOf(
    0.60f to 0.05f,
    0.76f to 0.36f,
    0.87f to 0.72f,
    0.96f to 0.92f,
    1f to 1f,
)

private val SplitArtworkFade = arrayOf(
    .58f to 0f, .70f to .08f, .80f to .34f, .89f to .74f, .96f to .96f, 1f to 1f,
)

internal fun Modifier.detailArtworkFade(tablet: Boolean, split: Boolean, whiteText: Boolean) = drawWithCache {
    val stops = when {
        split -> SplitArtworkFade
        tablet -> com.github.avbox.osc.ui.components.TabletFadeStops
        else -> DetailHeroFadeStops
    }
    val mask = Brush.verticalGradient(*stops.map { (position, alpha) ->
        position to Color.White.copy(alpha = 1f - alpha)
    }.toTypedArray())
    val scrim = if (whiteText) Color.Black else Color.White
    val shade = if (split) Brush.verticalGradient(
        .38f to scrim.copy(0f), .72f to scrim.copy(.34f), .9f to scrim.copy(.60f),
    ) else null
    onDrawWithContent {
        drawContent()
        if (shade != null) drawRect(shade)
        drawRect(brush = mask, blendMode = BlendMode.DstIn)
    }
}

@Composable
internal fun TabletDetailShade(whiteText: Boolean) {
    val scrim = if (whiteText) Color.Black else Color.White
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
        .25f to scrim.copy(0f), .52f to scrim.copy(.50f),
        .73f to scrim.copy(.56f), 1f to scrim.copy(.36f),
    )))
}

private const val HERO_TMDB_LOADING_TIMEOUT_MS = 1200L



private const val HeroLogoWidthFraction = 0.62f

private const val HeroFlatLogoWidthFraction = 0.42f

private val DetailTopScrimExtra = 24.dp

private val HeroImageMinHeight = 280.dp

private val HeroImageMaxHeight = 480.dp

private val HeroLogoHeight = 68.dp

@Composable
internal fun DetailTopScrim(modifier: Modifier = Modifier, alpha: Float = 1f) {
    val statusTop = with(LocalDensity.current) { WindowInsets.statusBarsIgnoringVisibility.getTop(this).toDp() }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(statusTop + DetailTopScrimExtra)
            .background(
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = DetailTopScrimAlpha * alpha.coerceIn(0f, 1f)),
                    1f to Color.Transparent,
                ),
            ),
    )
}

internal class DetailEntryPreview(target: DetailNavStack.Target?, val matchedUrl: String? = null) {
    private val card = com.github.avbox.osc.ui.components.DisplayedPosters.get(target?.title, target?.picture)
    private var last by mutableStateOf(java.lang.ref.WeakReference<Image>(null))
    val image: Image? get() = last.get() ?: card
    var artworkBounds: Rect? = null
        private set

    fun recordArtwork(bounds: Rect) { artworkBounds = bounds }

    private var titleArt by mutableStateOf<Pair<String, java.lang.ref.WeakReference<Image>>?>(null)

    fun displayedLogo(path: String, image: Image) {
        if (logoFor(path) !== image) titleArt = path to java.lang.ref.WeakReference(image)
    }

    fun logoFor(path: String?): Image? = titleArt?.takeIf { it.first == path }?.second?.get()

    fun displayed(image: Image) {
        if (last.get() !== image) last = java.lang.ref.WeakReference(image)
    }
    var picking by mutableStateOf(false)
        private set
    fun pick(value: Boolean) { picking = value }
}

internal val LocalDetailEntry = androidx.compose.runtime.staticCompositionLocalOf<DetailEntryPreview?> { null }

@Composable
internal fun detailImageHeight(): androidx.compose.ui.unit.Dp {
    val layout = adaptive()
    if (layout.tablet) return layout.hero.dp
    val ratio = if (layout.height > layout.width) PhonePortraitHeroRatio else PhoneLandscapeHeroRatio
    return (layout.height * ratio).dp.coerceIn(HeroImageMinHeight, HeroImageMaxHeight)
}

@Composable
internal fun DetailEntryHero(
    vm: DetailViewModel,
    target: DetailNavStack.Target,
    flat: Boolean,
    onPosterPic: (String) -> Unit,
    onBack: () -> Unit,
) {
    val layout = adaptive()
    val white by com.github.avbox.osc.util.HomeSettings.whiteText.collectAsState()
    val height = when {
        layout.split -> tabletDetailHeight(layout.width, layout.height).dp
        flat -> LocalConfiguration.current.screenHeightDp.dp
        else -> detailImageHeight()
    }
    val textColor = if (white || flat) Color.White else Color.Black
    Box(Modifier.fillMaxWidth().height(height)) {
        if (!flat) {
            DetailHeroPoster(
                vm = vm, title = target.title, altTitle = target.altTitle, picture = target.picture,
                year = target.year, onImage = {}, onBackdropPic = onPosterPic, paused = true,
                modifier = Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .detailArtworkFade(layout.tablet, layout.split, white),
            )
        }
        androidx.compose.material3.FilledIconButton(
            onClick = onBack,
            modifier = Modifier.align(Alignment.TopStart)
                .windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility).padding(12.dp),
            colors = androidx.compose.material3.IconButtonDefaults.filledIconButtonColors(
                containerColor = Color.Black.copy(alpha = .42f), contentColor = Color.White),
        ) {
            androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_arrow_left),
                contentDescription = stringResource(R.string.common_back))
        }
        Column(Modifier.align(if (layout.split) Alignment.BottomStart else Alignment.BottomCenter)
            .padding(horizontal = 20.dp, vertical = if (flat) 56.dp else 18.dp),
            horizontalAlignment = if (layout.split) Alignment.Start else Alignment.CenterHorizontally) {
            if (target.title.isNotBlank()) Text(target.title, color = textColor, maxLines = 2,
                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold)
            androidx.compose.material3.LinearProgressIndicator(
                modifier = Modifier.padding(top = 12.dp).fillMaxWidth(if (layout.split) .24f else .45f),
                color = textColor, trackColor = textColor.copy(alpha = .18f))
        }
    }
}

@Composable
internal fun DetailHero(
    vm: DetailViewModel,
    data: DetailHeroData,
    actions: DetailHeroActions,
    onPosterPic: (String) -> Unit,
    onSeed: (Int?) -> Unit,
    scrollOffset: () -> Int = { 0 },
    rollPaused: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val glassBackdrop = rememberLayerBackdrop(onDraw = { drawContent() })
    val info = data.info
    val title = info.name ?: "TVBox"
    val layout = adaptive()
    val flat = !layout.tablet && flatHeroLayout(LocalConfiguration.current.smallestScreenWidthDp, layout.width, layout.height)
    val dual by com.github.avbox.osc.util.HomeSettings.dualAtmosphere.collectAsState()
    val whiteText by com.github.avbox.osc.util.HomeSettings.whiteText.collectAsState()
    val ink = if (whiteText) Color.White else Color.Black
    val resume by vm.resumeMs.collectAsState()
    val progress by vm.episodeProgress.collectAsState()
    val logoWidth = when {
        layout.split -> .54f
        flat -> HeroFlatLogoWidthFraction
        else -> HeroLogoWidthFraction
    }
    CompositionLocalProvider(LocalTopBarGlassBackdrop provides if (flat) LocalTopBarGlassBackdrop.current else glassBackdrop) {
        DetailHeroBody(
            data, actions, ink, layout, flat,
            caption = resumeCaption(info, resume),
            progress = progress[info.playIndex],
            modifier = modifier,
            title = { DetailHeroTitle(vm, title, info.en, info.year, logoWidth, ink, startAligned = layout.split) },
        ) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        compositingStrategy = CompositingStrategy.Offscreen
                        if (dual && com.github.avbox.osc.ui.components.homeHeroBackdropSupported) {
                            val offset = scrollOffset()
                            translationY = offset.toFloat()
                            alpha = com.github.avbox.osc.ui.components.pinnedArtworkOpacity(offset, size.height)
                        } else {
                            translationY = 0f
                            alpha = 1f
                        }
                    }
                    .detailArtworkFade(layout.tablet, layout.split, whiteText),
            ) {
                Box(modifier = Modifier.fillMaxSize().layerBackdrop(glassBackdrop)) {
                    DetailHeroPoster(
                        vm = vm,
                        title = title,
                        altTitle = info.en,
                        picture = info.pic,
                        year = info.year,
                        onImage = { image ->
                            scope.launch {
                                val seed = withContext(Dispatchers.Default) { ImagePalette.seedOf(image) }
                                onSeed(seed)
                            }
                        },
                        onBackdropPic = onPosterPic,
                        paused = rollPaused,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

internal data class DetailHeroData(
    val info: VodInfo,
    val detail: TmdbDetail?,
    val ratings: Map<String, Double>,
    val description: String,
    val collected: Boolean,
    val followed: Boolean,
)

@Composable
internal fun DetailHeroBody(
    data: DetailHeroData,
    actions: DetailHeroActions,
    ink: Color,
    layout: Adaptive,
    flat: Boolean,
    caption: String?,
    progress: Float?,
    modifier: Modifier = Modifier,
    title: @Composable () -> Unit,
    artwork: @Composable BoxScope.() -> Unit,
) {
    val split = layout.split
    val synopsis = data.detail?.overview?.takeIf(String::isNotBlank) ?: data.description
    var expanded by rememberSaveable(data.info.id, data.info.sourceKey, data.info.name) { mutableStateOf(false) }
    val metadata = @Composable {
        DetailMetadata(data.info, data.detail, data.ratings, ink, startAligned = split)
    }
    val badges = @Composable {
        DetailRatingBadges(data.ratings, ink, detailPage = true, startAligned = split)
    }
    val play = @Composable { controlsModifier: Modifier ->
        DetailPlayControls(actions, data.collected, data.followed, caption, progress, ink, split, controlsModifier)
    }
    val description = @Composable {
        if (synopsis.isNotBlank()) {
            DetailHeroDescription(synopsis, expanded, { expanded = !expanded }, ink, split)
        }
    }
    val centeredInfo = @Composable {
        Column(
            Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp)
                .animateContentSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            metadata()
            play(Modifier.padding(top = 3.dp).widthIn(max = 380.dp).fillMaxWidth(.84f))
            description()
            badges()
        }
    }
    val height = when {
        split -> tabletDetailHeight(layout.width, layout.height).dp
        flat -> layout.height.dp
        else -> detailImageHeight()
    }
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().heightIn(min = height)) {
            if (!flat) artwork()
            if (split) {
                Row(
                    Modifier.align(Alignment.BottomStart).fillMaxWidth()
                        .padding(start = 20.dp, end = 20.dp, top = 84.dp),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    Column(
                        Modifier.weight(1f).padding(bottom = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            title()
                            metadata()
                            badges()
                        }
                        description()
                    }
                    play(Modifier.width((layout.width * .27f).coerceIn(224f, 330f).dp))
                }
            } else {
                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .then(if (flat) Modifier.windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
                            else Modifier)
                        .padding(top = 100.dp, bottom = if (flat) 28.dp else 5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                        title()
                    }
                    if (flat) centeredInfo()
                }
            }
            DetailHeroTopActions(actions.onBack)
        }
        if (!split && !flat) centeredInfo()
    }
}

@Composable
internal fun DetailPlaybackShortcuts(
    collected: Boolean,
    onCollect: () -> Unit,
    onPip: () -> Unit,
    onCast: () -> Unit,
) {
    val labels = listOf(if (collected) R.string.detail_uncollect else R.string.detail_collect,
        R.string.player_picture_in_picture, R.string.common_cast)
    val icons = listOf(if (collected) R.drawable.ic_tab_collect_filled else R.drawable.ic_tab_collect,
        R.drawable.ic_detail_pip, R.drawable.ic_detail_cast)
    val actions = listOf(onCollect, onPip, onCast)
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        labels.forEachIndexed { index, label ->
            Row(Modifier.weight(1f).height(40.dp)
                .background(Color.Gray.copy(alpha = 0.12f), CircleShape)
                .playerPressEffect(onTap = actions[index]),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(icons[index]), null,
                    tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp))
                Text(stringResource(label), color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 12.sp, maxLines = 1, modifier = Modifier.padding(start = 5.dp))
            }
        }
    }
}

@Composable
private fun DetailHeroTitle(vm: DetailViewModel, title: String, altTitle: String?, year: Int,
                            widthFraction: Float, color: Color, startAligned: Boolean = false) {
    val epoch by TmdbImages.configEpoch.collectAsState()
    LaunchedEffect(vm, title, altTitle, year, epoch) {
        vm.ensureTmdbLogo(title, altTitle, year)
    }
    val logoPath by vm.tmdbLogoPath.collectAsState()
    val logo = logoPath.orEmpty()
    val entry = LocalDetailEntry.current
    val urls = TmdbImages.logoCandidates(logo)
    var attempt by remember(urls) { mutableStateOf(0) }
    var ready by remember(urls) { mutableStateOf(false) }
    if (attempt >= urls.size) {
        DetailHeroTitleText(title, color, startAligned)
        return
    }
    Box(
        modifier = Modifier.widthIn(max = if (startAligned) 440.dp else androidx.compose.ui.unit.Dp.Infinity).fillMaxWidth(widthFraction).height(if (startAligned) 62.dp else HeroLogoHeight),
        contentAlignment = if (startAligned) Alignment.CenterStart else Alignment.Center,
    ) {
        if (!ready) DetailHeroTitleText(title, color, startAligned)
        if (attempt < urls.size) {
            AsyncImage(
                onSuccess = {
                    ready = true
                    entry?.displayedLogo(logo, it.result.image)
                },
                onError = { attempt++ },
                model = urls[attempt],
                contentDescription = title,
                contentScale = ContentScale.Fit,
                alignment = if (startAligned) Alignment.CenterStart else Alignment.Center,
                modifier = Modifier.fillMaxSize().titleSweep(logo,ready),
            )
        }
    }
}

@Composable
private fun Modifier.titleSweep(id:String, ready:Boolean=true):Modifier {
    val x = remember(id) { androidx.compose.animation.core.Animatable(-0.4f) }
    LaunchedEffect(id,ready) {
        if (ready) {
            delay(300)
            x.animateTo(1.4f,androidx.compose.animation.core.tween(1150))
        }
    }
    return graphicsLayer {
        compositingStrategy = if(x.value in -0.35f..1.35f)
            androidx.compose.ui.graphics.CompositingStrategy.Offscreen else androidx.compose.ui.graphics.CompositingStrategy.Auto
    }.drawWithContent {
        drawContent()
        val pos = x.value * size.width
        if(x.value in -0.35f..1.35f) drawRect(
            brush=androidx.compose.ui.graphics.Brush.linearGradient(
                listOf(Color.Transparent,Color.White.copy(alpha=.36f),Color.Transparent),
                androidx.compose.ui.geometry.Offset(pos-size.width*.15f,0f),
                androidx.compose.ui.geometry.Offset(pos+size.width*.15f,size.width*.08f)),
            blendMode=androidx.compose.ui.graphics.BlendMode.SrcAtop)
    }
}

@Composable
private fun DetailHeroTitleText(title: String, color: Color, startAligned: Boolean = false) {
    Text(
        text = title,
        style = MaterialTheme.typography.headlineSmall,
        fontSize = if (startAligned) 24.sp else 21.sp,
        lineHeight = if (startAligned) 30.sp else 27.sp,
        fontWeight = FontWeight.SemiBold,
        color = color,
        textAlign = if (startAligned) TextAlign.Start else TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().titleSweep(title),
    )
}

@Composable
private fun DetailHeroDescription(
    text: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    color: Color,
    split: Boolean,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        fontFamily = androidx.compose.ui.text.font.FontFamily.SansSerif,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        letterSpacing = 0.sp,
        fontWeight = FontWeight.Normal,
        color = color.copy(alpha = .91f),
        textAlign = TextAlign.Start,
        maxLines = if (expanded) Int.MAX_VALUE else if (split) 2 else 3,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onToggle),
    )
}

@Composable
internal fun DetailHeroPoster(
    vm: DetailViewModel,
    title: String,
    altTitle: String?,
    picture: String?,
    year: Int,
    onImage: (Image) -> Unit,
    onBackdropPic: (String) -> Unit,
    paused: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val entry = LocalDetailEntry.current
    val inline by vm.inlinePlayback.collectAsState()
    val videoPoster by com.github.avbox.osc.util.HeroPosterSettings.enabled.collectAsState()
    var videoReady by remember(title, picture, videoPoster) { mutableStateOf(false) }
    if (entry?.picking == true) {
        val detail by vm.tmdbDetail.collectAsState()
        val config = LocalConfiguration.current
        val landscape = adaptive().tablet || config.screenWidthDp > config.screenHeightDp
        ArtworkPicker(vm, detail, landscape, onDismiss = { entry.pick(false) })
    }
    Box(modifier.onGloballyPositioned {
        entry?.recordArtwork(Rect(it.positionInRoot(), it.size.toSize()))
    }) {
        if (videoPoster && !paused && !inline) {
            com.github.avbox.osc.ui.components.DetailVideoPoster(vm, Modifier.fillMaxSize()) { videoReady = it }
        }
        if (!videoPoster || !videoReady || paused || inline) {
            DetailHeroPosterImage(vm, title, altTitle, picture, year, { image ->
                entry?.displayed(image)
                onImage(image)
            }, onBackdropPic, paused, Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun DetailHeroPosterImage(
    vm: DetailViewModel,
    title: String,
    altTitle: String?,
    picture: String?,
    year: Int,
    onImage: (Image) -> Unit,
    onBackdropPic: (String) -> Unit,
    paused: Boolean,
    modifier: Modifier,
) {
    val epoch by TmdbImages.configEpoch.collectAsState()
    val entry = LocalDetailEntry.current
    val posterStyleCode by vm.tmdbPosterStyleCode.collectAsState()
    val style = remember(posterStyleCode) { TmdbPosterStyle.of(posterStyleCode) }
    val configuration = LocalConfiguration.current
    val wide = adaptive().tablet || configuration.screenWidthDp > configuration.screenHeightDp
    val sizes = rememberHeroImageSizes()
    val tmdbActive = TmdbImages.isActive()
    val source = heroImageSource(style, wide, tmdbActive)
    val detail by vm.tmdbDetail.collectAsState()
    val chosen by vm.customHeroPoster.collectAsState()
    LaunchedEffect(detail?.tmdbId, detail?.mediaType, wide) {
        vm.loadCustomHeroPoster(detail?.mediaType, detail?.tmdbId ?: 0, wide)
    }
    val selectionKey = "custom_hero_${detail?.mediaType}_${detail?.tmdbId}_$wide"
    val selectedPath = chosen[selectionKey]?.takeIf { it.isNotEmpty() }

    val heroKey = remember(title, altTitle, year, epoch) { listOf<Any?>(title, altTitle, year, epoch) }
    LaunchedEffect(vm, source, title, altTitle, year, epoch) {
        vm.ensureTmdbPosterPath(title, altTitle, year)
        when (source) {
            HeroImageSource.POSTER -> vm.ensureTmdbHeroImages(title, altTitle, year)
            HeroImageSource.BACKDROP -> vm.ensureTmdbHeroBackdrops(title, altTitle, year)
            HeroImageSource.NONE -> Unit
        }
    }
    val selectionModifier = modifier.combinedClickable(onClick = {}, onLongClick = { if (tmdbActive) entry?.pick(true) })
    val posterState by vm.tmdbHeroImages.collectAsState()
    val backdropState by vm.tmdbHeroBackdrops.collectAsState()
    val posterPathState by vm.tmdbPosterPath.collectAsState()
    val images = when (source) {
        HeroImageSource.POSTER -> posterState?.takeIf { it.key == heroKey }?.paths
        HeroImageSource.BACKDROP -> backdropState?.takeIf { it.key == heroKey }?.paths
        HeroImageSource.NONE -> posterState?.takeIf { it.key == heroKey }?.paths
    }
    val urls = remember(images, source, sizes) { heroUrls(images, source, sizes) }
    val previewUrl = entry?.matchedUrl
    if (urls.isEmpty() || source == HeroImageSource.NONE) {
        val fixedPath = selectedPath ?: if (tmdbActive) posterPathState?.takeIf { it.key == heroKey }?.path else ""
        val resolving = (source != HeroImageSource.NONE && images == null) || fixedPath == null
        var waitExpired by remember(title, year, epoch) { mutableStateOf(false) }
        LaunchedEffect(title, year, epoch, resolving) {
            waitExpired = false
            if (resolving) {
                delay(HERO_TMDB_LOADING_TIMEOUT_MS)
                waitExpired = true
            }
        }
        val fixedUrl = fixedPath?.takeIf { it.isNotEmpty() }?.let { tmdbUrlOf(it, if (wide && selectedPath != null) sizes.backdrop else sizes.poster) } ?: previewUrl
        LaunchedEffect(fixedUrl, picture) {
            val url = fixedUrl ?: picture
            if (!url.isNullOrEmpty()) onBackdropPic(url)
        }
        if (resolving && fixedUrl == null && !waitExpired && picture.isNullOrBlank() && entry?.image == null) {
            DetailHeroPosterLoading(modifier)
            return
        }
        VodPoster(
            name = title,
            pic = picture?.takeIf { it.isNotBlank() } ?: previewUrl,
            size = sizes.poster,
            entryImage = remember(title, picture, fixedUrl, entry) { entry?.image },
            visibleHero = true,
            year = year,
            altName = altTitle,
            tmdbPath = fixedPath,
            preferredUrl = fixedUrl.takeIf { selectedPath != null || previewUrl != null },
            tabletHero = adaptive().tablet,
            imageAlignment = if (wide) Alignment.Center else Alignment.TopCenter,
            modifier = selectionModifier,
            onImage = onImage,
        )
        return
    }
    val seedIndex = remember(title, urls) {
        if (style == TmdbPosterStyle.Random) Random.nextInt(urls.size) else 0
    }
    val displayUrls = selectedPath?.let { listOf(tmdbUrlOf(it, if (wide) sizes.backdrop else sizes.poster)) } ?: urls
    val pageCount = if (displayUrls.size > 1) Int.MAX_VALUE else 1
    val initialPage = if (displayUrls.size > 1) (Int.MAX_VALUE / 2 / displayUrls.size) * displayUrls.size + seedIndex else 0
    val pager = androidx.compose.foundation.pager.rememberPagerState(initialPage = initialPage) { pageCount }
    val completedPages = remember(displayUrls) { androidx.compose.runtime.mutableStateMapOf<Int, Int>() }
    if (selectedPath == null && style == TmdbPosterStyle.Roll && displayUrls.size > 1 && !paused) {
        val lifecycleOwner = LocalLifecycleOwner.current
        val page = pager.settledPage
        val context = LocalPlatformContext.current
        LaunchedEffect(lifecycleOwner, displayUrls, page) {
            lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    awaitHeroTurn { completedPages[page % displayUrls.size] == page }
                    if (!pager.isScrollInProgress && pager.currentPage == page && page + 1 < pageCount) {
                        pager.animateScrollToPage(page + 1)
                    }
                }
            }
        }
        LaunchedEffect(context, page, displayUrls) {
            delay(800)
            val next = displayUrls[(page + 1) % displayUrls.size]
            val preview = com.github.avbox.osc.util.VodImages.heroPreviewUrl(next, null) ?: return@LaunchedEffect
            SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).data(preview).build())
        }
    }
    LaunchedEffect(pager.settledPage, displayUrls) {
        onBackdropPic(displayUrls[pager.settledPage % displayUrls.size])
    }
    val loaded = remember(displayUrls) { androidx.compose.runtime.mutableStateMapOf<Int, java.lang.ref.WeakReference<Image>>() }
    val current = loaded[pager.settledPage % displayUrls.size]?.get()
    LaunchedEffect(current, pager.settledPage) { current?.let(onImage) }
    androidx.compose.foundation.pager.HorizontalPager(
        state = pager,
        beyondViewportPageCount = 0,
        key = { it },
        modifier = selectionModifier,
    ) { page ->
        VodPoster(
            name = title,
            pic = picture?.takeIf { it.isNotBlank() } ?: previewUrl,
            preferredUrl = displayUrls[page % displayUrls.size],
            visibleHero = page == pager.settledPage,
            entryImage = remember(displayUrls, page, entry) { if (page == pager.currentPage) entry?.image else null },
            tabletHero = adaptive().tablet,
            imageAlignment = if (wide) Alignment.Center else Alignment.TopCenter,
            fadeImage = false,
            size = PosterSize.LARGE,
            resolveTmdb = false,
            modifier = Modifier.fillMaxSize().posterParallax(pager, page),
            onFailure = { completedPages[page % displayUrls.size] = page },
            onImage = { image ->
                val slot = page % displayUrls.size
                completedPages[slot] = page
                if (loaded[slot]?.get() !== image) loaded[slot] = java.lang.ref.WeakReference(image)
            },
        )
    }

}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DetailHeroPosterLoading(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        ContainedLoadingIndicator(Modifier.size(64.dp))
    }
}

private enum class HeroImageSource { NONE, POSTER, BACKDROP }

private fun heroImageSource(style: TmdbPosterStyle, wide: Boolean, active: Boolean): HeroImageSource = when {
    !active -> HeroImageSource.NONE
    wide -> HeroImageSource.BACKDROP
    style == TmdbPosterStyle.Random || style == TmdbPosterStyle.Roll -> HeroImageSource.POSTER
    else -> HeroImageSource.POSTER
}

private fun heroUrls(images: List<String>?, source: HeroImageSource, sizes: HeroImageSizes): List<String> =
    images.orEmpty().map {
        tmdbUrlOf(it, if (source == HeroImageSource.BACKDROP) sizes.backdrop else sizes.poster)
    }
