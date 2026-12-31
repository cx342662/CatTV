@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.github.avbox.osc.ui

import android.content.res.Configuration
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import com.github.avbox.osc.player.state.PlayerLogoPosition
import com.github.avbox.osc.player.state.PlayerUiState
import com.github.avbox.osc.player.state.PlaybackSettingsState
import com.github.avbox.osc.ui.player.CastSheet
import com.github.avbox.osc.ui.player.PlayContainer
import com.github.avbox.osc.ui.player.PlayerSkipOverlay
import com.github.avbox.osc.util.SmartSkipSettings
import com.github.avbox.osc.ui.components.HomeBackdrop
import com.github.avbox.osc.ui.components.ImagePalette
import com.github.avbox.osc.ui.components.LoadState
import com.github.avbox.osc.ui.components.LoadStateBox
import com.github.avbox.osc.ui.components.LocalTopBarGlassBackdrop
import com.github.avbox.osc.ui.components.PosterBackdrop
import com.github.avbox.osc.ui.components.VodCardMenu
import com.github.avbox.osc.ui.components.rememberVodCardMenuState
import com.github.avbox.osc.ui.theme.AppThemeState
import com.github.avbox.osc.player.core.PlayState
import com.github.avbox.osc.ui.settings.UiSettingsState
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.github.avbox.osc.ui.page.jumpToSearch

private const val EntrySlideDurationMs = 300
private const val ContentSlideRatio = 0.2f

private const val FlatScrollScrimAlpha = 0.45f

private data class AudioProbeState(
    val state: PlayState?,
    val failed: Boolean,
    val enabled: Boolean,
    val resolving: Boolean,
) {
    val revealPlayer get() = DetailPlaybackPolicy.revealPlayer(state, failed, enabled, resolving)
}

private fun DetailActivity.audioProbeState(): AudioProbeState {
    val player = playContainer
    val ui = player?.uiState()
    // Tip changes are posted to the main thread, so check ownership even before the loading tip arrives.
    val resolving = ui?.tipLoading == true ||
        (player != null && !player.ownsEngineContent() && player.scheduler.webPlayUrl().isNullOrBlank())
    return AudioProbeState(ui?.playState, ui?.tipErr == true, UiSettingsState.config.musicAutoOpenPage, resolving)
}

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
    val audioCheck = vm.audioCheck.collectAsState().value
    val playSignal = vm.playSignal.collectAsState().value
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
    val inlinePlayer = inlinePlayback && !full && !fullBox && !enteringFullscreen && (!isLandscapeNow || layout.tablet)
    val inPictureInPicture = activity.isPictureInPictureUi
    val splitPlayer = inlinePlayer && layout.split && !inPictureInPicture
    val open = androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(true) }
    val fraction = if (splitPlayer && open.value) .62f else 1f
    val target by vm.entry.collectAsState()
    val vodUi by vm.vodUi.collectAsState()
    val titleInfo = vodUi?.info
    val readyInfo = titleInfo.takeIf { pageState is DetailViewModel.PageState.Ready }
    val musicSite = remember(target, readyInfo?.sourceKey, readyInfo?.playFlag, readyInfo?.type, pageState) {
        vm.isMusicDetail(target?.sourceKey, readyInfo)
    }
    val musicPage = musicSite && UiSettingsState.config.musicAutoOpenPage && !inlinePlayer &&
        (pageState is DetailViewModel.PageState.Loading ||
            readyInfo?.let { !it.seriesMap?.get(it.playFlag).isNullOrEmpty() } == true)
    LaunchedEffect(heroGone, flatHero, inlinePlayer, musicPage) {
        activity.setStatusBarIconsLight(!musicPage && heroGone && !flatHero && !inlinePlayer)
    }
    val logoPath by vm.tmdbLogoPath.collectAsState()
    val logoEpoch by TmdbImages.configEpoch.collectAsState()
    val playerLogos = remember(logoPath, logoEpoch) { TmdbImages.logoCandidates(logoPath.orEmpty()) }
    LaunchedEffect(vm, titleInfo?.name, titleInfo?.en, titleInfo?.year, logoEpoch, musicSite) {
        if (!musicSite && titleInfo != null) vm.ensureTmdbLogo(titleInfo.name, titleInfo.en, titleInfo.year)
    }
    LaunchedEffect(inlinePlayer) {
        if (inlinePlayer) listState.scrollToItem(0)
    }
    
    val scope = rememberCoroutineScope()
    val inlineEntrance = key(target) {
        rememberInlineEntrance(
            inline = inlinePlayer,
            eligible = pageState is DetailViewModel.PageState.Ready && !isLandscapeNow && !layout.split &&
                !full && !fullBox && !inTransition && !rotating && !inPictureInPicture,
            list = listState,
        )
    }
    val wideEntry = layout.tablet || isLandscapeNow
    val sizes = com.github.avbox.osc.ui.components.rememberHeroImageSizes()
    val matchedUrl = remember(target, logoEpoch, wideEntry, sizes, pageState, musicSite) {
        if (musicSite) null else vm.entryArtwork(target, wideEntry)?.let {
            com.github.avbox.osc.ui.components.tmdbUrlOf(it, if (wideEntry) sizes.backdrop else sizes.poster)
        }
    }
    val entry = remember(target, matchedUrl) { DetailEntryPreview(target, matchedUrl) }
    var disc by remember(target) { mutableStateOf<DiscLaunch?>(null) }
    var discSignal by remember(target) { mutableStateOf(-1) }
    var backdropPic by remember(target, matchedUrl) { mutableStateOf("") }
    var backdropSeed by remember(target, matchedUrl) { mutableStateOf<Int?>(null) }
    val pendingPic = vm.pendingPicture.ifBlank { matchedUrl.orEmpty() }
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

    LaunchedEffect(full) {
        if (full && activity.playContainer == null) activity.ensurePlayContainer()
    }

    LaunchedEffect(vm) {
        vm.playbackCommands.collect { command ->
            val c = activity.playContainer ?: return@collect
            when (command) {
                is PlaybackCommand.StopForContentSwitch -> c.stopForContentSwitch()
                is PlaybackCommand.StopForSourceSwitch -> c.stopForSourceSwitch(command.tip)
                is PlaybackCommand.ClearSourceSwitchTip -> c.clearSourceSwitchTip()
                is PlaybackCommand.SourceFallbackTip -> {
                    val tip = if (command.failed) c.scheduler.terminalErrorText(command.message, playbackError = true) else command.message
                    c.setTip(tip, !command.failed, command.failed)
                }
                is PlaybackCommand.SetEpisodeSheetOpen -> c.setEpisodeSheetOpen(command.open)
                is PlaybackCommand.SelectQuality -> c.selectQuality(command.position)
            }
        }
    }

    var musicWatch by remember { mutableStateOf(false) }
    var musicArmed by remember(target) { mutableStateOf<Int?>(null) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { musicWatch = true }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { musicWatch = false }
    DetailPlayRequest(playSignal, opening = inlineEntrance != null, active = inlinePlayback || full || audioCheck != null) {
        if (vm.playSignal.value != playSignal || vm.audioCheck.value !== audioCheck) return@DetailPlayRequest
        activity.playCurrent()
        musicArmed = playSignal
    }
    LaunchedEffect(musicWatch, musicArmed, playSignal, audioCheck) {
        if (!musicWatch || musicArmed != playSignal) return@LaunchedEffect
        if (audioCheck == null && !inlinePlayback && !full) return@LaunchedEffect
        while (musicArmed == playSignal) {
            val probe = snapshotFlow { activity.audioProbeState() }.first {
                activity.musicPlaybackDetected() || (audioCheck != null && it.revealPlayer)
            }
            if (audioCheck != null && probe.enabled && !probe.failed &&
                (probe.state == PlayState.PLAYING || probe.state == PlayState.PAUSED) &&
                !activity.musicPlaybackDetected()) {
                delay(250)
                if (activity.audioProbeState() != probe) continue
            }
            if (!musicWatch || vm.playSignal.value != playSignal || vm.audioCheck.value !== audioCheck) return@LaunchedEffect
            if (audioCheck != null && !activity.musicPlaybackDetected()) {
                vm.finishAudioCheck(audioCheck, showVideo = true)
                return@LaunchedEffect
            }
            if (activity.handOffToMusicPlayer()) {
                musicArmed = null
                audioCheck?.let { vm.finishAudioCheck(it, showVideo = false) }
            } else {
                delay(300)
            }
        }
    }

    val slideAnim = remember { Animatable(0f) }

    // Keep the same video surface visible until the portrait layout has its inline slot.
    fun slideProgress(): Float = when {
        exitingFullscreen && inlinePlayback -> if (inlinePlayer) 0f else 1f
        inTransition -> slideAnim.value
        full -> 1f
        else -> 0f
    }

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

    val tilt = activity.phoneTilt
    val canRotate = (full || inlinePlayer) && !inTransition && !rotating && !inPictureInPicture &&
        pageState is DetailViewModel.PageState.Ready && container?.uiState()?.locked == false
    LaunchedEffect(tilt, canRotate, full, container) {
        if (tilt == null || !canRotate) return@LaunchedEffect
        delay(180)
        activity.applyPhoneTilt(tilt)
    }

    LaunchedEffect(Unit) {
        vm.toastEvent.collect { message ->
            Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
        }
    }


    val pageBackdrop = rememberLayerBackdrop(onDraw = { drawContent() })
    DetailLayers(entry, colorScheme, playerSheets = {
        if (!inPictureInPicture) {
            EpisodeSheet(vm, slideFromEnd = fullBox && isLandscapeNow, showQuality = full, poster = backdropSource)
        }
    }) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { slideWidthPx = it.width.toFloat() }
                .background(MaterialTheme.colorScheme.surface),
        ) {
            if (!inPictureInPicture && musicPage) {
                Box(Modifier.fillMaxSize().background(Color(0xFF150E10)))
            } else if (!inPictureInPicture && flatHero) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Box(modifier = Modifier.fillMaxSize().layerBackdrop(pageBackdrop)) {
                        val info = vm.vodInfo
                        if (info != null || (target != null && pageState is DetailViewModel.PageState.Loading)) {
                            DetailHeroPoster(
                                vm = vm,
                                title = info?.name ?: target?.title.orEmpty(),
                                altTitle = info?.en ?: target?.altTitle,
                                picture = info?.pic ?: pendingPic,
                                year = info?.year ?: target?.year ?: 0,
                                onImage = { image ->
                                    scope.launch {
                                        val seed = withContext(Dispatchers.Default) { ImagePalette.seedOf(image) }
                                        if (seed != null && backdropSeed == null) backdropSeed = seed
                                    }
                                },
                                onBackdropPic = { backdropPic = it },
                                paused = full || info == null,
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
                if (layout.split) TabletDetailShade(com.github.avbox.osc.util.HomeSettings.whiteText.collectAsState().value)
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
                    if (musicPage) {
                        val collected by vm.collected.collectAsState()
                        val lines = remember(vodUi) { readyInfo?.seriesFlags.orEmpty().mapNotNull { it.name } }
                        val tracks = remember(vodUi) {
                            readyInfo?.seriesMap?.get(readyInfo.playFlag).orEmpty().map { it.name.orEmpty() }
                        }
                        MusicArtistPage(
                            artist = readyInfo?.name.orEmpty().ifBlank { target?.title.orEmpty() },
                            artwork = readyInfo?.pic.orEmpty().ifBlank { target?.picture.orEmpty() },
                            bio = remember(readyInfo?.des) { removeHtmlTag(readyInfo?.des) },
                            tracks = tracks, currentIndex = readyInfo?.playIndex ?: -1, collected = collected,
                            onBack = { activity.onBackPressedDispatcher.onBackPressed() },
                            onPlay = { vm.onPlayRequested(DetailPlaybackEntry.PlayCapsule, layout.tablet, fromMusicPage = true) },
                            onSelect = { vm.onEpisodeClick(it, layout.tablet, fromMusicPage = true) },
                            onToggleCollect = vm::toggleCollect, onCast = activity::openCast,
                            lines = lines, lineIndex = lines.indexOf(readyInfo?.playFlag).coerceAtLeast(0),
                            onLine = { index -> lines.getOrNull(index)?.let(vm::onFlagClick) },
                            loading = readyInfo == null, listState = listState,
                        )
                    } else when (val state = pageState) {
                        is DetailViewModel.PageState.Loading -> {
                            val loading = target
                            if (loading != null && (loading.picture.isNotBlank() || loading.title.isNotBlank())) {
                                DetailEntryHero(vm, loading, flatHero, { backdropPic = it }) {
                                    activity.onBackPressedDispatcher.onBackPressed()
                                }
                            } else {
                                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    ContainedLoadingIndicator(Modifier.size(64.dp))
                                }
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
                                    if (inlinePlayer && !splitPlayer) InlinePlayerSpace(inlineEntrance)
                                    DetailContent(
                                        activity = activity,
                                        vm = vm,
                                        listState = listState,
                                        inlinePlayback = inlinePlayer,
                                        inlineEntrance = inlineEntrance,
                                        onPlay = {
                                            if (disc == null) {
                                                val playable = titleInfo?.let { !it.seriesMap?.get(it.playFlag).isNullOrEmpty() } == true
                                                if (playable && !inlinePlayback && !full && !inTransition && !inPictureInPicture && !vm.shouldCheckAudio()) {
                                                    disc = entry.discLaunch(PlaybackSettingsState.config,
                                                        playSignal, layout.tablet, isLandscapeNow,
                                                        phone = WindowSize.shouldLockPortrait(configuration.smallestScreenWidthDp))
                                                }
                                                if (disc == null) vm.onPlayRequested(DetailPlaybackEntry.PlayCapsule, layout.tablet)
                                            }
                                        },
                                        onPosterPic = { backdropPic = it },
                                        onSeed = { argb -> if (argb != null) backdropSeed = argb },
                                    )
                                }
                            }
                        }
                    }
                }
                if (!musicPage && !inlinePlayer && (!fullBox || exitingFullscreen)) {
                    DetailTopScrim(
                        modifier = Modifier.align(Alignment.TopCenter),
                        alpha = if (flatHero) 1f else 1f - heroProgress,
                    )
                }
            }
            }

            val playerContainer = container
            val showInlinePlayer = inlinePlayer && inlineEntrance == null
            if (playerContainer != null) {
                Box(
                    modifier = Modifier
                        .then(if (showInlinePlayer && !inPictureInPicture) {
                            if (splitPlayer) Modifier.fillMaxWidth(fraction).fillMaxHeight().background(Color.Black).statusBarsPadding() else Modifier.inlineVideoFrame()
                        } else Modifier.fillMaxSize())
                        .offset {
                            IntOffset(if (inPictureInPicture || showInlinePlayer) 0 else ((1f - slideProgress()) * slideWidthPx).toInt(), 0)
                        },
                ) {
                    AndroidView(
                        factory = { playerContainer },
                        update = { player ->
                            player.uiState()?.let { state ->
                                state.featureTitle = titleInfo?.name.orEmpty()
                                state.featureEpisode = titleInfo?.let { info ->
                                    val episodes = info.seriesMap?.get(info.playFlag)
                                    val episode = episodes?.getOrNull(info.playIndex) ?: return@let null
                                    episodeNumbersFor(listOf(episode)).first().takeIf { it > 0 && (episodes.size > 1 ||
                                        episode.name.orEmpty().contains("集") || episode.name.orEmpty().contains(Regex("(?i)E[P]?\\d+"))) }
                                        ?: (info.playIndex + 1).takeIf { episodes.size > 1 }
                                }
                                state.featureLogoUrls = if (titleInfo == null) emptyList() else playerLogos
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                    FilmEntrance(
                        entry, if (inlineEntrance == null && playSignal != discSignal) playSignal else 0, playerContainer.uiState(),
                        visible = !inPictureInPicture && !exitingFullscreen && (inlinePlayer || full || fullBox || enteringFullscreen),
                        settled = !inTransition && !rotating,
                        title = titleInfo?.name ?: target?.title.orEmpty(),
                        picture = backdropSource.ifBlank { titleInfo?.pic.orEmpty() },
                        logoPath = logoPath,
                        episode = titleInfo?.let { info ->
                            info.seriesMap?.get(info.playFlag)?.takeIf { it.size > 1 }
                                ?.getOrNull(info.playIndex)?.name
                        }.orEmpty(),
                        style = PlaybackSettingsState.config.posterTransition,
                        durationMs = PlaybackSettingsState.config.posterTransitionMs,
                    )
                    if (!inPictureInPicture && PlaybackRatings.enabled) {
                        val metadata by vm.tmdbDetail.collectAsState()
                        val state = playerContainer.uiState()
                        val corner = PlaybackSettingsState.config.corner
                        PlaybackRatingOverlay(
                            listOf(titleInfo?.sourceKey, titleInfo?.id, titleInfo?.playFlag, titleInfo?.playIndex),
                            state.playState, vodRating(metadata?.certifications.orEmpty(),
                                metadata?.ageHint, metadata?.genres.orEmpty()),
                            state.controlsVisible,
                            avoidRight = corner.persistentLogo && state.featureLogoUrls.isNotEmpty() &&
                                corner.logoPosition == PlayerLogoPosition.BottomRight,
                        )
                    }
                    if (inlinePlayback || full || fullBox || inTransition) {
                        DetailSkipPrompt(
                            vm, playerContainer, inlinePlayer && !splitPlayer,
                            visible = !inPictureInPicture && (fullBox || inlinePlayer) && !inTransition,
                            modifier = Modifier.align(Alignment.BottomEnd),
                        )
                    }
                }
            }

            if (splitPlayer) {
                androidx.compose.material3.FilledTonalButton(
                    onClick = { open.value = !open.value },
                    modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(8.dp)
                ) { androidx.compose.material3.Text(if (open.value) "收起" else "选集") }
            }
            if (!inPictureInPicture) container?.uiState()?.let { PlayerCastOverlay(it) }

            disc?.let { current ->
                key(current) {
                    DetailDiscOverlay(
                        current, playSignal,
                        visible = musicWatch && !inPictureInPicture && !exitingFullscreen &&
                            (playSignal == current.previousSignal || full) && pageState is DetailViewModel.PageState.Ready,
                        settled = full && !inTransition && !rotating && (!current.expectLandscape || isLandscapeNow),
                        state = container?.uiState(),
                        onPlay = {
                            if (disc !== current || !musicWatch || vm.entry.value != target ||
                                vm.playSignal.value != current.previousSignal || vm.fullScreen.value) {
                                false
                            } else {
                                vm.onPlayRequested(DetailPlaybackEntry.PlayCapsule, layout.tablet, clickedAtMs = current.clickedAtMs)
                                val accepted = vm.fullScreen.value && vm.playSignal.value == current.previousSignal + 1
                                if (accepted) discSignal = vm.playSignal.value
                                accepted
                            }
                        },
                        onFinished = { disc = null },
                    )
                }
            }

            if (!inPictureInPicture && (inTransition || inlineEntrance != null || disc?.previousSignal == playSignal || audioCheck != null)) {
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
                ) {
                    if (audioCheck != null) {
                        var showProgress by remember(audioCheck) { mutableStateOf(false) }
                        LaunchedEffect(audioCheck) {
                            delay(350)
                            showProgress = true
                        }
                        if (showProgress) {
                            LinearProgressIndicator(
                                Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding()
                            )
                        }
                    }
                }
            }
        }

        if (!inPictureInPicture) VodCardMenu(vodMenu) { menuContext.jumpToSearch(it) }
    }
}

@Composable
internal fun DetailLayers(
    entry: DetailEntryPreview,
    artworkColors: androidx.compose.material3.ColorScheme,
    playerSheets: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalDetailEntry provides entry) {
        MaterialTheme(colorScheme = artworkColors, content = content)
    }
    playerSheets()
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
private fun DetailSkipPrompt(
    vm: DetailViewModel,
    container: PlayContainer,
    compact: Boolean,
    visible: Boolean,
    modifier: Modifier,
) {
    val settings by SmartSkipSettings.config.collectAsState()
    if (!settings.intro && !settings.outro) return
    val vod by vm.vodUi.collectAsState()
    val info = vod?.info ?: return
    val detail = rememberTmdbDetail(vm, info.name, info.en, info.year)
    val episodes = info.seriesMap?.get(info.playFlag)
    val label = episodes?.getOrNull(info.playIndex)?.name
    androidx.compose.runtime.key(container, info.sourceKey, info.id, info.name, info.year, info.playFlag, info.playIndex, label) {
        PlayerSkipOverlay(
            state = container.uiState(),
            settings = settings,
            compact = compact,
            visible = visible,
            matchKey = listOf(detail?.tmdbId, detail?.imdbId, detail?.mediaType, detail?.seasons, episodes?.size,
                info.reverseSort, info.type, info.skipMetadata, settings.tvmaze),
            prepare = { vm.prepareSkip(settings.tvmaze) },
            seek = { container.seekSkipSegment(info, it) },
            undo = { container.undoSkip(info, it) },
            modifier = modifier,
        )
    }
}
