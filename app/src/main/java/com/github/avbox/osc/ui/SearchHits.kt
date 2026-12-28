package com.github.avbox.osc.ui

internal object SearchHits {

    internal fun sources(results: List<SearchViewModel.SourceResult>): List<SearchViewModel.SourceResult> =
        results.filter { it.videos.isNotEmpty() }.sortedWith(
            compareByDescending<SearchViewModel.SourceResult> {
                com.github.avbox.osc.util.LibrarySources.privateKey(it.sourceKey)
            }.thenBy { it.arrivedAt }
        )
}
