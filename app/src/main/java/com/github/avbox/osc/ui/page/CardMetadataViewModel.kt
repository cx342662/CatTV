package com.github.avbox.osc.ui.page

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.avbox.osc.api.TmdbPoster
import com.github.avbox.osc.bean.TmdbDetail
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal class CardMetadataViewModel : ViewModel() {
    private val mutableDetail = MutableStateFlow<TmdbDetail?>(null)
    val detail = mutableDetail.asStateFlow()
    private var requestKey: List<Any?>? = null

    fun ensure(name: String?, year: Int, alternate: String?, fetch: Boolean) {
        val key = listOf(name, year, alternate)
        if (requestKey == key) return
        requestKey = key
        val cached = TmdbPoster.cachedDetail(name, year, alternate)
        mutableDetail.value = cached
        if (cached == null && fetch && !name.isNullOrBlank()) viewModelScope.launch {
            val resolved = TmdbPoster.resolveDetail(name, year, alternate)
            if (requestKey == key) mutableDetail.value = resolved
        }
    }
}
