package com.github.avbox.osc.ui

import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.player.PlaybackController
import com.github.avbox.osc.player.core.PlayState
import com.github.avbox.osc.util.hasAudioLabel
import com.github.avbox.osc.util.hasVideoLabel
import com.github.avbox.osc.util.isAudioSite

internal enum class DetailPlaybackEntry {
    PlayCapsule,
    Inline,
    Episode,
    Line,
    Cast,
    ExitFullscreen,
    SwitchRollback,
    SourceFallback,
    MusicReturn,
}

internal data class DetailPlaybackPlan(
    val startPlayback: Boolean,
    val enterFullScreen: Boolean,
    val stopPlayback: Boolean,
)

internal class DetailAudioCheck(val plan: DetailPlaybackPlan, val tablet: Boolean)

internal object DetailPlaybackPolicy {

    // Each source already tries its own lines. Bound automatic hops until playback starts.
    private const val MAX_SOURCE_HOPS = 2

    fun canSwitchAfterFailure(hops: Int, active: Boolean) = active && hops < MAX_SOURCE_HOPS

    fun audioCandidate(info: VodInfo, site: String, source: SourceBean? = null): Boolean {
        val episode = info.seriesMap?.get(info.playFlag)?.getOrNull(info.playIndex)
        if (PlaybackController.looksLikeAudioUrl(episode?.url) ||
            PlaybackController.looksLikeAudioUrl(episode?.name)) return true
        if (hasVideoLabel(info.type) || hasVideoLabel(info.playFlag)) return false
        if (hasAudioLabel(info.type) || hasAudioLabel(info.playFlag)) return true
        return if (source != null) isAudioSite(source) else hasAudioLabel(site) || hasAudioLabel(info.sourceName)
    }

    fun revealPlayer(state: PlayState?, failed: Boolean, autoOpen: Boolean, resolving: Boolean = false): Boolean {
        if (!autoOpen || failed || state == PlayState.ERROR || state == PlayState.START_ABORT) return true
        // A reused kernel can still report the previous track while the new URL is being resolved.
        if (resolving) return false
        return state == PlayState.PLAYING || state == PlayState.PAUSED || state == PlayState.COMPLETED
    }

    fun plan(entry: DetailPlaybackEntry, resumable: Boolean = false, playFullscreen: Boolean = true, tablet: Boolean = false): DetailPlaybackPlan = when (entry) {
        DetailPlaybackEntry.PlayCapsule -> DetailPlaybackPlan(startPlayback = true, enterFullScreen = tablet || playFullscreen, stopPlayback = false)

        DetailPlaybackEntry.Episode -> DetailPlaybackPlan(startPlayback = true, enterFullScreen = tablet, stopPlayback = false)
        DetailPlaybackEntry.Inline -> DetailPlaybackPlan(startPlayback = true, enterFullScreen = false, stopPlayback = false)

        DetailPlaybackEntry.SwitchRollback,
        DetailPlaybackEntry.SourceFallback,
        DetailPlaybackEntry.MusicReturn -> DetailPlaybackPlan(startPlayback = resumable, enterFullScreen = false, stopPlayback = false)

        DetailPlaybackEntry.Line,
        DetailPlaybackEntry.Cast -> DetailPlaybackPlan(startPlayback = false, enterFullScreen = false, stopPlayback = false)

        DetailPlaybackEntry.ExitFullscreen -> DetailPlaybackPlan(startPlayback = false, enterFullScreen = false, stopPlayback = true)
    }
}
