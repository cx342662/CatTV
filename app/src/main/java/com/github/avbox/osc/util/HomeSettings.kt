package com.github.avbox.osc.util

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// 与 WindowSize.LARGE_SCREEN_MIN_WIDTH_DP 同值，放 util 避免 util→ui 依赖
internal const val TABLET_MIN_WIDTH_DP = 600

internal const val VALUE_LAYOUT_HORIZONTAL = "horizontal"

internal const val VALUE_LAYOUT_VERTICAL = "vertical"

internal fun resolveHomeLayoutVertical(stored: String?, smallestWidthDp: Int): Boolean = when (stored) {
    VALUE_LAYOUT_HORIZONTAL -> false
    VALUE_LAYOUT_VERTICAL -> true
    else -> smallestWidthDp >= TABLET_MIN_WIDTH_DP
}

internal enum class PosterMotion { Auto, Orbit, Cascade, Flip, Fan, Slide, Off }

internal data class PosterEffect(val style: PosterMotion = PosterMotion.Auto, val durationMs: Int = 600) {
    fun encode() = style.name + "/" + durationMs

    companion object {
        const val MIN_MS = 400
        const val MAX_MS = 1600

        fun decode(value: String?): PosterEffect? {
            if (value.isNullOrBlank()) return null
            val name = value.substringBefore('/')
            val style = PosterMotion.entries.firstOrNull { it.name == name } ?: return null
            val ms = value.substringAfter('/', "").toIntOrNull() ?: return PosterEffect(style)
            return PosterEffect(style, ms.coerceIn(MIN_MS, MAX_MS))
        }
    }
}

internal fun posterMotionPreference(): PosterEffect =
    if (KV.initialized) HomeSettings.posterMotion.value else PosterEffect()

object HomeSettings {
    private const val MOTION_KEY = "poster_grid_entrance"
    private val motionValue = MutableStateFlow(
        PosterEffect.decode(KV.get(MOTION_KEY, "")) ?: PosterEffect()
    )
    internal val posterMotion: StateFlow<PosterEffect> = motionValue.asStateFlow()
    internal fun setPosterMotion(value: PosterEffect) {
        if (KV.put(MOTION_KEY, value.encode())) motionValue.value = value
    }

    val heroCounts = listOf(5, 7, 10)
    private val countValue = MutableStateFlow(KV.get("hero_count", 5).takeIf { it in heroCounts } ?: 5)
    val heroCount: StateFlow<Int> = countValue
    fun setHeroCount(count: Int) {
        if (count in heroCounts && KV.put("hero_count", count)) countValue.value = count
    }

    private val filterValue = MutableStateFlow(KV.get("home_filter_button", false))
    val filterVisible: StateFlow<Boolean> = filterValue
    fun setFilterVisible(enabled: Boolean) {
        if (KV.put("home_filter_button", enabled)) filterValue.value = enabled
    }

    // Store only public URLs that decoded successfully. The image bytes stay in Coil's cache.
    private const val ANIME_COVERS = "home_anime_covers"
    internal fun cachedAnimeCovers() = KV.get(ANIME_COVERS, "").lines().filter(VodImages::isPublicPoster).take(5)
    internal fun saveAnimeCovers(urls: List<String>) {
        val safe = urls.filter(VodImages::isPublicPoster).distinct().take(5)
        if (safe.isNotEmpty() && safe != cachedAnimeCovers()) KV.put(ANIME_COVERS, safe.joinToString("\n"))
    }

    fun heroList(source: String) = KV.get("hero_list_$source", "")
    fun setHeroList(source: String, id: String) = KV.put("hero_list_$source", id)

    private val smallPosterValue = MutableStateFlow(KV.get(KVKeys.HOME_SMALL_POSTERS, false))
    val smallPosters: StateFlow<Boolean> = smallPosterValue.asStateFlow()
    fun setSmallPosters(enabled: Boolean) {
        if (KV.put(KVKeys.HOME_SMALL_POSTERS, enabled)) smallPosterValue.value = enabled
    }

    private val historyValue = MutableStateFlow(KV.get("home_history_visible", true))
    val historyVisible: StateFlow<Boolean> = historyValue
    fun setHistoryVisible(enabled: Boolean) {
        if (KV.put("home_history_visible", enabled)) historyValue.value = enabled
    }

    private val whiteTextValue = MutableStateFlow(KV.get("hero_white_text", KV.get("home_dual_atmosphere", true)))
    val whiteText: StateFlow<Boolean> = whiteTextValue
    fun setWhiteText(enabled: Boolean) {
        if (KV.put("hero_white_text", enabled)) whiteTextValue.value = enabled
    }

    private val atmosphereValue = MutableStateFlow(KV.get("home_dual_atmosphere", true))
    val dualAtmosphere: StateFlow<Boolean> = atmosphereValue
    fun setDualAtmosphere(enabled: Boolean) {
        if (KV.put("home_dual_atmosphere", enabled)) {
            atmosphereValue.value = enabled
            setWhiteText(enabled)
        }
    }

    private val logoValue = MutableStateFlow(KV.get("home_art_titles", true))
    val artTitles: StateFlow<Boolean> = logoValue
    fun setArtTitles(enabled: Boolean) {
        if (KV.put("home_art_titles", enabled)) logoValue.value = enabled
    }


    enum class HomeLayout { Horizontal, Vertical }

    private const val KEY_LAYOUT = "home_layout"

    private val defaultLayout: HomeLayout =
        HomeLayout.Horizontal

    var layout: HomeLayout
        get() = when (KV.get(KEY_LAYOUT, "")) {
            VALUE_LAYOUT_HORIZONTAL -> HomeLayout.Horizontal
            VALUE_LAYOUT_VERTICAL -> HomeLayout.Vertical
            else -> defaultLayout
        }
        set(value) {
            KV.put(
                KEY_LAYOUT,
                if (value == HomeLayout.Vertical) VALUE_LAYOUT_VERTICAL else VALUE_LAYOUT_HORIZONTAL,
            )
            mutableLayout.value = value
        }

    private val mutableLayout = MutableStateFlow(layout)

    val layoutFlow: StateFlow<HomeLayout> = mutableLayout

    private fun smallestWidthDp(): Int =
        AppContextHolder.context()?.resources?.configuration?.smallestScreenWidthDp ?: 0
}
