package com.github.avbox.osc.ui.player

import android.content.res.Configuration
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.progressSemantics
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shadow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import com.github.avbox.osc.player.state.PlayerCorner
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.R
import com.github.avbox.osc.player.state.PlayerActions
import com.github.avbox.osc.player.state.PlayerUiState

private val TopBarLineHeight = 36.dp

private val PreviewTopPadding = 4.dp

private val FullscreenTopPadding = 12.dp

internal val TopBarActionSize = 42.dp

internal val TopBarActionIconSize = 28.dp

@Composable
internal fun PlayerActionIcons(
    actions: PlayerActions,
    modifier: Modifier = Modifier,
    size: Dp = playerDim(R.dimen.vs_60),
    iconSize: Dp = playerDim(R.dimen.vs_40),
    spread: Boolean = false,
) {
    Row(
        modifier,
        horizontalArrangement = if (spread) Arrangement.Start else Arrangement.spacedBy(playerDim(R.dimen.vs_8)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayerActionIconButton(
            iconRes = R.drawable.ic_detail_cast,
            contentDescription = stringResource(R.string.common_cast),
            box = size,
            iconSize = iconSize,
            expand = spread,
            onClick = actions::onCastClicked,
        )
        PlayerActionIconButton(
            iconRes = R.drawable.player_ic_menu_subtitle,
            contentDescription = stringResource(R.string.player_menu_subtitle),
            box = size,
            iconSize = iconSize,
            expand = spread,
            onClick = actions::onSubtitleClicked,
            onLongClick = actions::onSubtitleLongClicked,
        )
        PlayerActionIconButton(
            iconRes = R.drawable.player_ic_menu_danmu,
            contentDescription = stringResource(R.string.player_menu_danmu),
            box = size,
            iconSize = iconSize,
            expand = spread,
            onClick = actions::onDanmuSettingClicked,
            onLongClick = actions::onDanmuSettingLongClicked,
        )
        PlayerActionIconButton(
            iconRes = R.drawable.player_ic_menu_audio,
            contentDescription = stringResource(R.string.player_menu_audio_track),
            box = size,
            iconSize = iconSize,
            expand = spread,
            onClick = actions::onAudioTrackClicked,
        )
        PlayerActionIconButton(
            iconRes = R.drawable.player_ic_menu_video,
            contentDescription = stringResource(R.string.player_menu_video_track),
            box = size,
            iconSize = iconSize,
            expand = spread,
            onClick = actions::onVideoTrackClicked,
        )
    }
}

@Composable
private fun RowScope.PlayerActionIconButton(
    @DrawableRes iconRes: Int,
    contentDescription: String,
    box: Dp,
    iconSize: Dp,
    expand: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    Box(
        if (expand) Modifier.weight(1f).height(box) else Modifier.size(box),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            modifier = Modifier
                .size(iconSize)
                .playerPressEffect(onTap = onClick, onLongClick = onLongClick)
                .padding(if (iconRes == R.drawable.player_ic_menu_danmu) iconSize * .08f else 0.dp),
        )
    }
}

internal const val TOP_BAR_ROOT_TAG = "playerTopBarRoot"

internal const val TOP_BAR_BACK_TAG = "playerTopBarBack"

@Composable
fun PlayerTopBar(
    state: PlayerUiState,
    actions: PlayerActions,
    onPictureInPicture: (() -> Unit)? = null,
    cornerScale: Float = 1f,
) {
    val configuration = LocalConfiguration.current
    val showActionsInTopBar = configuration.orientation != Configuration.ORIENTATION_PORTRAIT
    val rightVisible = state.topRightVisible && !state.previewMode
    val edge = playerEdgePadding()
    val topPad = if (state.previewMode) PreviewTopPadding else FullscreenTopPadding
    val density = LocalDensity.current
    val topInset = WindowInsets.safeDrawing
    val topInsetPx = topInset.getTop(density)
    var barTopPx by remember { mutableStateOf(Float.NaN) }
    val extraTop = if (barTopPx.isNaN()) {
        0.dp
    } else {
        with(density) { (topInsetPx - barTopPx).coerceIn(0f, topInsetPx.toFloat()).toDp() }
    }
    Box(
        Modifier
            .fillMaxWidth()
            .testTag(TOP_BAR_ROOT_TAG)
            .onGloballyPositioned {
                barTopPx = it.positionInWindow().y
            }
    ) {
        Box {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(playerDim(R.dimen.vs_140))
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Black.copy(alpha = 0.65f),
                                0.45f to Color.Black.copy(alpha = 0.28f),
                                1f to Color.Transparent,
                            )
                        )
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(
                            start = edge,
                            end = edge,
                            top = topPad + extraTop,
                            bottom = playerDim(R.dimen.vs_5),
                        ),
                    verticalAlignment = Alignment.Top,
                ) {
                    if (state.topLeftVisible) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(TopBarLineHeight)
                                .playerPressEffect(onTap = { actions.onBackClicked() }),
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(
                                painter = painterResource(R.drawable.player_ic_close),
                                contentDescription = stringResource(R.string.common_back),
                                modifier = Modifier
                                    .size(30.dp)
                                    .testTag(TOP_BAR_BACK_TAG),
                            )
                        }
                        Column(
                            modifier = Modifier.padding(start = playerDim(R.dimen.vs_10)),
                        ) {
                            PlayerPinnedLogo(state)
                            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = state.featureTitle.ifBlank { state.title },
                                        modifier = Modifier.weight(1f, fill = false),
                                        color = Color.White,
                                        fontSize = playerTextSize(R.dimen.ts_26),
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    state.featureEpisode?.let { number ->
                                        Text(
                                            text = " · " + stringResource(R.string.history_episode_num, number),
                                            color = Color.White,
                                            fontSize = playerTextSize(R.dimen.ts_26),
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    val sizeLine = listOf(state.videoSize, state.videoQuality)
                                        .filter { it.isNotBlank() }.joinToString(" · ")
                                    if (sizeLine.isNotBlank()) {
                                        Text(
                                            text = sizeLine,
                                            color = Color.White.copy(alpha = 0.78f),
                                            fontSize = playerTextSize(R.dimen.ts_18),
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(start = 8.dp).widthIn(max = this@BoxWithConstraints.maxWidth * .48f),
                                        )
                                    }
                                }
                            }
                            if (!state.previewMode && playerBadgeDisplay()?.let { it.player && it.followControls } == true) {
                                PlayerMediaBadges(state, Modifier.padding(top = 5.dp))
                            }
                        }
                    }
                } else {
                    Spacer(Modifier.weight(1f))
                }
                if (rightVisible) {
                    Column(horizontalAlignment = Alignment.End) {
                        // The same corner overlay stays in place as the controls slide in and out.
                        Spacer(Modifier.width(130.dp * cornerScale).height(28.dp * cornerScale))
                        if (showActionsInTopBar) {
                            val cinema = cinemaPlayerLayout(state)
                            val badgeHeight = playerBadgeDisplay()?.let {
                                com.github.avbox.osc.ui.components.BadgeShelf.opt("height", "22")
                                    .toIntOrNull()?.coerceIn(16, 36)
                            } ?: 22
                            val buttonHeight = if (cinema) 48.dp * playerControlScale() else playerDim(R.dimen.vs_60)
                            val shift = firstBadgeOffset(badgeHeight, buttonHeight.value).dp
                            Box(Modifier.offset(y = shift)) {
                                if (cinema) CinemaTopActions(actions, onPictureInPicture, com.github.avbox.osc.util.DanmuSettingsState.config.open, state, com.github.avbox.osc.player.state.PlaybackSettingsState.config.cinemaLayout)
                                else PlayerActionIcons(actions = actions)
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun cornerScale(width: Dp, height: Dp): Float =
    minOf(minOf(width, height).value / 360f, width.value / 220f).coerceIn(.8f, 1.2f)

@Composable
internal fun BoxWithConstraintsScope.PlayerStatusOverlay(state: PlayerUiState, options: PlayerCorner) {
    val scale = cornerScale(maxWidth, maxHeight)
    val side = (maxWidth * .024f).coerceIn(10.dp, 28.dp)
    val top = (minOf(maxWidth, maxHeight) * .02f).coerceIn(5.dp, 12.dp)
    PlayerCornerStatus(
        state, options,
        Modifier.align(AbsoluteAlignment.TopRight)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Right))
            .absolutePadding(top = top, right = side),
        scale,
    )
}

@Composable
internal fun PlayerCornerStatus(
    state: PlayerUiState, options: PlayerCorner, modifier: Modifier = Modifier, scale: Float = 1f,
) {
    val battery = options.battery && state.batteryPercent in 0..100
    val clock = options.clock && state.sysTime.isNotBlank()
    val progress = options.progress && state.duration > 0
    if (!battery && !clock && !progress) return
    val density = LocalDensity.current.density
    val shadow = Shadow(Color.Black.copy(.78f), Offset(0f, .7f * density), 1.8f * density)
    val textScale = scale / LocalDensity.current.fontScale.coerceAtLeast(1f)
    val textStyle = LocalTextStyle.current.copy(
        color = Color.White, fontSize = 13.sp * textScale, lineHeight = 16.sp * textScale,
        fontWeight = FontWeight.Medium, shadow = shadow,
    )
    Column(
        modifier.width(IntrinsicSize.Max),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(3.dp * scale),
    ) {
        if (battery || clock) Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (battery) {
                Text(state.batteryPercent.toString() + "%", style = textStyle, maxLines = 1)
                val icon = painterResource(batteryIcon(state))
                Box(Modifier.size(16.dp * scale)) {
                    Image(icon, null, Modifier.matchParentSize().offset(y = .8.dp),
                        colorFilter = ColorFilter.tint(Color.Black.copy(.48f)))
                    Image(icon, stringResource(R.string.player_corner_battery), Modifier.matchParentSize())
                }
            }
            if (clock) Text(state.sysTime, style = textStyle, maxLines = 1)
        }
        if (progress) MiniProgress(state, scale)
    }
}

@Composable
private fun MiniProgress(state: PlayerUiState, scale: Float) {
    val played = (state.seekPreviewOrPosition.toFloat() / state.duration.coerceAtLeast(1)).coerceIn(0f, 1f)
    val buffered = (state.bufferedPercent / 100f).coerceIn(played, 1f)
    val label = stringResource(R.string.player_corner_progress)
    Canvas(Modifier.widthIn(min = 78.dp * scale).fillMaxWidth().height(5.dp * scale)
        .semantics { contentDescription = label }.progressSemantics(played)) {
        val start = Offset(size.height / 2f, center.y)
        fun point(fraction: Float) = Offset(start.x + (size.width - size.height) * fraction, center.y)
        fun line(value: Float, color: Color) {
            drawLine(color, start, point(value), strokeWidth = 2.5.dp.toPx() * scale, cap = StrokeCap.Round)
        }
        val under = Offset(0f, .65.dp.toPx())
        drawLine(Color.Black.copy(.38f), start + under, point(1f) + under, 3.dp.toPx() * scale, StrokeCap.Round)
        line(1f, Color.White.copy(.4f))
        if (buffered > played) line(buffered, Color.White.copy(.38f))
        val accent = Color(0xFFFFD690)
        if (played > 0f) line(played, accent)
        drawCircle(accent, size.height / 2f, point(played))
    }
}

private fun batteryIcon(state: PlayerUiState): Int = when {
    state.batteryCharging -> R.drawable.ic_battery_charging
    state.batteryPercent <= 16 -> R.drawable.ic_battery_1
    state.batteryPercent <= 33 -> R.drawable.ic_battery_2
    state.batteryPercent <= 50 -> R.drawable.ic_battery_3
    state.batteryPercent <= 66 -> R.drawable.ic_battery_4
    state.batteryPercent <= 83 -> R.drawable.ic_battery_5
    else -> R.drawable.ic_battery_6
}

@Composable
internal fun PlayerMediaBadges(state: PlayerUiState, modifier: Modifier = Modifier) {
    if (state.previewMode) return
    val context = androidx.compose.ui.platform.LocalContext.current
    val activity = generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }
        .take(12).filterIsInstance<com.github.avbox.osc.ui.DetailActivity>().firstOrNull()
    val detail = activity?.playbackMetadata?.collectAsState()?.value
    com.github.avbox.osc.ui.components.MediaBadgeRow(
        state.mediaBadgeFormats,
        modifier,
        onVideo = true,
        detail = detail,
        release = state.title + " " + state.badgeFilename,
    )
}

internal fun playerBadgeDisplay() = com.github.avbox.osc.util.AppContextHolder.context()?.let {
    com.github.avbox.osc.ui.components.MediaBadges.display
}

// The video size label has 2dp top padding and the badge strip another 5dp.
internal fun firstBadgeOffset(badgeHeight: Int, buttonHeight: Float): Float =
    (7f + (badgeHeight - buttonHeight) / 2f).coerceIn(-12f, 0f)
