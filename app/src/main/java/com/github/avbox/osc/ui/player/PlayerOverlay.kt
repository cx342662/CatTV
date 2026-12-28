package com.github.avbox.osc.ui.player

import android.content.pm.PackageManager
import android.os.Build

import android.content.res.Configuration
import android.content.res.Resources
import android.util.TypedValue
import androidx.annotation.DimenRes
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import com.github.avbox.osc.R
import com.github.avbox.osc.player.state.ParamsChoice
import com.github.avbox.osc.player.state.PlayerActions
import com.github.avbox.osc.player.state.PlayerCorner
import com.github.avbox.osc.player.state.PlayerLogoPosition
import com.github.avbox.osc.player.state.PlayerUiState
import com.github.avbox.osc.player.state.PlaybackSettingsState
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.player.gesture.VideoGestureHandler
import com.github.avbox.osc.player.gesture.VideoGestureSession
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

@Composable
fun PlayerOverlay(
    state: PlayerUiState,
    actions: PlayerActions,
    decodeChoice: ParamsChoice,
    gestureHandler: VideoGestureHandler,
    gestureSession: (width: Int, height: Int, screenWidth: Int, downY: Float) -> VideoGestureSession,
    onTapPending: () -> Unit,
    onPictureInPicture: () -> Unit,
) {
    val shortMode = !state.locked && shortDramaModeActive(com.github.avbox.osc.player.state.PlaybackSettingsState.config.shortDramaMode, state.portraitVideo, !state.previewMode, LocalConfiguration.current.orientation == Configuration.ORIENTATION_PORTRAIT)
    var shortControls by remember { mutableStateOf(false) }
    LaunchedEffect(shortMode, state.title) { shortControls = false }
    LaunchedEffect(shortControls) { if (shortControls) { delay(4000); shortControls = false } }
    val context = LocalContext.current
    val pipSupported = remember(context) {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    }
    val pipAction = onPictureInPicture.takeIf { pipSupported }
    val screenWidthPx = context.resources.displayMetrics.widthPixels
    var pinchScale by remember { mutableStateOf<Float?>(null) }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .videoPinchLayer(
                gestureHandler, state.gestureSwitch && !state.locked && !state.previewMode && !state.overlayPanelOpen,
            ) { pinchScale = it }
            .then(if (shortMode && !state.overlayPanelOpen && !state.locked) Modifier.shortDramaGestures(
                onTap = { shortControls = !shortControls; if (shortControls && !state.controlsVisible) actions.toggleControls() },
                onEpisode = { direction ->
                    shortControls = false
                    if (state.episodeBtnVisible) { if (direction > 0) actions.onNextClicked() else actions.onPreClicked() }
                },
            ) else Modifier.videoGestureLayer(
                handler = gestureHandler,
                sessionProvider = { size, downY ->
                    val sizeW = size.width
                    val sizeH = size.height
                    if (state.overlayPanelOpen || sizeW <= 0 || sizeH <= 0) {
                        null
                    } else {
                        gestureSession(sizeW, sizeH, screenWidthPx, downY)
                    }
                },
                onTapPending = onTapPending,
            )),
    ) {
        val showControls = !shortMode || shortControls || state.overlayPanelOpen || state.tipVisible
        val corner = PlaybackSettingsState.config.corner
        val statusScale = cornerScale(maxWidth, maxHeight)
        var badgeHeight by remember { mutableIntStateOf(0) }
        val badges = playerBadgeDisplay()
        val showBadges = showControls && !state.topLeftVisible && !state.locked &&
            badges?.player == true && !badges.followControls
        val options = if (showControls && state.topRightVisible) corner.copy(clock = true, battery = true) else corner
        PlayerPinnedLogo(state, corner, badgesPx = if (showBadges) badgeHeight else 0, showControls = showControls)
        if (showControls) {
            val iconBox = playerIconBox(maxWidth - playerEdgePadding() * 2)
            // Keep the controls' own timer and visibility state intact while the video shows through a drawer.
            val drawerOpen = state.overlayPanelOpen
            PlayerTipLayer(state)
            PlayerSlideVisibility(
                visible = !drawerOpen && !state.previewMode && (state.topLeftVisible || state.topRightVisible),
                fromTop = true,
            ) {
                PlayerTopBar(state, actions, onPictureInPicture = pipAction, cornerScale = statusScale)
            }
            if (!drawerOpen && !state.previewMode && showBadges) {
                Box(Modifier.onSizeChanged { badgeHeight = it.height }) {
                    PlayerMediaBadges(state, Modifier.padding(start = playerEdgePadding()).statusBarsPadding()
                        .padding(top = 10.dp))
                }
            }
            PlayerSlideVisibility(
                visible = !drawerOpen && state.controlsVisible,
                fromTop = false,
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                PlayerBottomBar(state, actions, onPictureInPicture = pipAction)
            }
            PlayerSlideHint(state)
            PlayerSeekHint(state)
            PlayerFadeVisibility(
                visible = state.loadingVisible && !state.tipVisible,
                enterMs = PLAYER_OSD_IN_MS,
                exitMs = if (state.tipVisible) 0 else PLAYER_OSD_OUT_MS,
            ) {
                PlayerLoadingLayer(state)
            }
            PlayerNetSpeedCenter(state)
            if (!drawerOpen && !state.previewMode) PlayerSideButtons(state, actions, iconBox)
            PlayerFadeVisibility(
                visible = !drawerOpen && state.infoOsdVisible,
                enterMs = PLAYER_OSD_IN_MS,
                exitMs = PLAYER_OSD_OUT_MS,
            ) {
                PlayerInfoOsd(state, actions, maxWidth)
            }
            PlayerSpeedBoostHint(state)

            state.selectDialog?.let { dialogState ->
                PlayerSelectDialog(
                    dialogState = dialogState,
                    onDismiss = state::dismissSelectDialog,
                )
            }

            state.paramsSheet?.let { sheet ->
                PlayerParamsSheet(
                    sheet = sheet,
                    skipLookup = state.skipLookup,
                    corner = corner,
                    updateCorner = PlaybackSettingsState::updateCorner,
                    decodeChoice = decodeChoice,
                    tab = state.paramsTab,
                    onTabSelected = state::selectParamsTab,
                    osdVisible = state.infoOsdVisible,
                    onToggleOsd = actions::onInfoOsdClicked,
                    onDismiss = state::dismissParamsSheet,
                    onSubtitle = if (cinemaPlayerLayout(state)) actions::onSubtitleClicked else null,
                    onSubtitleSearch = if (cinemaPlayerLayout(state)) actions::onSubtitleLongClicked else null,
                )
            }

            state.danmuSettingSheet?.let { sheet ->
                DanmuSettingSheet(sheet, onSubtitle = if (cinemaPlayerLayout(state)) actions::onSubtitleClicked else null) { state.dismissDanmuSettingSheet() }
            }
            state.danmuSearchSheet?.let { sheet ->
                DanmuSearchSheet(sheet) { state.dismissDanmuSearchSheet() }
            }
            state.subtitleSheet?.let { sheet ->
                SubtitleSheet(sheet) { state.dismissSubtitleSheet() }
            }
            state.subtitleSearchSheet?.let { sheet ->
                SubtitleSearchSheet(sheet) { state.dismissSubtitleSearchSheet() }
            }
        }
        if (!state.previewMode && !state.overlayPanelOpen) PlayerStatusOverlay(state, options)
        pinchScale?.let { scale ->
            Text(
                context.getString(R.string.player_gesture_percent, (scale * 100).roundToInt()),
                Modifier.align(Alignment.Center)
                    .background(Color.Black.copy(alpha = .5f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                color = Color.White, fontWeight = FontWeight.SemiBold,
            )
        }
    }

    LaunchedEffect(state.seekHintVisible, state.seekHintText) {
        if (state.seekHintVisible) {
            delay(1000)
            actions.hideSeekHint()
        }
    }
    LaunchedEffect(state.slideHintVisible, state.slideHintText) {
        if (state.slideHintVisible) {
            delay(1000)
            actions.hideSlideHint()
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            runCatching { actions.refreshSystemInfo() }
                .onFailure { AppLog.e("echo-osd-refresh-failed: $it") }
            delay(1000)
        }
    }
}

private const val PLAYER_DESIGN_WIDTH = 1280f

@Composable
private fun playerMmScale(): Float {
    val container = LocalWindowInfo.current.containerSize
    val longEdgePx = if (container.width > 0 && container.height > 0) {
        maxOf(container.width, container.height).toFloat()
    } else {
        val conf = LocalConfiguration.current
        maxOf(conf.screenWidthDp, conf.screenHeightDp) * LocalDensity.current.density
    }
    return if (longEdgePx > 0f) longEdgePx / PLAYER_DESIGN_WIDTH else 1f
}

private fun rawMm(resources: Resources, @DimenRes id: Int): Float? {
    val tv = TypedValue()
    try {
        resources.getValue(id, tv, true)
    } catch (e: Resources.NotFoundException) {
        return null
    }
    if (tv.type != TypedValue.TYPE_DIMENSION) return null
    if ((tv.data and TypedValue.COMPLEX_UNIT_MASK) != TypedValue.COMPLEX_UNIT_MM) return null
    return TypedValue.complexToFloat(tv.data)
}

@Composable
internal fun playerDim(@DimenRes id: Int): Dp {
    val res = LocalContext.current.resources
    val raw = rawMm(res, id)
    val px = if (raw != null) raw * playerMmScale() else res.getDimension(id)
    val pxInt = if (px == 0f) 0 else px.roundToInt().coerceAtLeast(1)
    return with(LocalDensity.current) { pxInt.toFloat().toDp() }
}

@Composable
internal fun playerTextSize(@DimenRes id: Int): TextUnit {
    val res = LocalContext.current.resources
    val raw = rawMm(res, id)
    val px = if (raw != null) raw * playerMmScale() else res.getDimension(id)
    val safePx = if (px.isFinite()) px.coerceAtLeast(0f) else 0f
    return with(LocalDensity.current) { safePx.toSp() }
}

@Composable
internal fun playerEdgePadding(): Dp =
    if (LocalConfiguration.current.screenWidthDp >= 600) 48.dp else 16.dp

@Composable
internal fun PlayerMenuButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    textColor: Color = Color.White,
    @DimenRes textSizeId: Int = R.dimen.ts_20,
) {
    var pressed by remember { mutableStateOf(false) }
    val buttonModifier = modifier
        .pointerInput(onClick, onLongClick) {
            detectTapGestures(
                onPress = {
                    pressed = true
                    tryAwaitRelease()
                    pressed = false
                },
                onTap = { onClick() },
                onLongPress = onLongClick?.let { cb -> { cb() } },
            )
        }
        .background(
            if (pressed) Color.White.copy(alpha = 0.16f) else Color.Transparent,
            RoundedCornerShape(playerDim(R.dimen.vs_5)),
        )
        .padding(horizontal = playerDim(R.dimen.vs_10), vertical = playerDim(R.dimen.vs_5))
    Text(
        text = text,
        color = textColor,
        fontSize = playerTextSize(textSizeId),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        fontWeight = if (pressed) FontWeight.Bold else FontWeight.Medium,
        modifier = buttonModifier,
    )
}

internal const val ICON_TO_BOX_RATIO = 0.55f

private const val PILL_MAX_ICONS = 8

@Composable
internal fun playerIconBox(availableWidth: Dp): Dp {
    val gap = playerDim(R.dimen.vs_8)
    return minOf(
        playerDim(R.dimen.vs_70),
        (availableWidth - gap * (PILL_MAX_ICONS + 1)) / PILL_MAX_ICONS,
    ).coerceAtLeast(1.dp)
}

@Composable
internal fun BoxWithConstraintsScope.PlayerPinnedLogo(
    state: PlayerUiState,
    options: PlayerCorner,
    badgesPx: Int = 0,
    showControls: Boolean = true,
) {
    if (state.previewMode || !options.persistentLogo) return
    val urls = state.featureLogoUrls
    var attempt by remember(urls) { mutableIntStateOf(0) }
    val url = urls.getOrNull(attempt) ?: return
    val covered = state.overlayPanelOpen || showControls &&
        (state.controlsVisible || state.topLeftVisible || state.topRightVisible)
    val opacity = remember { Animatable(if (covered) 0f else .86f) }
    LaunchedEffect(covered) {
        if (covered) opacity.snapTo(0f)
        else opacity.animateTo(.86f, tween(PLAYER_IN_MS, delayMillis = PLAYER_OUT_MS))
    }
    if (covered) return
    val position = options.logoPosition
    val alignment = when (position) {
        PlayerLogoPosition.TopLeft -> AbsoluteAlignment.TopLeft
        PlayerLogoPosition.TopRight -> AbsoluteAlignment.TopRight
        PlayerLogoPosition.BottomLeft -> AbsoluteAlignment.BottomLeft
        PlayerLogoPosition.BottomRight -> AbsoluteAlignment.BottomRight
    }
    val scale = cornerScale(maxWidth, maxHeight)
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val safe = WindowInsets.safeDrawing
    val side = (maxWidth * .024f).coerceIn(10.dp, 28.dp)
    val edge = (minOf(maxWidth, maxHeight) * .024f).coerceIn(6.dp, 14.dp)
    val horizontal = with(density) { maxOf(safe.getLeft(this, direction), safe.getRight(this, direction)).toDp() } + side
    val vertical = with(density) { maxOf(safe.getTop(this), safe.getBottom(this)).toDp() } + edge
    val margin = when (position) {
        PlayerLogoPosition.TopLeft -> maxOf(vertical, with(density) { badgesPx.toDp() } + edge)
        PlayerLogoPosition.TopRight -> {
            val status = options.battery && state.batteryPercent in 0..100 || options.clock && state.sysTime.isNotBlank()
            val progress = options.progress && state.duration > 0
            val gap = if (status) 20.dp else 0.dp
            vertical + (gap + if (progress) 9.dp else 0.dp) * scale
        }
        else -> vertical
    }
    coil3.compose.AsyncImage(
        model = url,
        contentDescription = state.featureTitle,
        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
        alignment = alignment,
        onError = { attempt++ },
        modifier = Modifier.align(alignment)
            .padding(horizontal = horizontal, vertical = margin)
            .size(width = minOf(122.dp * scale, maxWidth * .32f), height = 32.dp * scale)
            .graphicsLayer { alpha = opacity.value },
    )
}
