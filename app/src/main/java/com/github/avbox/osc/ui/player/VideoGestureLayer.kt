package com.github.avbox.osc.ui.player

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import com.github.avbox.osc.player.gesture.VideoPinch
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import com.github.avbox.osc.player.gesture.GestureVerdict
import com.github.avbox.osc.player.gesture.VERBOSE_GESTURE_LOG
import com.github.avbox.osc.player.gesture.VideoGestureHandler
import com.github.avbox.osc.player.gesture.VideoGestureSession
import com.github.avbox.osc.util.AppLog
import kotlinx.coroutines.withTimeoutOrNull

// Observe the first down after child controls. Once a second finger lands, take
// ownership before either the single-finger seeker or short-drama swipe sees it.
internal fun Modifier.videoPinchLayer(
    handler: VideoGestureHandler,
    enabled: Boolean,
    onScale: (Float?) -> Unit,
): Modifier = pointerInput(handler, enabled) {
    if (!enabled) return@pointerInput
    awaitEachGesture {
        awaitFirstDown()
        var pinching = false
        try {
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val pressed = event.changes.count { it.pressed }
                if (pressed >= 2 && !pinching) {
                    handler.cancelForPinch()
                    pinching = true
                }
                if (pinching) {
                    if (pressed == 2 && event.changes.all { it.pressed && it.previousPressed }) {
                        val focus = event.calculateCentroid(useCurrent = false)
                        val pan = event.calculatePan()
                        onScale(handler.pinch(VideoPinch(event.calculateZoom(), focus.x, focus.y, pan.x, pan.y)))
                    }
                    event.changes.forEach { it.consume() }
                }
            } while (pressed > 0)
        } finally {
            if (pinching) {
                handler.pinch(VideoPinch(finished = true))
                onScale(null)
            }
        }
    }
}

fun Modifier.videoGestureLayer(
    handler: VideoGestureHandler,
    sessionProvider: (IntSize, downY: Float) -> VideoGestureSession?,
    onTapPending: () -> Unit = {},
): Modifier = composed {
    var size by remember { mutableStateOf(IntSize.Zero) }
    val currentSessionProvider by rememberUpdatedState(sessionProvider)
    val currentTapPending by rememberUpdatedState(onTapPending)
    this
        .onSizeChanged { size = it }
        .pointerInput(handler) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = true)
                val snapshot = currentSessionProvider(size, down.position.y) ?: return@awaitEachGesture
                if (handler.beginSession(snapshot, down.position.x, down.position.y) ==
                    GestureVerdict.IGNORE
                ) {
                    return@awaitEachGesture
                }

                try {
                    var firstUp = false
                    var sawMove = false
                    var lastMoveAt = down.uptimeMillis
                    var upAt = down.uptimeMillis
                    val longPressWon = withTimeoutOrNull(handler.longPressTimeoutMs) {
                        while (true) {
                            val e = awaitPointerEvent(PointerEventPass.Final)
                            val c = e.changes.firstOrNull { it.id == down.id } ?: continue
                            if (!c.pressed) {
                                upAt = c.uptimeMillis
                                firstUp = true
                                return@withTimeoutOrNull false
                            }
                            sawMove = true
                            lastMoveAt = c.uptimeMillis
                            if (!c.isConsumed) handler.onMove(c.position.x, c.position.y, 8f)
                            if (handler.hasMoved) return@withTimeoutOrNull false
                        }
                        @Suppress("UNREACHABLE_CODE") true
                    }

                    if (longPressWon == null && !firstUp) {
                        handler.maybeLongPress()
                    }

                    if (!firstUp) {
                        while (true) {
                            val e = awaitPointerEvent(PointerEventPass.Final)
                            val c = e.changes.firstOrNull { it.id == down.id } ?: continue
                            if (!c.pressed) {
                                upAt = c.uptimeMillis
                                break
                            }
                            sawMove = true
                            lastMoveAt = c.uptimeMillis
                            if (!c.isConsumed) {
                                if (handler.onMove(c.position.x, c.position.y, 8f) || handler.isLongPressing) c.consume()
                            }
                        }
                    }

                    val quietMs = upAt - lastMoveAt
                    val cancelled = !handler.isLongPressing && (!sawMove || quietMs > CANCEL_QUIET_MS)
                    if (VERBOSE_GESTURE_LOG) {
                        AppLog.i(
                            "echo-gesture: sawMove=" + sawMove + " quietMs=" + quietMs +
                                " mode=" + handler.currentMode + " cancelled=" + cancelled +
                                " fromTopBand=" + snapshot.fromTopBand,
                        )
                    }

                    val result = handler.endSession(cancelled, upAt)

                    if (result == VideoGestureHandler.EndResult.TAP_PENDING) {
                        currentTapPending()
                    }
                } finally {
                    if (handler.isLongPressing) handler.endSession(true, down.uptimeMillis)
                }
            }
        }
}

private const val CANCEL_QUIET_MS = 50L
