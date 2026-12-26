package com.github.avbox.osc.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.osc.util.KV

data class UiSettingsConfig(
    val navAnimationDisabled: Boolean,
    val navLiveHidden: Boolean,
    val defaultLoadLive: Boolean,
    val collectColumns: Int,
    val hideStatusBar: Boolean,
    val gestureControlDisabled: Boolean,
    val volumeOnLeft: Boolean,
    val incognito: Boolean,
    val longPressSpeed: Int,
    val musicAutoOpenPage: Boolean,
    val dohIndex: Int,
    val defaultDrama: Boolean = false,
)

object UiSettingsState {

    private var current by mutableStateOf(load())

    val config: UiSettingsConfig get() = current

    private fun load(): UiSettingsConfig = UiSettingsConfig(
        navAnimationDisabled = KV.get(KVKeys.NAV_ANIMATION_DISABLED, false),
        navLiveHidden = KV.get(KVKeys.NAV_LIVE_HIDDEN, false),
        defaultDrama = KV.get("default_drama", false),
        defaultLoadLive = KV.get(KVKeys.DEFAULT_LOAD_LIVE, false),
        collectColumns = KV.get(KVKeys.COLLECT_COLUMNS, 3),
        hideStatusBar = KV.get(KVKeys.HIDE_STATUS_BAR, false),
        gestureControlDisabled = KV.get(KVKeys.GESTURE_CONTROL_DISABLED, false),
        volumeOnLeft = KV.get(KVKeys.GESTURE_VOLUME_LEFT, false),
        incognito = KV.get(KVKeys.INCOGNITO, false),
        longPressSpeed = KV.get(KVKeys.LONG_PRESS_SPEED, KVKeys.LONG_PRESS_SPEED_DEFAULT),
        musicAutoOpenPage = KV.get(KVKeys.MUSIC_AUTO_OPEN_PAGE, true),
        dohIndex = KV.get(KVKeys.DOH_URL, 0),
    )

    fun reload() {
        current = load()
    }

    var navAnimationDisabled: Boolean
        get() = current.navAnimationDisabled
        set(value) {
            KV.put(KVKeys.NAV_ANIMATION_DISABLED, value)
            current = current.copy(navAnimationDisabled = value)
        }

    var navLiveHidden: Boolean
        get() = current.navLiveHidden
        set(value) {
            KV.put(KVKeys.NAV_LIVE_HIDDEN, value)
            current = current.copy(navLiveHidden = value)
        }

    fun selectLaunchPage(index: Int) {
        defaultLoadLive = index == 1
        KV.put("default_drama", index == 2)
        current = current.copy(defaultDrama = index == 2)
    }

    var defaultLoadLive: Boolean
        get() = current.defaultLoadLive
        set(value) {
            KV.put(KVKeys.DEFAULT_LOAD_LIVE, value)
            current = current.copy(defaultLoadLive = value)
        }

    var collectColumns: Int
        get() = current.collectColumns
        set(value) {
            KV.put(KVKeys.COLLECT_COLUMNS, value)
            current = current.copy(collectColumns = value)
        }

    var hideStatusBar: Boolean
        get() = current.hideStatusBar
        set(value) {
            KV.put(KVKeys.HIDE_STATUS_BAR, value)
            current = current.copy(hideStatusBar = value)
        }

    var gestureControlDisabled: Boolean
        get() = current.gestureControlDisabled
        set(value) {
            KV.put(KVKeys.GESTURE_CONTROL_DISABLED, value)
            current = current.copy(gestureControlDisabled = value)
        }

    var volumeOnLeft: Boolean
        get() = current.volumeOnLeft
        set(value) {
            if (KV.put(KVKeys.GESTURE_VOLUME_LEFT, value)) current = current.copy(volumeOnLeft = value)
        }

    var incognito: Boolean
        get() = current.incognito
        set(value) {
            KV.put(KVKeys.INCOGNITO, value)
            current = current.copy(incognito = value)
        }

    var longPressSpeed: Int
        get() = current.longPressSpeed
        set(value) {
            KV.put(KVKeys.LONG_PRESS_SPEED, value)
            current = current.copy(longPressSpeed = value)
        }

    var musicAutoOpenPage: Boolean
        get() = current.musicAutoOpenPage
        set(value) {
            KV.put(KVKeys.MUSIC_AUTO_OPEN_PAGE, value)
            current = current.copy(musicAutoOpenPage = value)
        }

    var dohIndex: Int
        get() = current.dohIndex
        set(value) {
            KV.put(KVKeys.DOH_URL, value)
            current = current.copy(dohIndex = value)
        }
}
