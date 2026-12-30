package com.github.avbox.osc.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.ui.base.BaseActivity
import com.github.avbox.osc.util.KV

internal object LayoutPreference {
    private const val KEY = "interface_layout"
    val labels = linkedMapOf("auto" to "自动适配", "phone" to "手机模式", "tablet" to "平板模式")
    var mode by mutableStateOf(
        if (!KV.initialized) "auto"
        else KV.get(KEY, "auto").takeIf { it in labels } ?: "auto"
    )
        private set
    fun select(value: String) {
        if (value in labels && KV.put(KEY, value)) mode = value
    }
}

internal object HomePosterPreference {
    private const val KEY = "home_poster_columns"
    val options = listOf(0) + (2..12)
    @Composable fun choices() = if (adaptive().tablet) options else options.take(6)
    var count by mutableIntStateOf(
        if (KV.initialized) KV.get(KEY, "0").toIntOrNull()?.takeIf { it in options } ?: 0 else 0
    )
        private set

    fun select(value: Int) {
        if (value in options && KV.put(KEY, value.toString())) count = value
    }

    fun label(value: Int) = if (value == 0) "自动适配" else "每排 ${value} 张"
}

internal fun homePosterWidth(width: Float, inset: Float, gap: Float, count: Int): Float =
    ((width - 2 * inset - gap * (count - 1)) / count).coerceAtLeast(1f)

internal data class Adaptive(val width: Int, val height: Int, val mode: String, val television: Boolean = false) {
    val tablet = when (mode) {
        "phone" -> false
        "tablet" -> true
        else -> WindowSize.classify(width) != WindowWidthClass.Compact && height >= 520
    }
    val tvTablet = television && mode == "tablet"
    val split = tablet && width > height &&
        (if (tvTablet) width >= WindowSize.MEDIUM_MIN_WIDTH_DP else width >= 800 && height >= 440)
    val hero = minOf(height * .64f, width * .66f).coerceAtLeast(300f)
    fun columns(space: Int, wide: Boolean = false) =
        ((space + 12) / (if (wide) 248 else 132)).coerceAtLeast(1)
    val homeInset = if (split) (width * .03f).coerceIn(24f, 60f) else 16f
    val heroExtension = if (split) (height * .22f).coerceIn(80f, 224f) else 0f
    fun card(wide: Boolean = false): Float {
        if (split && !wide) {
            val available = width - 2 * homeInset + 12f
            val count = (available / 178f).toInt().coerceIn(5, 8)
            return available / count - 12f
        }
        val space = (width - 32).coerceAtLeast(1)
        return ((space + 12f) / (columns(space, wide) + .18f) - 12f)
            .coerceIn(if (wide) 142f else 84f, if (wide) 310f else 158f)
    }
}

@Composable
internal fun adaptive() = LocalConfiguration.current.run {
    val television = (LocalActivity.current as? BaseActivity)?.television == true
    Adaptive(screenWidthDp, screenHeightDp, LayoutPreference.mode, television)
}

@Composable
internal fun Modifier.panel() = if (adaptive().tablet)
    wrapContentWidth().widthIn(max = 760.dp).fillMaxWidth() else this

@Composable
internal fun posterColumns(availableWidthDp: Int, minColumns: Int): Int {
    val layout = adaptive()
    return if (layout.tablet) layout.columns(availableWidthDp)
    else WindowSize.gridColumns(availableWidthDp, minColumns)
}

internal object HomeCanvas {
    var poster = ""
    var fallback: String? = null
    var surface = androidx.compose.ui.graphics.Color(0xFF101216)
    var ink = androidx.compose.ui.graphics.Color.White
    val mist = androidx.compose.ui.graphics.Brush.verticalGradient(listOf(
        androidx.compose.ui.graphics.Color(0xFF516078), androidx.compose.ui.graphics.Color(0xFF697583),
        androidx.compose.ui.graphics.Color(0xFF353E55), androidx.compose.ui.graphics.Color(0xFF365158)))
}

@Composable
internal fun libraryColumns(space: Int): Int =
    HomePosterPreference.count.takeIf { it > 0 } ?: if (adaptive().tablet) adaptive().columns(space) else 4
