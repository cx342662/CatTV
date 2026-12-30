package com.github.avbox.osc.ui

import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration

enum class WindowWidthClass { Compact, Medium, Expanded }

object WindowSize {

    const val MEDIUM_MIN_WIDTH_DP = 600

    const val EXPANDED_MIN_WIDTH_DP = 840

    const val LARGE_SCREEN_MIN_WIDTH_DP = 600

    @JvmStatic
    fun classify(windowWidthDp: Int): WindowWidthClass = when {
        windowWidthDp < MEDIUM_MIN_WIDTH_DP -> WindowWidthClass.Compact
        windowWidthDp < EXPANDED_MIN_WIDTH_DP -> WindowWidthClass.Medium
        else -> WindowWidthClass.Expanded
    }

    @JvmStatic
    fun shouldLockPortrait(smallestWidthDp: Int): Boolean =
        smallestWidthDp < LARGE_SCREEN_MIN_WIDTH_DP

    internal fun isTelevision(uiMode: Int, hasFeature: (String) -> Boolean): Boolean =
        (uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION ||
            hasFeature(PackageManager.FEATURE_LEANBACK) ||
            hasFeature(PackageManager.FEATURE_TELEVISION) ||
            (hasFeature(PackageManager.FEATURE_SCREEN_LANDSCAPE) &&
                !hasFeature(PackageManager.FEATURE_SCREEN_PORTRAIT)) ||
            (!hasFeature(PackageManager.FEATURE_TOUCHSCREEN) &&
                !hasFeature(PackageManager.FEATURE_SENSOR_ACCELEROMETER))

    internal fun orientation(smallestWidthDp: Int, mode: String, television: Boolean): Int = when {
        television && mode == "tablet" -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        shouldLockPortrait(smallestWidthDp) -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    const val TARGET_CARD_WIDTH_DP = 130

    const val TARGET_ROW_CARD_WIDTH_DP = 200

    const val GRID_COLUMN_SPACING_DP = 12

    @JvmStatic
    fun gridColumns(availableWidthDp: Int, minColumns: Int): Int {
        if (availableWidthDp <= 0) return minColumns
        val perColumn = TARGET_CARD_WIDTH_DP + GRID_COLUMN_SPACING_DP
        return ((availableWidthDp + GRID_COLUMN_SPACING_DP) / perColumn).coerceAtLeast(minColumns)
    }

    @JvmStatic
    fun rowColumns(availableWidthDp: Int, maxColumns: Int): Int {
        if (availableWidthDp <= 0) return 1
        val perColumn = TARGET_ROW_CARD_WIDTH_DP + GRID_COLUMN_SPACING_DP
        return ((availableWidthDp + GRID_COLUMN_SPACING_DP) / perColumn).coerceIn(1, maxColumns)
    }
}

@Composable
fun currentWindowWidthClass(): WindowWidthClass =
    WindowSize.classify(LocalConfiguration.current.screenWidthDp)
