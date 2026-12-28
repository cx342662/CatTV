package com.github.avbox.osc.ui.player

import android.text.TextUtils
import com.github.avbox.osc.api.ApiConfig
import com.github.avbox.osc.bean.ParseBean
import com.github.avbox.osc.data.WatchProgressStore
import com.github.avbox.osc.player.controller.VodControlListener
import com.github.avbox.osc.player.danmu.DanmuFile
import com.github.avbox.osc.player.state.DanmuSettingSheetState
import com.github.avbox.osc.util.DanmuSettingsState
import com.github.avbox.osc.util.AppLog
import org.json.JSONObject
import java.util.HashMap

class PlayContainerControlListener(private val container: PlayContainer) : VodControlListener {

    override fun showDanmuSetting() {
        if (!container.isAttached()) return
        val episode = container.scheduler.progressKey()
        fun display(enabled: Boolean) {
            val loader = container.danmuLoadController
            if (loader != null) loader.setDisplayEnabled(enabled) else DanmuSettingsState.open = enabled
        }
        container.playerController.getUiState().openDanmuSettingSheet(
            DanmuSettingSheetState(
                loadedCount = { container.playerController.getUiState().danmuCount },
                sourceLabel = container.scheduler::danmuSourceLabel,
                matchStatus = container.scheduler::danmuMatchStatus,
                onLocalInstalled = {
                    if (container.isAttached() && episode == container.scheduler.progressKey() &&
                        DanmuSettingsState.config.open && container.danmuLoadController?.temporarilyClosed != true &&
                        container.scheduler.playDanmu().isNullOrBlank() &&
                        com.github.avbox.osc.runtime.node.LogVar.enabled(container.context)) {
                        container.scheduler.rematchDanmu {}
                    }
                },
                onVisibilityChanged = { enabled ->
                    display(enabled)
                    if (enabled) container.scheduler.requestDanmuIfMissing()
                },
                onShowInPipChanged = DanmuSettingsState::setShowInPip,
                onLegacySearch = { searchDanmuUi(false) },
                onLegacyMatch = { searchDanmuUi(true) },
                onOpenSearch = { container.openDanmuSearchSheet() },
                onReset = {
                    DanmuSettingsState.reset()
                    container.danmuLoadController?.setOffset(0)
                    container.applyDanmuSettings(false)
                    container.scheduler.requestDanmuIfMissing()
                },
                isTemporarilyClosed = { container.danmuLoadController?.temporarilyClosed == true },
                onApiChanged = { DanmuSettingsState.api = it },
                onStyleChanged = {
                    DanmuSettingsState.applyStyle(it)
                    container.applyDanmuSettings(false)
                },
                offsetMs = { container.playerController.getUiState().danmuOffsetMs },
                onOffsetChanged = { container.danmuLoadController?.setOffset(it) },
                onOrderChanged = { order ->
                    DanmuSettingsState.setAutoOrder(order)
                    container.scheduler.requestDanmuIfMissing()
                },
                onRematch = { done ->
                    display(true)
                    container.scheduler.rematchDanmu(done)
                },
                onImport = { uri ->
                    val text = DanmuFile.read(container.context.contentResolver, uri)
                    if (text != null && container.isAttached() && episode == container.scheduler.progressKey()) {
                        DanmuSettingsState.open = true
                        container.checkDanmu(text, null)
                        true
                    } else false
                },
            ),
        )
    }

    override fun toggleDanmu(): Boolean {
        val danmu = container.danmuLoadController ?: return false
        val opened = danmu.toggle()
        if (opened) container.scheduler.requestDanmuIfMissing()
        return opened
    }

    override fun showEpisodes() {
        container.pageHostRef?.showEpisodeSheet()
    }

    override fun searchDanmuUi(longClick: Boolean) {
        val vod = container.scheduler.vod()
        val series = if (vod == null) {
            null
        } else {
            container.scheduler.currentSeries(vod.playFlag, vod.playIndex)
        }
        ApiConfig.get().searchDanmuUi(
            vod?.name ?: "",
            series?.name ?: "",
            longClick,
        )
    }

    override fun playNext(rmProgress: Boolean) {
        val preProgressKey = container.scheduler.progressKey()
        val preOwner = container.scheduler.progressOwner()
        container.playNext(rmProgress)
        if (rmProgress && preProgressKey != null) {
            WatchProgressStore.clear(preOwner ?: "", preProgressKey, discard = true)
        }
    }

    override fun playPre() {
        container.playPrevious()
    }

    override fun changeParse(pb: ParseBean) {
        container.scheduler.requestParse(pb)
    }

    override fun updatePlayerCfg(
        suppressAutoSwitch: Boolean,
        suppressDecodeFallback: Boolean,
        mutate: (JSONObject) -> Unit,
    ) {
        container.scheduler.updatePlayerCfg(mutate, suppressAutoSwitch, suppressDecodeFallback)
    }

    override fun replay(replay: Boolean) {
        container.reviveEngineIfReleased()
        container.scheduler.prepareUserReplay()
        if (replay) {
            container.playViaScheduler(true)
        } else {
            container.replayCurrentAddress()
        }
    }

    override fun onNearEndProgress(positionMs: Long, durationMs: Long) {
        container.scheduler.onNearEndProgress(positionMs, durationMs)
    }

    override fun closeSubtitles() {
        container.closeSubtitles()
    }

    override fun selectSubtitle() {
        try {
            container.selectMySubtitle()
        } catch (e: Exception) {
            AppLog.e("PlayContainer", e)
        }
    }

    override fun selectAudioTrack() {
        container.selectMyAudioTrack()
    }

    override fun selectVideoTrack() {
        container.selectMyVideoTrack()
    }

    override fun prepared() {
        container.initSubtitleView()
        container.kernelView?.prepared()
        container.startDanmuIfReady()
    }

    override fun startPlayUrl(url: String, headers: HashMap<String, String>?) {
        if (!TextUtils.isEmpty(container.scheduler.m3u8SourceUrl()) &&
            !container.scheduler.isM3u8ProxyUrl(url)
        ) {
            container.scheduler.clearM3u8ProxyUrl()
        }
        container.scheduler.goPlayUrl(url, headers)
    }

    override fun onM3u8ProxyUrl(proxyUrl: String, sourceUrl: String) {
        container.scheduler.onM3u8ProxyResolved(proxyUrl, sourceUrl)
    }

    override fun clickCast() {
        container.showCastDialog()
    }
}
