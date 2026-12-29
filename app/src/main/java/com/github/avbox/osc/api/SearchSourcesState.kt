package com.github.avbox.osc.api

import com.github.avbox.osc.api.ApiConfig
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.util.LibrarySources
import com.github.avbox.osc.util.SearchSettingsState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object SearchSourcesState {

    data class Ui(
        val sources: List<SourceBean>,
        val pickedKeys: Set<String>,
    ) {
        internal fun withActiveLibrary(home: SourceBean, selection: Set<String>? = null): Ui {
            val key = home.key ?: return this
            if ((!LibrarySources.privateKey(key) && !home.manualOnly) || !home.isSearchable()) return this
            val combined = listOf(home) + sources.filterNot { LibrarySources.privateKey(it.key) || it.manualOnly }
            val picked = selection?.intersect(combined.mapNotNull { it.key }.toSet()) ?: (pickedKeys + key)
            return Ui(combined, picked)
        }
    }

    private val _state = MutableStateFlow(build())

    val state: StateFlow<Ui> = _state.asStateFlow()

    fun refresh() {
        _state.value = build()
    }

    fun applySelection(next: Set<String>) {
        val searchable = ApiConfig.get().getSourceBeanList()
            .filter(SourceBean::canSearchInBackground)
            .map { it.key.orEmpty() }
            .toSet()
        SearchSettingsState.putSourcesForSearch(next, searchable)
        refresh()
    }

    private fun build(): Ui {
        val sources = ApiConfig.get().getSourceBeanList().filter(SourceBean::canSearchInBackground)
        val keys = sources.map { it.key.orEmpty() }.toSet()
        val stored = SearchSettingsState.currentSelection()
        val picked = when {
            stored == null -> keys
            stored.isEmpty() -> emptySet()
            else -> stored.filter { it in keys }.toSet().ifEmpty { keys }
        }
        return Ui(sources, picked)
    }
}
