package com.github.avbox.osc.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.wrapContentWidth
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.foundation.combinedClickable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import com.github.avbox.osc.ui.components.posterParallax
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import coil3.Image
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import com.github.avbox.osc.R
import com.github.avbox.osc.ui.player.PLAYER_PRESS_SCALE
import com.github.avbox.osc.ui.player.playerPressEffect
import com.github.avbox.osc.ui.components.HeroImageSizes
import com.github.avbox.osc.ui.components.ImagePalette
import com.github.avbox.osc.ui.components.LocalTopBarGlassBackdrop
import com.github.avbox.osc.ui.components.PosterSize
import com.github.avbox.osc.ui.components.PressMorphButtonShapes
import com.github.avbox.osc.ui.components.TopBarActionBox
import com.github.avbox.osc.ui.components.VodPoster
import com.github.avbox.osc.ui.components.isRatingNote
import com.github.avbox.osc.ui.components.pressScale
import com.github.avbox.osc.ui.components.rememberHeroImageSizes
import com.github.avbox.osc.ui.components.heroPosterSize
import com.github.avbox.osc.ui.components.tmdbUrlOf
import com.github.avbox.osc.ui.page.TmdbPosterStyle
import com.github.avbox.osc.ui.theme.AppThemeState
import com.github.avbox.osc.util.TmdbImages
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val DetailTopScrimAlpha = 0.32f

private const val HeroCircleAlpha = 0.6f

private const val HERO_IMAGE_HEIGHT_RATIO = 0.53f

private const val HERO_ROLL_INTERVAL_MS = 5000L

private const val HERO_ROLL_ANIM_MS = 300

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

private const val HeroFlatDescriptionWidthFraction = 0.55f

private val HeroFlatBottomPadding = 28.dp

private val DetailTopScrimExtra = 24.dp

private val HeroImageMinHeight = 280.dp

private val HeroImageMaxHeight = 428.dp

private val HeroContentHorizontalPadding = 16.dp

private val HeroContentTopPadding = 10.dp

private val HeroContentBottomPadding = 4.dp

private val HeroLogoBottomPadding = 16.dp

private val HeroPlayCapsuleHeight = 52.dp

private val HeroPlayCapsuleMinWidth = 180.dp

private val HeroPlayCapsuleHorizontalPadding = 32.dp

private val HeroCircleButtonSize = 50.dp

private val HeroCircleButtonSpacing = 24.dp

private val HeroActionSpacing = 9.dp

private val HeroButtonRowSpacing = 16.dp

private val HeroLogoHeight = 72.dp

private val HeroDescriptionSpacing = 10.dp

private const val HeroDescriptionAlpha = 0.82f

private const val HeroDescriptionCollapsedLines = 2

private val MetaSeparator = " · "

private val TypeSeparators = Regex("[,，、/|;；]+")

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

internal class DetailEntryPreview(target: DetailNavStack.Target?) {
    private val card = com.github.avbox.osc.ui.components.DisplayedPosters.get(target?.title, target?.picture)
    private var last = java.lang.ref.WeakReference<Image>(null)
    val image: Image? get() = last.get() ?: card
    fun displayed(image: Image) { last = java.lang.ref.WeakReference(image) }
}

internal val LocalDetailEntry = androidx.compose.runtime.staticCompositionLocalOf<DetailEntryPreview?> { null }

@Composable
private fun detailImageHeight(): androidx.compose.ui.unit.Dp {
    val layout = adaptive()
    val configuration = LocalConfiguration.current
    if (layout.tablet) return layout.hero.dp
    val portraitInset = if (configuration.screenHeightDp > configuration.screenWidthDp) 30.dp else 0.dp
    return ((configuration.screenHeightDp * HERO_IMAGE_HEIGHT_RATIO).dp.coerceAtMost(HeroImageMaxHeight) - portraitInset)
        .coerceAtLeast(HeroImageMinHeight)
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
    title: String,
    altTitle: String?,
    picture: String?,
    year: Int,
    area: String?,
    type: String?,
    note: String?,
    doubanScore: Double?,
    doubanId: String?,
    description: String?,
    collected: Boolean,
    followed: Boolean,
    onPosterPic: (String) -> Unit,
    onSeed: (Int?) -> Unit,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    onMusic: () -> Unit,
    onCast: () -> Unit,
    onCollect: () -> Unit,
    onFollow: () -> Unit,
    onMatch: () -> Unit,
    vm: DetailViewModel,
    scrollOffset: () -> Int = { 0 },
    rollPaused: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val glassBackdrop = rememberLayerBackdrop(onDraw = { drawContent() })
    val circleColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = HeroCircleAlpha)
    val detail = rememberTmdbDetail(vm, title, altTitle, year)
    val mdbListRatings by vm.mdbListRatings.collectAsState()
    val fetchedDoubanRating by vm.doubanRating.collectAsState()
    val ratings = mdbListRatings + listOfNotNull(
        detail?.rating?.takeIf { it > 0.0 && it <= 10.0 }?.let { "tmdb" to it },
        fetchedDoubanRating?.let { "douban" to it },
    )
    val types = type.orEmpty()
        .split(TypeSeparators)
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .joinToString(MetaSeparator)
    val date = detail?.releaseDate?.takeIf { it.isNotBlank() }
        ?: year.takeIf { it > 0 }?.toString()
    val genres = detail?.genres.orEmpty().filter { it.isNotBlank() }.take(2)
    val metaTail = if (genres.isNotEmpty()) {
        (listOfNotNull(date, area?.trim()?.takeIf { it.isNotEmpty() }) + genres).joinToString(MetaSeparator)
    } else {
        listOfNotNull(
            date,
            types.takeIf { it.isNotEmpty() },
            area?.takeIf { it.isNotBlank() },
            note?.trim()?.takeIf { it.isNotEmpty() && !isRatingNote(it) },
        ).joinToString(MetaSeparator)
    }
    val descriptionText = detail?.overview?.takeIf { it.isNotBlank() }
        ?: description?.takeIf { it.isNotBlank() }
    var descriptionExpanded by rememberSaveable(title) { mutableStateOf(false) }
    val configuration = LocalConfiguration.current
    val layout = adaptive()
    val imageHeight = detailImageHeight()
    val flat = !layout.tablet && flatHeroLayout(
        configuration.smallestScreenWidthDp,
        configuration.screenWidthDp,
        configuration.screenHeightDp,
    )
    val dual by com.github.avbox.osc.util.HomeSettings.dualAtmosphere.collectAsState()
    val whiteText by com.github.avbox.osc.util.HomeSettings.whiteText.collectAsState()
    val captionColor = if (whiteText) Color.White else Color.Black
    if (flat) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .heightIn(min = configuration.screenHeightDp.dp)
                .clipToBounds(),
        ) {
            DetailHeroTopActions(
                collected = collected,
                onBack = onBack,
                onCollect = onCollect,
                fallbackColor = circleColor,
            )
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
                    .padding(
                        start = HeroContentHorizontalPadding,
                        end = HeroContentHorizontalPadding,
                        bottom = HeroFlatBottomPadding,
                    ),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                DetailHeroTitle(
                    vm = vm,
                    title = title,
                    altTitle = altTitle,
                    year = year,
                    widthFraction = HeroFlatLogoWidthFraction,
                    color = captionColor,
                )
                DetailHeroInfoBlock(
                    certifications = detail,
                    ratings = ratings,
                    metaTail = metaTail,
                    descriptionText = descriptionText,
                    descriptionExpanded = descriptionExpanded,
                    onToggleDescription = { descriptionExpanded = !descriptionExpanded },
                    onPlay = onPlay,
                    collected = collected,
                    onCollect = onCollect,
                    followed = followed,
                    onMusic = onMusic,
                    onCast = onCast,
                    onFollow = onFollow,
                    onMatch = onMatch,
                    captionColor = captionColor,
                    flat = true,
                    modifier = Modifier.padding(top = HeroContentTopPadding),
                )
            }
        }
        return
    }
    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (layout.split) Modifier.heightIn(min = tabletDetailHeight(layout.width, layout.height).dp) else Modifier.height(imageHeight)),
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
                        altTitle = altTitle,
                        picture = picture,
                        year = year,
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
            CompositionLocalProvider(LocalTopBarGlassBackdrop provides glassBackdrop) {
                DetailHeroTopActions(
                    collected = collected,
                    onBack = onBack,
                    onCollect = onCollect,
                    fallbackColor = circleColor,
                )
            }
            if (layout.split) {
                Row(Modifier.align(Alignment.BottomStart).fillMaxWidth()
                    .padding(start = 18.dp, end = 18.dp, bottom = 8.dp, top = 72.dp),
                    verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.Start, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        DetailHeroTitle(vm, title, altTitle, year, .48f, captionColor, startAligned = true)
                        DetailRatingBadges(ratings, captionColor, compact = true, startAligned = true)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            AgeCertificationBadge(detail, captionColor)
                            if (metaTail.isNotEmpty()) Text(metaTail, color = captionColor.copy(.9f),
                                fontSize = 13.sp, lineHeight = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (!descriptionText.isNullOrBlank()) Text(descriptionText,
                            Modifier.widthIn(max = 580.dp).clickable { descriptionExpanded = !descriptionExpanded },
                            color = captionColor, fontSize = 14.sp, lineHeight = 20.sp,
                            maxLines = if (descriptionExpanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
                    }
                    TabletPlayButton(vm, onPlay)
                    DetailActionRow(collected = collected, followed = followed, onCollect = onCollect, onFollow = onFollow,
                        onMusic = onMusic, onCast = onCast, onMatch = onMatch,
                        modifier = Modifier.width(194.dp).background(captionColor.copy(.14f), CircleShape))
                }
            } else Column(
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .padding(start = HeroContentHorizontalPadding, end = HeroContentHorizontalPadding, bottom = HeroLogoBottomPadding),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                DetailHeroTitle(
                    vm = vm,
                    title = title,
                    altTitle = altTitle,
                    year = year,
                    widthFraction = HeroLogoWidthFraction,
                    color = captionColor,
                )
            }
        }
        if (!layout.split) DetailHeroInfoBlock(
            certifications = detail,
            ratings = ratings,
            metaTail = metaTail,
            descriptionText = descriptionText,
            descriptionExpanded = descriptionExpanded,
            onToggleDescription = { descriptionExpanded = !descriptionExpanded },
            onPlay = onPlay,
            collected = collected,
            onCollect = onCollect,
            followed = followed,
            onMusic = onMusic,
            onCast = onCast,
            onFollow = onFollow,
            onMatch = onMatch,
            captionColor = captionColor,
            modifier = Modifier.fillMaxWidth().wrapContentWidth().widthIn(max = if (layout.tablet) 740.dp else androidx.compose.ui.unit.Dp.Infinity).padding(
                start = HeroContentHorizontalPadding,
                end = HeroContentHorizontalPadding,
                top = HeroContentTopPadding,
                bottom = HeroContentBottomPadding,
            ),
        )
    }
}

@Composable
private fun DetailHeroTopActions(
    collected: Boolean,
    onBack: () -> Unit,
    onCollect: () -> Unit,
    fallbackColor: Color,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (adaptive().split) {
            androidx.compose.material3.IconButton(onClick = onBack, modifier = Modifier.background(Color.Black.copy(.25f), CircleShape)) {
                Icon(painterResource(R.drawable.ic_arrow_left), stringResource(R.string.common_back), tint = Color.White, modifier = Modifier.size(22.dp))
            }
        }
        com.github.avbox.osc.ui.components.PosterSoundButton()
        Spacer(Modifier.weight(1f))
        com.github.avbox.osc.ui.components.PosterModeSelector()

    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DetailHeroInfoBlock(
    certifications: com.github.avbox.osc.bean.TmdbDetail?,
    ratings: Map<String, Double>,
    metaTail: String,
    descriptionText: String?,
    descriptionExpanded: Boolean,
    onToggleDescription: () -> Unit,
    onPlay: () -> Unit,
    collected: Boolean,
    onCollect: () -> Unit,
    followed: Boolean,
    onMusic: () -> Unit,
    onCast: () -> Unit,
    onFollow: () -> Unit,
    onMatch: () -> Unit,
    captionColor: Color,
    flat: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize()
            .clipToBounds(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        @Composable fun information() {
        if (metaTail.isNotEmpty()) {
            Text(
                text = metaTail,
                color = captionColor,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                textAlign = TextAlign.Center,
            )
        }
        DetailRatingBadges(ratings, captionColor, alwaysShowDouban = false, compact = true)
        AgeCertificationBadge(certifications, captionColor)
        if (!descriptionText.isNullOrEmpty()) {
            DetailHeroDescription(
                text = descriptionText,
                expanded = descriptionExpanded,
                onToggle = onToggleDescription,
                color = captionColor,
                flat = flat,
            )
        }
        }
        @Composable fun actions() {
            val tablet = adaptive().tablet
            @Composable fun play(playModifier: Modifier) {
        val playInteraction = remember { MutableInteractionSource() }
        Button(
            onClick = onPlay,
            modifier = playModifier.height(48.dp)
                .pressScale(playInteraction, PLAYER_PRESS_SCALE),
            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
            elevation = ButtonDefaults.buttonElevation(),
            shapes = PressMorphButtonShapes,
            contentPadding = PaddingValues(horizontal = 4.dp),
            interactionSource = playInteraction,
        ) {
            Image(
                painter = painterResource(R.drawable.player_ic_play),
                contentDescription = null,
                colorFilter = ColorFilter.tint(Color.Black),
                modifier = Modifier.size(22.dp),
            )
            Text(
                text = stringResource(R.string.common_play),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color.Black,
                modifier = Modifier.padding(start = 6.dp),
            )
        }
            }
            @Composable fun shortcuts(buttonModifier: Modifier) {
                DetailActionRow(
                    followed = followed,
                    collected = collected,
                    onCollect = onCollect,
                    onMusic = onMusic,
                    onCast = onCast,
                    onFollow = onFollow,
                    onMatch = onMatch,
                    modifier = buttonModifier,
                )
            }
            val container = Modifier.fillMaxWidth().padding(top = HeroActionSpacing)
            if (tablet) {
                Column(container, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    play(Modifier.fillMaxWidth())
                    shortcuts(Modifier.fillMaxWidth())
                }
            } else {
                Row(container, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    play(Modifier.weight(.82f))
                    shortcuts(Modifier.weight(1f))
                }
            }
        }
        information()
        actions()
    }
}

@Composable
internal fun DetailActionRow(
    collected: Boolean,
    onCollect: () -> Unit,
    followed: Boolean,
    onMusic: () -> Unit,
    onCast: () -> Unit,
    onFollow: () -> Unit,
    onMatch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val labels = listOf(R.string.tablet_match_search, R.string.detail_short_music, if (collected) R.string.detail_uncollect else R.string.detail_collect, R.string.tab_following)
    val icons = listOf(R.drawable.ic_home_search, R.drawable.ic_detail_music_player, if (collected) R.drawable.ic_tab_collect_filled else R.drawable.ic_tab_collect, R.drawable.ic_tab_following)
    val actions = listOf(onMatch, onMusic, onCollect, onFollow)
    val ink = if (com.github.avbox.osc.util.HomeSettings.whiteText.collectAsState().value) Color.White else Color.Black
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        labels.forEachIndexed { index, label ->
            Box(
                Modifier.weight(1f).height(48.dp)
                    .playerPressEffect(onTap = actions[index]),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(icons[index]), stringResource(label), tint = if ((index == 2 && collected) || (index == 3 && followed)) Color(0xFFFFB648) else ink, modifier = Modifier.size(22.dp))
            }
        }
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
private fun HeroCircleButton(
    iconRes: Int,
    contentDescription: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(HeroCircleButtonSize)
            .playerPressEffect(onTap = onClick)
            .detailFrostedSurface(CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(24.dp),
        )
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
                onSuccess = { ready = true },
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
        fontWeight = FontWeight(800),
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
    flat: Boolean,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        fontSize = 13.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Normal,
        color = color.copy(alpha = HeroDescriptionAlpha),
        textAlign = if (flat) TextAlign.Center else TextAlign.Start,
        maxLines = if (expanded) Int.MAX_VALUE else HeroDescriptionCollapsedLines,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth(if (flat) HeroFlatDescriptionWidthFraction else 1f)
            .padding(top = HeroDescriptionSpacing)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onToggle),
    )
}

@Composable
private fun heroCaptionColor(): Color =
    if (AppThemeState.isDark(isSystemInDarkTheme())) {
        Color.White
    } else {
        Color.Black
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
    Box(modifier) {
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
    val selectedPath = chosen?.takeIf { it.first == selectionKey }?.second?.takeIf { it.isNotEmpty() }
    var selectionOpen by remember(title, year) { mutableStateOf(false) }

    val heroKey = remember(title, altTitle, year, epoch) { listOf<Any?>(title, altTitle, year, epoch) }
    LaunchedEffect(vm, source, title, altTitle, year, epoch) {
        vm.ensureTmdbPosterPath(title, altTitle, year)
        when (source) {
            HeroImageSource.POSTER -> vm.ensureTmdbHeroImages(title, altTitle, year)
            HeroImageSource.BACKDROP -> vm.ensureTmdbHeroBackdrops(title, altTitle, year)
            HeroImageSource.NONE -> Unit
        }
    }
    LaunchedEffect(selectionOpen, source, tmdbActive, title, altTitle, year) {
        if (selectionOpen && source == HeroImageSource.NONE && tmdbActive) vm.ensureTmdbHeroImages(title, altTitle, year)
    }
    val selectionModifier = modifier.combinedClickable(onClick = {}, onLongClick = { if (tmdbActive) selectionOpen = true })
    val posterState by vm.tmdbHeroImages.collectAsState()
    val backdropState by vm.tmdbHeroBackdrops.collectAsState()
    val posterPathState by vm.tmdbPosterPath.collectAsState()
    val images = when (source) {
        HeroImageSource.POSTER -> posterState?.takeIf { it.key == heroKey }?.paths
        HeroImageSource.BACKDROP -> backdropState?.takeIf { it.key == heroKey }?.paths
        HeroImageSource.NONE -> posterState?.takeIf { it.key == heroKey }?.paths
    }
    val urls = remember(images, source, sizes) { heroUrls(images, source, sizes) }
    if (selectionOpen) {
        var choiceBackdrop by remember { mutableStateOf(wide) }
        var choiceLanguage by remember { mutableIntStateOf(0) }
        var choiceSeason by remember { mutableStateOf<Int?>(null) }
        val choices by vm.posterChoices.collectAsState()
        LaunchedEffect(detail?.tmdbId, detail?.mediaType, choiceSeason) {
            vm.loadPosterChoices(detail?.mediaType, detail?.tmdbId ?: 0, choiceSeason)
        }
        val filtered = choices.filter { choice ->
            choice.backdrop == choiceBackdrop && when (choiceLanguage) {
                1 -> choice.language == null
                2 -> choice.language == "zh"
                3 -> detail?.originalLanguage != null && choice.language == detail?.originalLanguage
                else -> true
            }
        }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { selectionOpen = false },
            title = { Text(stringResource(R.string.detail_poster_choose)) },
            text = {
                androidx.compose.foundation.lazy.LazyColumn(Modifier.height(400.dp)) {
                    item {
                        androidx.compose.foundation.layout.Row {
                            listOf(R.string.poster_portrait, R.string.poster_backdrop).forEachIndexed { index, label ->
                                androidx.compose.material3.TextButton(onClick = { choiceBackdrop = index == 1; choiceSeason = null }) {
                                    Text((if (choiceBackdrop == (index == 1)) "✓ " else "") + stringResource(label))
                                }
                            }
                        }
                    }
                    item {
                        listOf(R.string.poster_language_all, R.string.poster_textless, R.string.poster_chinese, R.string.poster_original).forEachIndexed { index, label ->
                            androidx.compose.material3.TextButton(onClick = { choiceLanguage = index }) {
                                Text((if (choiceLanguage == index) "✓ " else "") + stringResource(label))
                            }
                        }
                    }
                    if (detail?.mediaType == "tv" && !choiceBackdrop) item {
                        androidx.compose.material3.TextButton(onClick = { choiceSeason = null }) {
                            Text((if (choiceSeason == null) "✓ " else "") + stringResource(R.string.poster_series))
                        }
                        detail?.seasons?.forEach { season ->
                            androidx.compose.material3.TextButton(onClick = { choiceSeason = season.seasonNumber }) {
                                Text((if (choiceSeason == season.seasonNumber) "✓ " else "") + stringResource(R.string.poster_season, season.seasonNumber))
                            }
                        }
                    }
                    if (filtered.isEmpty()) item { Text(stringResource(R.string.poster_no_matching)) }
                    items(filtered.size) { item ->
                        val choice = filtered[item]
                        androidx.compose.material3.TextButton(onClick = {
                            vm.chooseCustomHeroPoster(detail?.mediaType, detail?.tmdbId ?: 0, choiceBackdrop, choice.path)
                            selectionOpen = false
                        }) {
                            coil3.compose.AsyncImage(model = tmdbUrlOf(choice.path, if (choiceBackdrop) sizes.backdrop else sizes.poster), contentDescription = null, modifier = Modifier.size(72.dp))
                            Text((if (selectedPath == choice.path) "✓ " else "") + "${item + 1}")
                        }
                    }
                }
            },
            confirmButton = { androidx.compose.material3.TextButton(onClick = {
                vm.chooseCustomHeroPoster(detail?.mediaType, detail?.tmdbId ?: 0, choiceBackdrop, "")
                selectionOpen = false
            }) { Text(stringResource(R.string.detail_poster_reset)) } },
        )
    }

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
        val fixedUrl = fixedPath?.takeIf { it.isNotEmpty() }?.let { tmdbUrlOf(it, sizes.poster) }
        LaunchedEffect(fixedUrl, picture) {
            val url = fixedUrl ?: picture
            if (!url.isNullOrEmpty()) onBackdropPic(url)
        }
        if (resolving && !waitExpired && picture.isNullOrBlank() && entry?.image == null) {
            DetailHeroPosterLoading(modifier)
            return
        }
        VodPoster(
            name = title,
            pic = picture,
            size = sizes.poster,
            entryImage = remember(title, picture, fixedUrl, entry) { entry?.image },
            visibleHero = true,
            year = year,
            altName = altTitle,
            tmdbPath = fixedPath,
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
    var index by remember(title, urls) { mutableIntStateOf(seedIndex) }
    if (selectedPath == null && style == TmdbPosterStyle.Roll && urls.size > 1 && !paused) {
        val lifecycleOwner = LocalLifecycleOwner.current
        LaunchedEffect(lifecycleOwner, urls) {
            lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    delay(HERO_ROLL_INTERVAL_MS)
                    index = (index + 1) % urls.size
                }
            }
        }
    }
    val context = LocalPlatformContext.current
    androidx.compose.runtime.DisposableEffect(context, index, urls, paused, style) {
        val disposable = if (!paused && style == TmdbPosterStyle.Roll && urls.size > 1) {
            val request = ImageRequest.Builder(context).data(urls[(index + 1) % urls.size]).build()
            SingletonImageLoader.get(context).enqueue(request)
        } else null
        onDispose { disposable?.dispose() }
    }
    val displayUrls = selectedPath?.let { listOf(tmdbUrlOf(it, if (wide) sizes.backdrop else sizes.poster)) } ?: urls
    val pageCount = if (displayUrls.size > 1) Int.MAX_VALUE else 1
    val initialPage = if (displayUrls.size > 1) (Int.MAX_VALUE / 2 / displayUrls.size) * displayUrls.size + seedIndex else 0
    val pager = androidx.compose.foundation.pager.rememberPagerState(initialPage = initialPage) { pageCount }
    var previousAutoIndex by remember(displayUrls) { mutableIntStateOf(index) }
    LaunchedEffect(index, displayUrls) {
        if (previousAutoIndex == index) return@LaunchedEffect
        previousAutoIndex = index
        if (selectedPath == null && style == TmdbPosterStyle.Roll && displayUrls.size > 1 && !pager.isScrollInProgress) {
            val next = pager.currentPage + 1
            if (next < pageCount) pager.animateScrollToPage(next)
        }
    }
    LaunchedEffect(pager.settledPage, displayUrls) {
        onBackdropPic(displayUrls[pager.settledPage % displayUrls.size])
    }
    var seedDelivered by remember(title, urls) { mutableStateOf(false) }
    androidx.compose.foundation.pager.HorizontalPager(
        state = pager,
        beyondViewportPageCount = 1,
        key = { it },
        modifier = selectionModifier,
    ) { page ->
        VodPoster(
            name = title,
            pic = picture,
            preferredUrl = displayUrls[page % displayUrls.size],
            entryImage = remember(displayUrls, page, entry) { if (page == pager.currentPage) entry?.image else null },
            tabletHero = adaptive().tablet,
            imageAlignment = if (wide) Alignment.Center else Alignment.TopCenter,
            fadeImage = false,
            size = PosterSize.LARGE,
            resolveTmdb = false,
            modifier = Modifier.fillMaxSize().posterParallax(pager, page),
            onImage = { image -> if (!seedDelivered && page == pager.settledPage) { seedDelivered = true; onImage(image) } },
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
