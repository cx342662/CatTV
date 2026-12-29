package com.github.avbox.osc.player

import com.github.avbox.osc.sourcedata.SourceViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import com.github.avbox.osc.player.core.PlayState

class PlaybackPreload(private val host: Host) {

    interface Host {
        fun view(): PlaybackViewBridge?

        fun sourceViewModel(): SourceViewModel?

        fun ensureFetch()

        fun onPreloadedResult(info: JSONObject?)
    }

    private var preloadCoordinator: PreloadCoordinator? = null
    private var collectJob: Job? = null
    private var readyJob: Job? = null
    private var pressureJob: Job? = null

    fun init() {
        if (host.sourceViewModel() == null) host.ensureFetch()
        val vm = host.sourceViewModel()
        preloadCoordinator = PreloadCoordinator(vm, canStart = { snapshot ->
            val view = host.view()
            val player = view?.mediaPlayer() as? ExoPlayer
            if (view == null || player?.readyForPreload() != true) false else {
                val current = view.buildPreloadSnapshot()
                current?.nextKey == snapshot.nextKey && current.currentKey == snapshot.currentKey &&
                    current.sourceKey == snapshot.sourceKey && current.playFlag == snapshot.playFlag
            }
        }, queueNext = { snapshot, url, headers, start ->
            val view = host.view()
            val current = view?.buildPreloadSnapshot()
            current != null && current.currentKey == snapshot.currentKey && current.nextKey == snapshot.nextKey &&
                (view.mediaPlayer() as? ExoPlayer)?.queueEpisode(snapshot.nextKey, url, headers, start) == true
        })
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        pressureJob = scope.launch {
            com.github.avbox.osc.util.PlaybackPressure.cancellations.collect {
                preloadCoordinator?.stopSpeculation()
                host.view()?.hidePreloadReadyTip()
                (host.view()?.mediaPlayer() as? ExoPlayer)?.cancelQueuedEpisode()
            }
        }
        if (vm != null) {
            collectJob = scope.launch {
                vm.preloadResult.flow.collect { info -> preloadCoordinator?.handlePreloadResult(info) }
            }
        }
        readyJob = scope.launch {
            PreloadManagerHolder.completedUrl.collect { url -> if (url != null) showReadyTip() }
        }
    }

    private fun showReadyTip() {
        val view = host.view()
        if (view == null || !view.isPageAlive()) return
        view.runOnUi {
            val current = host.view()
            current?.showPreloadReadyTip()
        }
    }

    fun onPlayerState(playState: PlayState) {
        val coordinator = preloadCoordinator ?: return
        val view = host.view()
        if (view == null) return
        if (playState == PlayState.PLAYING || playState == PlayState.BUFFERED) {
            coordinator.scheduleEvaluate(view.buildPreloadSnapshot())
        } else if (playState == PlayState.PAUSED) {
            coordinator.invalidate()
        } else if (playState == PlayState.BUFFERING) {
            coordinator.onMainPlayerBuffering()
            view.hidePreloadReadyTip()
            (view.mediaPlayer() as? ExoPlayer)?.cancelQueuedEpisode()
        }
    }

    fun consumeResult(progressKey: String?): Boolean {
        val coordinator = preloadCoordinator ?: return false
        val preResult = coordinator.consumeResult(progressKey)
        if (preResult != null) {
            host.onPreloadedResult(preResult)
            return true
        }
        coordinator.dropPreloadData()
        return false
    }

    fun invalidate() {
        preloadCoordinator?.invalidate()
    }

    fun destroy() {
        pressureJob?.cancel()
        pressureJob = null
        collectJob?.cancel()
        collectJob = null
        readyJob?.cancel()
        readyJob = null
        preloadCoordinator?.destroy()
        preloadCoordinator = null
    }
}
