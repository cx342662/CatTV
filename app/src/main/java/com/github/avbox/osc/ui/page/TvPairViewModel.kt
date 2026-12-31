package com.github.avbox.osc.ui.page

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.github.avbox.osc.data.TvSync
import com.github.avbox.osc.sync.LanPair
import com.github.avbox.osc.sync.RemoteWatch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class TvPairViewModel(app: Application) : AndroidViewModel(app) {
    internal data class State(
        val records: List<RemoteWatch.Item> = emptyList(),
        val busy: Boolean = false,
        val received: Int? = null,
        val failed: Boolean = false,
    )
    private val mutable = MutableStateFlow(State())
    val state = mutable.asStateFlow()

    init {
        viewModelScope.launch {
            val records = load()
            if (mutable.value == State()) mutable.value = State(records)
        }
    }

    private suspend fun load() = withContext(Dispatchers.IO) { RemoteWatch.list(getApplication()) }

    fun connect(target: LanPair) {
        if (mutable.value.busy) return
        mutable.value = State(mutable.value.records, busy = true)
        viewModelScope.launch {
            try {
                val result = TvSync.exchange(getApplication(), target)
                mutable.value = State(load(), received = result.available)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutable.value = State(load(), failed = true)
            }
        }
    }

    fun settingsDraft() = TvSync.settingsDraft()
    fun useSite(data: String) = data == com.github.avbox.osc.sync.LanSettings.latest() && TvSync.useSite(data)

    fun unbind() {
        com.github.avbox.osc.sync.LanAuto.forget()
        mutable.value = State(mutable.value.records)
    }

    fun clearRecords() {
        if (mutable.value.busy) return
        RemoteWatch.clear(getApplication())
        mutable.value = State()
    }
}
