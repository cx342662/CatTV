package com.github.avbox.osc.ui.page

import com.github.avbox.osc.bean.Movie

internal data class HomeHeroRows(
    val posters: List<Movie.Video>,
    val recommendations: List<Movie.Video>,
)

internal fun homeHeroRows(
    enabled: Boolean,
    recommended: List<Movie.Video>,
    custom: List<Movie.Video>?,
    limit: Int,
    fixedPoster: Boolean = false,
): HomeHeroRows {
    if (!enabled) return HomeHeroRows(emptyList(), recommended)
    if (fixedPoster) {
        val cover = recommended.firstOrNull { !it.pic.isNullOrBlank() }
        return HomeHeroRows(listOfNotNull(cover), recommended)
    }

    // Operation cards must stay clickable in their row and never reach the poster metadata loaders.
    val posters = (custom ?: recommended).asSequence().filterNot { it.isOperationCard }.take(limit).toList()
    if (custom != null || recommended.size <= limit) return HomeHeroRows(posters, recommended)
    return HomeHeroRows(posters, recommended.filterNot { it in posters })
}
