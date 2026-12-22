package com.github.avbox.osc.util

import androidx.compose.runtime.*

internal enum class CategoryStyle {
    Auto, Gallery, Midnight, Duo, Steps, Panorama, Filmstrip, Classic, Cinema, Fan, Mosaic, Index, Wings, Crown, Cascade, Bubbles, Stamp, Capsules, Arcade, Folder, Compass, Ribbon, Hidden;

    val gallerySize get() = when (this) {
        Gallery, Crown -> 5
        Wings -> 3
        Cascade -> 4
        Duo -> 2
        Midnight, Steps, Panorama -> 3
        Filmstrip -> 4
        else -> 0
    }

    val pictureLimit get() = gallerySize.takeIf { it > 0 } ?: 4

    val explicitlyShown get() = this != Auto && this != Hidden

    fun visible(hasNavigation: Boolean) = this != Hidden && (this != Auto || !hasNavigation)

    companion object {
        fun decode(value: String) = entries.firstOrNull { it.name == value } ?: Auto
    }
}

internal object CategoryPreferences {
    private const val KEY = "home_category_style_v1"
    var style by mutableStateOf(CategoryStyle.decode(KV.get(KEY, "")))
        private set

    fun select(value: CategoryStyle) {
        // Hiding the strip keeps the last artwork style for the next time it is shown.
        if (value != CategoryStyle.Hidden) {
            if (!KV.put(KEY, value.name)) return
            style = value
        }
        HomeCardSettings.setCategoryVisibility(value)
    }
}
