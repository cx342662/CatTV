package com.github.avbox.osc.ui.page

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.avbox.osc.R
import com.github.avbox.osc.util.CatTvUpdater
import com.github.avbox.osc.util.UpdateChecks
import com.github.avbox.osc.util.UpdateDownloadService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class UpdatePreferences(
    val preview: Boolean,
    val automatic: Boolean,
    val info: CatTvUpdater.UpdateInfo?,
    val checking: Boolean = false,
    val message: Int? = null,
)

internal class AppUpdateViewModel(private val checks: UpdateChecks) : ViewModel() {
    private val mutable = MutableStateFlow(UpdatePreferences(checks.preview, checks.automatic, checks.cached()))
    val state = mutable.asStateFlow()

    fun refreshCached() {
        if (!mutable.value.checking) mutable.update { it.copy(info = checks.cached()) }
    }

    fun channel(preview: Boolean) {
        if (preview == mutable.value.preview || mutable.value.checking ||
            UpdateDownloadService.state.value?.running == true) return
        checks.setChannel(preview)
        mutable.update { it.copy(preview = preview, info = null, message = null) }
    }

    fun automatic(enabled: Boolean) {
        val ok = checks.setAutomatic(enabled)
        mutable.update { it.copy(automatic = checks.automatic, message = if (ok) null else R.string.upd_schedule_error) }
        if (ok && enabled && checks.due()) check(automatic = true)
    }

    fun check(automatic: Boolean = false) {
        if (mutable.value.checking || UpdateDownloadService.state.value?.running == true) return
        mutable.update { it.copy(checking = true, message = null) }
        viewModelScope.launch {
            try {
                checks.check(onlyIfDue = automatic)
                val info = checks.cached()
                mutable.update { it.copy(info = info,
                    message = if (info == null && (!automatic || it.automatic)) R.string.upd_latest else null) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                mutable.update { it.copy(message = R.string.update_check_failed) }
            } finally {
                mutable.update { it.copy(checking = false) }
            }
        }
    }
}
