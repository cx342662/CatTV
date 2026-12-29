package com.github.avbox.osc.player.engine

import androidx.media3.common.Timeline
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.upstream.BandwidthMeter

internal class StreamBudget {
    @Volatile var bitrate = -1
    @Volatile private var live = false
    @Volatile private var segmented = false
    @Volatile private var peer = false
    @Volatile var stalls = 0

    fun reset(path: String, isLive: Boolean) {
        bitrate = -1
        stalls = 0
        live = isLive
        val clean = path.substringBefore('?').substringBefore('#').lowercase()
        segmented = clean.endsWith(".m3u8") || clean.endsWith(".mpd")
        peer = clean.startsWith("p2p://") || clean.startsWith("p3p://")
    }

    fun ceilingMs(profile: AdaptiveBufferProfile, estimate: Long): Int {
        val rate = bitrate
        if (peer || rate <= 0 || estimate < rate * 2L) return profile.maxMs
        val target = when {
            stalls >= 2 -> profile.maxMs
            live -> if (segmented) 18000 else 14000
            rate >= 20000000 -> 22000
            else -> profile.maxMs
        }
        return target.coerceIn(profile.minMs, profile.maxMs)
    }
}

// Only cap speculative loading. Media3 retains startup, allocator and rebuffer decisions.
internal class BudgetLoadControl(
    private val base: LoadControl,
    private val profile: AdaptiveBufferProfile,
    private val stream: StreamBudget,
    private val bandwidth: BandwidthMeter,
) : LoadControl {
    // Kotlin delegation skips Java default methods. Media3's compatibility defaults
    // can throw, so forward the complete player-aware lifecycle explicitly.
    override fun onPrepared(playerId: PlayerId) = base.onPrepared(playerId)
    override fun onTracksSelected(parameters: LoadControl.Parameters, trackGroups: TrackGroupArray,
                                  trackSelections: Array<out ExoTrackSelection?>) =
        base.onTracksSelected(parameters, trackGroups, trackSelections)
    override fun onStopped(playerId: PlayerId) = base.onStopped(playerId)
    override fun onReleased(playerId: PlayerId) = base.onReleased(playerId)
    override fun getAllocator(playerId: PlayerId) = base.getAllocator(playerId)
    override fun getBackBufferDurationUs(playerId: PlayerId) = base.getBackBufferDurationUs(playerId)
    override fun retainBackBufferFromKeyframe(playerId: PlayerId) = base.retainBackBufferFromKeyframe(playerId)
    override fun shouldStartPlayback(parameters: LoadControl.Parameters) = base.shouldStartPlayback(parameters)
    override fun shouldContinuePreloading(playerId: PlayerId, timeline: Timeline,
                                          mediaPeriodId: MediaSource.MediaPeriodId, bufferedDurationUs: Long) =
        !com.github.avbox.osc.util.PlaybackPressure.constrained() &&
            base.shouldContinuePreloading(playerId, timeline, mediaPeriodId, bufferedDurationUs)

    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
        if (!base.shouldContinueLoading(parameters)) return false
        if (parameters.rebuffering) return true
        if (com.github.avbox.osc.util.PlaybackPressure.constrained()) {
            return parameters.bufferedDurationUs < profile.minMs * 1000L
        }
        if (parameters.playbackSpeed > 1f) return true
        return parameters.bufferedDurationUs < stream.ceilingMs(profile, bandwidth.bitrateEstimate) * 1000L
    }
}
