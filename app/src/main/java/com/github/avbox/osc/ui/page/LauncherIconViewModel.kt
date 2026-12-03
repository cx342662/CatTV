package com.github.avbox.osc.ui.page

import android.app.Application
import android.content.ComponentName
import android.content.pm.PackageManager
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class LauncherIconViewModel(application: Application) : AndroidViewModel(application) {
    private val iconApplication = application
    private val names = listOf("Default", "Blue", "Red", "White")
    private val manager = application.packageManager
    private fun component(index: Int) = ComponentName(iconApplication.packageName, "com.github.avbox.osc.launcher." + names[index])
    private val mutableSelected = MutableStateFlow(names.indices.firstOrNull {
        manager.getComponentEnabledSetting(component(it)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    } ?: 0)
    val selected = mutableSelected.asStateFlow()

    fun select(index: Int) {
        require(index in names.indices)
        manager.setComponentEnabledSetting(component(index), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        names.indices.filter { it != index }.forEach {
            manager.setComponentEnabledSetting(component(it), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
        }
        mutableSelected.value = index
    }
}
