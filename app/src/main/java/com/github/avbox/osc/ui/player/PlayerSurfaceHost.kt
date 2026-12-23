package com.github.avbox.osc.ui.player

import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.media3.ui.SubtitleView
import com.github.avbox.osc.subtitle.widget.SimpleSubtitleView
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.viewinterop.AndroidView
import com.github.avbox.osc.player.controller.VideoPlayerController
import com.github.avbox.osc.player.state.SubtitleLayout
import com.github.avbox.osc.ui.theme.AVBoxTheme

/**
 * 播放器 UI 的根节点。
 *
 * 三个必须保留的原生 View（弹幕式字幕 / media3 字幕 / 歌词）通过 [AndroidView] 桥接，
 * 层级顺序与改造前 ComposeVideoController 的 addView 顺序保持一致：
 * 字幕 → media3 字幕 → 歌词 → Compose 控件层，后者盖在前者之上。
 */
@Composable
internal fun PlayerSurfaceHost(controller: VideoPlayerController, onPictureInPicture: () -> Unit) {
    val cfg = controller.playerConfig
    val codecFlow = controller.videoCodecFlow
    val decodeFlow = remember(cfg, codecFlow) { controller.config.decodeChoiceFlow(cfg) }
    val decodeChoice by decodeFlow.collectAsState(
        initial = remember(cfg) { controller.config.decodeChoiceNow(cfg) },
    )
    AVBoxTheme(manageStatusBarIcons = false) {
        Box(
            Modifier
                .fillMaxSize()
                .onSizeChanged { controller.onHostSizeChanged(it.width, it.height) },
        ) {
            SubtitleViewport(
                controller.subtitleView, controller.exoSubtitleView, controller.subtitleLayout,
                controller.state.previewMode,
            )
            AndroidView(
                factory = { adopt(controller.lyricView) },
                modifier = Modifier.fillMaxSize(),
            )
            PlayerOverlay(
                state = controller.state,
                actions = controller.actions,
                decodeChoice = decodeChoice,
                gestureHandler = controller.gestureHandler,
                gestureSession = { w, h, sw, y ->
                    controller.gestureActions.beginSession(w, h, sw, y)
                },
                onTapPending = { controller.onGestureTapPending() },
                onPictureInPicture = onPictureInPicture,
            )
        }
    }
}

/**
 * AndroidView 会复用同一批 View 实例，重新挂载前先脱离旧 parent，
 * 否则抛 "The specified child already has a parent"。
 */
private fun <T : View> adopt(view: T): T {
    (view.parent as? ViewGroup)?.removeView(view)
    return view
}

// These siblings of the video always use the player window, including when
// the render surface is larger than the screen or translated by a pinch.
@Composable
internal fun SubtitleViewport(
    external: SimpleSubtitleView, internalView: SubtitleView, settings: SubtitleLayout, preview: Boolean,
) {
    val safe = if (preview) Modifier else Modifier.windowInsetsPadding(
        WindowInsets.displayCutout.union(WindowInsets.navigationBarsIgnoringVisibility),
    )
    BoxWithConstraints(Modifier.fillMaxSize().then(safe)) {
        val frame = settings.fit(maxWidth.value, maxHeight.value, preview, LocalDensity.current.fontScale)
        val margin = maxWidth * .025f
        val gap = maxHeight * frame.bottom
        val shift = maxWidth * (2f * settings.horizontal.coerceIn(-.4f, .4f))
        // Reduce the line width symmetrically about the requested new centre so that
        // long subtitles wrap inside the viewport instead of disappearing at one side.
        Box(Modifier.fillMaxSize().absolutePadding(
            left = shift.coerceAtLeast(0.dp), right = (-shift).coerceAtLeast(0.dp),
        )) {
            AndroidView(
                factory = { adopt(external) },
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .padding(horizontal = margin).padding(bottom = gap),
                update = { it.setTextSize(frame.textSp) },
            )
            AndroidView(
                factory = { adopt(internalView) },
                modifier = Modifier.fillMaxSize(),
                update = {
                    it.setFractionalTextSize(frame.internalSize)
                    it.setBottomPaddingFraction(frame.internalBottom)
                },
            )
            AndroidView(
                factory = { context -> tv.home.AssLayer(context).also { external.assLayer = it } },
                modifier = Modifier.fillMaxSize(),
                update = { it.setVerticalOffset(settings.vertical) },
            )
        }
    }
}
