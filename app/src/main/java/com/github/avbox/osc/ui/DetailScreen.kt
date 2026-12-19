@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.github.avbox.osc.ui

import android.content.res.Configuration
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.github.avbox.osc.R
import com.github.avbox.osc.util.TmdbImages
import com.github.avbox.osc.player.state.PlayerUiState
import com.github.avbox.osc.ui.player.CastSheet
import com.github.avbox.osc.ui.components.HomeBackdrop
import com.github.avbox.osc.ui.components.ImagePalette
import com.github.avbox.osc.ui.components.LoadState
import com.github.avbox.osc.ui.components.LoadStateBox
import com.github.avbox.osc.ui.components.LocalTopBarGlassBackdrop
import com.github.avbox.osc.ui.components.PosterBackdrop
import com.github.avbox.osc.ui.components.VodCardMenu
import com.github.avbox.osc.ui.components.rememberVodCardMenuState
import com.github.avbox.osc.ui.theme.AppThemeState
import com.github.avbox.osc.ui.settings.UiSettingsState
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.github.avbox.osc.ui.page.jumpToSearch

private const val EntrySlideDurationMs = 300
private const val ContentSlideRatio = 0.2f

private const val FlatScrollScrimAlpha = 0.45f

private val FlatPageScrimStops = arrayOf(
    0f to Color.Black.copy(alpha = 0.05f),
    0.45f to Color.Black.copy(alpha = 0.28f),
    0.75f to Color.Black.copy(alpha = 0.48f),
    1f to Color.Black.copy(alpha = 0.62f),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(activity: DetailActivity, vm: DetailViewModel) {
    val menuContext = LocalContext.current
    val dual by com.github.avbox.osc.util.HomeSettings.dualAtmosphere.collectAsState()
    val pageState by vm.pageState.collectAsState()
    val full by vm.fullScreen.collectAsState()
    val rotating by vm.rotating.collectAsState()
    val inlinePlayback by vm.inlinePlayback.collectAsState()
    val playSignal by vm.playSignal.collectAsState()
    val enteringFullscreen by vm.enteringFullscreen.collectAsState()
    val exitingFullscreen by vm.exitingFullscreen.collectAsState()
    val vodMenu = rememberVodCardMenuState(
        lookupCollected = vm::isVideoCollected,
        onCollectToggle = vm::toggleVideoCollect,
    )

    val listState = rememberLazyListState()
    val density = LocalDensity.current
    val heroFadePx = with(density) { HeroScrollFadeDistance.roundToPx() }
    val heroProgress by remember(listState, heroFadePx) {
        derivedStateOf {
            heroScrollProgress(
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
                heroFadePx,
            )
        }
    }
    val heroGone by remember(listState) {
        derivedStateOf { listState.firstVisibleItemIndex > 0 }
    }
    val configuration = LocalConfiguration.current
    val layout = adaptive()
    val flatHero = !layout.tablet && flatHeroLayout(
        configuration.smallestScreenWidthDp,
        configuration.screenWidthDp,
        configuration.screenHeightDp,
    )

    val isLandscapeNow = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val fullBox = DetailFullScreenFrame.fullBox(rotating, full, isLandscapeNow)
    val inTransition = enteringFullscreen || exitingFullscreen
    var slideWidthPx by remember { mutableFloatStateOf(0f) }

    val container = activity.playContainer
    val inlinePlayer = inlinePlayback && !full && !fullBox && !inTransition && (!isLandscapeNow || layout.tablet)
    val inPictureInPicture = activity.isPictureInPictureUi
    val splitPlayer = inlinePlayer && layout.split && !inPictureInPicture
    val open = androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(true) }
    val fraction = if (splitPlayer && open.value) .62f else 1f
    LaunchedEffect(heroGone, flatHero, inlinePlayer) {
        activity.setStatusBarIconsLight(heroGone && !flatHero && !inlinePlayer)
    }
    val vodUi by vm.vodUi.collectAsState()
    val titleInfo = vodUi?.info
    val logoPath by vm.tmdbLogoPath.collectAsState()
    val logoEpoch by TmdbImages.configEpoch.collectAsState()
    LaunchedEffect(vm, titleInfo?.name, titleInfo?.en, titleInfo?.year, logoEpoch) {
        if (titleInfo != null) vm.ensureTmdbLogo(titleInfo.name, titleInfo.en, titleInfo.year)
    }
    LaunchedEffect(inlinePlayback) {
        if (inlinePlayback) listState.scrollToItem(0)
    }
    
    val scope = rememberCoroutineScope()
    var backdropPic by remember { mutableStateOf("") }
    var backdropSeed by remember { mutableStateOf<Int?>(null) }
    val pendingPic = vm.pendingPicture
    val backdropSource = backdropPic.ifEmpty { pendingPic }
    val backdropSeedArgb = backdropSeed ?: HomeBackdrop.seedOf(pendingPic)
    val darkTheme = AppThemeState.isDark(isSystemInDarkTheme()) || flatHero
    val schemeSeed = backdropSeedArgb ?: if (flatHero) AppThemeState.config.seedArgb else null
    val colorScheme = schemeSeed?.let { argb ->
        remember(argb, darkTheme) {
            AppThemeState.customScheme(argb, darkTheme, AppThemeState.config.style)
        }
    } ?: MaterialTheme.colorScheme

    LaunchedEffect(pageState) {
        if (pageState is DetailViewModel.PageState.Loading) {
            backdropPic = ""
            backdropSeed = null
        }
    }

    LaunchedEffect(pageState) {
        if (pageState is DetailViewModel.PageState.Ready) {
            withFrameNanos { }
            withFrameNanos { }
            activity.preheatWebView()
        }
    }

    LaunchedEffect(full, playSignal) {
        if (activity.playContainer == null && (full || playSignal > 0)) activity.ensurePlayContainer()
    }

    LaunchedEffect(vm) {
        vm.playbackCommands.collect { command ->
            val c = activity.playContainer ?: return@collect
            when (command) {
                is PlaybackCommand.StopForContentSwitch -> c.stopForContentSwitch()
                is PlaybackCommand.StopForSourceSwitch -> c.stopForSourceSwitch(command.tip)
                is PlaybackCommand.ClearSourceSwitchTip -> c.clearSourceSwitchTip()
                is PlaybackCommand.SetEpisodeSheetOpen -> c.setEpisodeSheetOpen(command.open)
                is PlaybackCommand.SelectQuality -> c.selectQuality(command.position)
            }
        }
    }

    LaunchedEffect(playSignal) {
        if (playSignal > 0) activity.playCurrent()
    }

    var musicWatch by remember { mutableStateOf(false) }
    var musicArmed by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { musicWatch = true }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { musicWatch = false }
    LaunchedEffect(playSignal) {
        if (playSignal > 0) musicArmed = true
    }
    LaunchedEffect(musicWatch, musicArmed) {
        if (!musicWatch || !musicArmed) return@LaunchedEffect
        while (musicArmed) {
            snapshotFlow {
                activity.playContainer?.uiState()?.playState to UiSettingsState.config.musicAutoOpenPage
            }
                .filter { (_, enabled) -> enabled }
                .first { activity.musicPlaybackDetected() }
            if (activity.handOffToMusicPlayer()) {
                musicArmed = false
            } else {
                delay(300)
            }
        }
    }

    val slideAnim = remember { Animatable(0f) }

    fun slideProgress(): Float = if (inTransition) slideAnim.value else if (full) 1f else 0f

    LaunchedEffect(enteringFullscreen, exitingFullscreen) {
        when {
            exitingFullscreen -> {
                slideAnim.animateTo(0f, tween(EntrySlideDurationMs, easing = FastOutSlowInEasing))
                try {
                    vm.onExitSlideFinished()
                } finally {
                    activity.settleRotationAfterExit()
                }
            }

            enteringFullscreen -> {
                activity.settleRotationAfterExit()
                slideAnim.animateTo(1f, tween(EntrySlideDurationMs, easing = FastOutSlowInEasing))
                vm.onEntrySlideFinished()
            }
        }
    }

    LaunchedEffect(inTransition, container) {
        activity.setPlayerTouchBlocked(inTransition)
    }

    LaunchedEffect(full) {
        activity.applyFullscreen(full)
    }

    LaunchedEffect(Unit) {
        vm.toastEvent.collect { message ->
            Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
        }
    }


    val pageBackdrop = rememberLayerBackdrop(onDraw = { drawContent() })
    MaterialTheme(colorScheme = colorScheme) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { slideWidthPx = it.width.toFloat() }
                .background(MaterialTheme.colorScheme.surface),
        ) {
            if (!inPictureInPicture && flatHero) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Box(modifier = Modifier.fillMaxSize().layerBackdrop(pageBackdrop)) {
                        val info = vm.vodInfo
                        if (info != null) {
                            DetailHeroPoster(
                                vm = vm,
                                title = info.name ?: "TVBox",
                                altTitle = info.en,
                                picture = info.pic,
                                year = info.year,
                                onImage = { image ->
                                    scope.launch {
                                        val seed = withContext(Dispatchers.Default) { ImagePalette.seedOf(image) }
                                        if (seed != null && backdropSeed == null) backdropSeed = seed
                                    }
                                },
                                onBackdropPic = { backdropPic = it },
                                paused = full,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Brush.verticalGradient(*FlatPageScrimStops)),
                        )
                    }
                    FlatScrollScrim(progress = { heroProgress })
                }
            } else if (!inPictureInPicture) {
                if (dual && com.github.avbox.osc.ui.components.homeHeroBackdropSupported) {
                    com.github.avbox.osc.ui.components.AmbientPoster(
                        pic = backdropSource,
                        fallback = pendingPic,
                        modifier = Modifier.layerBackdrop(pageBackdrop),
                    ) { image ->
                        if (backdropSeed == null) scope.launch {
                            val seed = withContext(Dispatchers.Default) { ImagePalette.seedOf(image) }
                            if (seed != null && backdropSeed == null) backdropSeed = seed
                        }
                    }
                } else PosterBackdrop(
                    pic = backdropSource,
                    modifier = Modifier.layerBackdrop(pageBackdrop),
                    surfaceOpacity = 0.64f,
                    onImage = { image ->
                        scope.launch {
                            val seed = withContext(Dispatchers.Default) { ImagePalette.seedOf(image) }
                            if (seed != null && backdropSeed == null) backdropSeed = seed
                        }
                    },
                )
            }

            if (!inPictureInPicture) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .offset {
                        IntOffset((-slideProgress() * slideWidthPx * ContentSlideRatio).toInt(), 0)
                    },
            ) {
                if (!fullBox || exitingFullscreen) {
                    when (val state = pageState) {
                        is DetailViewModel.PageState.Loading -> {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                ContainedLoadingIndicator(Modifier.size(64.dp))
                            }
                        }

                        is DetailViewModel.PageState.Empty -> {
                            Column(modifier = Modifier.fillMaxSize()) {
                                LoadStateBox(
                                    state = LoadState.Empty,
                                    emptyText = state.msg ?: stringResource(R.string.detail_empty_source),
                                    errorText = "",
                                    retryText = "",
                                    modifier = Modifier.weight(1f),
                                )
                                androidx.compose.material3.TextButton(onClick = { vm.retry() }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                                    androidx.compose.material3.Text("重试")
                                }
                                SourceSection(vm, currentSourceName = null)
                            }
                        }

                        is DetailViewModel.PageState.Ready -> {
                            CompositionLocalProvider(LocalTopBarGlassBackdrop provides pageBackdrop) {
                                Column(Modifier.padding(start = if (splitPlayer) configuration.screenWidthDp.dp * .62f else 0.dp)) {
                                if (inlinePlayer && !splitPlayer) {
                                    Box(Modifier.fillMaxWidth().background(Color.Black).statusBarsPadding().aspectRatio(16f / 9f))
                                }
                                DetailContent(
                                    activity = activity,
                                    vm = vm,
                                    listState = listState,
                                    inlinePlayback = inlinePlayer,
                                    onPosterPic = { backdropPic = it },
                                    onSeed = { argb -> if (argb != null) backdropSeed = argb },
                                )
                                }
                            }
                        }
                    }
                }
                if (!inlinePlayer && (!fullBox || exitingFullscreen)) {
                    DetailTopScrim(
                        modifier = Modifier.align(Alignment.TopCenter),
                        alpha = if (flatHero) 1f else 1f - heroProgress,
                    )
                }
            }
            }

            val playerContainer = container
            if (playerContainer != null) {
                Box(
                    modifier = Modifier
                        .then(if (inlinePlayer && !inPictureInPicture) {
                            if (splitPlayer) Modifier.fillMaxWidth(fraction).fillMaxHeight().background(Color.Black).statusBarsPadding() else Modifier.fillMaxWidth().background(Color.Black).statusBarsPadding().aspectRatio(16f / 9f)
                        } else Modifier.fillMaxSize())
                        .offset {
                            IntOffset(if (inPictureInPicture || inlinePlayer) 0 else ((1f - slideProgress()) * slideWidthPx).toInt(), 0)
                        },
                ) {
                    AndroidView(
                        factory = { playerContainer },
                        update = { player ->
                            player.uiState()?.let { state ->
                                state.featureTitle = titleInfo?.name.orEmpty()
                                state.featureLogoUrl = logoPath?.takeIf { it.isNotBlank() }?.let(TmdbImages::logoUrl)
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (!inPictureInPicture && PlaybackRatings.enabled) {
                        val metadata by vm.tmdbDetail.collectAsState()
                        val state = playerContainer.uiState()
                        PlaybackRatingOverlay(
                            listOf(titleInfo?.sourceKey, titleInfo?.id, titleInfo?.playFlag, titleInfo?.playIndex),
                            state.playState, vodRating(metadata?.certifications.orEmpty(),
                                metadata?.ageHint, metadata?.genres.orEmpty()),
                            state.controlsVisible
                        )
                    }
                }
            }

            if (fullBox && !inPictureInPicture && container != null) {
                Box(Modifier.align(Alignment.BottomEnd).padding(end = 24.dp, bottom = 110.dp)) {
                    DetailSkipPrompt(vm, container)
                }
            }
            if (splitPlayer) {
                androidx.compose.material3.FilledTonalButton(
                    onClick = { open.value = !open.value },
                    modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(8.dp)
                ) { androidx.compose.material3.Text(if (open.value) "收起" else "选集") }
            }
            if (!inPictureInPicture) container?.uiState()?.let { PlayerCastOverlay(it) }

            if (!inPictureInPicture && inTransition) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    awaitPointerEvent().changes.forEach { it.consume() }
                                }
                            }
                        },
                )
            }
        }

        if (!inPictureInPicture) {
            EpisodeSheet(vm, slideFromEnd = fullBox && isLandscapeNow, showQuality = full, poster = backdropSource)
            VodCardMenu(vodMenu) { menuContext.jumpToSearch(it) }
        }
    }
}

@Composable
private fun PlayerCastOverlay(state: PlayerUiState) {
    state.castSheet?.let { sheet ->
        CastSheet(sheet) { state.dismissCastSheet() }
    }
}

@Composable
private fun FlatScrollScrim(progress: () -> Float) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Color.Black.copy(
                    alpha = FlatScrollScrimAlpha * progress().coerceIn(0f, 1f),
                ),
            ),
    )
}

@Composable
private fun DetailSkipPrompt(vm: DetailViewModel, container: com.github.avbox.osc.ui.player.PlayContainer) {
    val state = container.uiState()
    val vod by vm.vodUi.collectAsState()
    val detail by vm.tmdbDetail.collectAsState()
    val info = vod?.info
    val duration = state.duration
    val settings by com.github.avbox.osc.util.SmartSkipSettings.config.collectAsState()
    var segments by remember { mutableStateOf(emptyList<com.github.avbox.osc.player.SkipSegment>()) }
    var dismissed by remember { mutableStateOf(emptySet<com.github.avbox.osc.player.SkipSegment>()) }
    LaunchedEffect(info?.id, info?.sourceKey, info?.playFlag, info?.playIndex, detail?.tmdbId, duration, settings.intro, settings.outro) {
        segments = emptyList()
        dismissed = emptySet()
        if (duration > 0 && (settings.intro || settings.outro)) segments = vm.resolveSkipSegments(duration.toLong()).filter {
            if (it.kind == com.github.avbox.osc.player.SkipSegmentKind.INTRO) settings.intro else settings.outro
        }
    }
    LaunchedEffect(segments, duration) {
        container.updateSkipMarkers(if (duration > 0) segments.map { it.startMs.toFloat() / duration to it.endMs.toFloat() / duration } else emptyList())
    }
    androidx.compose.runtime.DisposableEffect(container) {
        onDispose { container.updateSkipMarkers(emptyList()) }
    }
    val active = com.github.avbox.osc.player.SkipSegmentPolicy.active(segments, state.position.toLong())
    val automatic = active?.let { if (it.kind == com.github.avbox.osc.player.SkipSegmentKind.INTRO) settings.autoIntro else settings.autoOutro } == true
    LaunchedEffect(active, automatic, state.playState) {
        if (active != null && automatic && active !in dismissed && state.playState == com.github.avbox.osc.player.core.PlayState.PLAYING) {
            dismissed = dismissed + active
            container.seekFromMediaSession(active.endMs)
        }
    }
    if (active != null && !automatic && settings.prompts && active !in dismissed && !state.locked && !state.overlayPanelOpen) {
        val progress = ((state.position.toLong() - active.startMs).toFloat() /
            (active.endMs - active.startMs).coerceAtLeast(1L)).coerceIn(0f, 1f)
        val fill by androidx.compose.animation.core.animateFloatAsState(
            targetValue = progress,
            animationSpec = androidx.compose.animation.core.tween(220),
            label = "skipProgress",
        )
        androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Surface(
                onClick = { container.seekFromMediaSession(active.endMs) },
                shape = androidx.compose.foundation.shape.CircleShape,
                color = Color.Black.copy(alpha = .58f),
            ) {
                Box(Modifier.drawBehind {
                    drawRect(Color.White.copy(alpha = .24f), size = size.copy(width = size.width * fill))
                }.padding(horizontal = 24.dp, vertical = 13.dp), contentAlignment = Alignment.Center) {
                    androidx.compose.material3.Text(
                        stringResource(if (active.kind == com.github.avbox.osc.player.SkipSegmentKind.INTRO) R.string.player_skip_intro else R.string.player_skip_outro),
                        color = Color.White, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            androidx.compose.material3.IconButton(onClick = { dismissed = dismissed + active }) {
                Box(Modifier.size(32.dp).background(Color.Black.copy(alpha = .58f), androidx.compose.foundation.shape.CircleShape),
                    contentAlignment = Alignment.Center) {
                    androidx.compose.material3.Icon(
                        androidx.compose.ui.res.painterResource(R.drawable.player_ic_close),
                        stringResource(R.string.player_skip_dismiss), Modifier.size(18.dp), tint = Color.White,
                    )
                }
            }
        }
    }
}
