package com.github.avbox.osc.ui.page

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.github.avbox.osc.ui.HomeCanvas
import com.github.avbox.osc.ui.components.HomeHeroBackdrop
import com.github.avbox.osc.ui.theme.DefaultPaletteStyle
import com.materialkolor.dynamicColorScheme

// Only the artwork actually visible behind the home rows travels to the next page.
internal data class HomeBackground(
    val surface: Color,
    val whiteText: Boolean,
    val grid: Boolean = false,
    val poster: String? = null,
    val fallback: String? = null,
    val immersive: Boolean = false,
) {
    val ink get() = if (grid || whiteText) Color.White else Color.Black
    val container get() = if (grid) Color.Transparent else surface

    fun base(modifier: Modifier) = if (grid) modifier.background(HomeCanvas.mist) else modifier.background(surface)

    @Composable
    fun Artwork() {
        if (!grid && !poster.isNullOrBlank()) {
            HomeHeroBackdrop(
                pic = poster, scrimColor = surface, immersive = immersive, fallback = fallback, whiteText = whiteText,
            )
        }
    }
}

@Composable
internal fun DiscoverySurface(
    background: HomeBackground, modifier: Modifier, content: @Composable () -> Unit,
) {
    val parent = MaterialTheme.colorScheme
    val ink = background.ink
    val colors = remember(parent, ink) {
        // The home text preference can be the opposite of the app theme. Match control
        // surfaces as well as their labels, including in the nested date picker.
        val dark = ink == Color.White
        val scheme = if ((parent.surface.luminance() < .5f) == dark) parent else
            dynamicColorScheme(seedColor = parent.primary, isDark = dark, style = DefaultPaletteStyle)
        scheme.copy(onSurface = ink, onSurfaceVariant = ink.copy(.86f), onBackground = ink)
    }
    MaterialTheme(colorScheme = colors) {
        CompositionLocalProvider(LocalContentColor provides ink) {
            Box(background.base(modifier)) {
                background.Artwork()
                content()
            }
        }
    }
}
