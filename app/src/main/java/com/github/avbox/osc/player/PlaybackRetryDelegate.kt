package com.github.avbox.osc.player

import android.net.Uri
import android.text.TextUtils
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.data.EpisodeMatcher
import com.github.avbox.osc.player.core.DecodeDecision
import com.github.avbox.osc.player.core.RetryPolicy
import com.github.avbox.osc.player.core.SlowOpenSignal
import com.github.avbox.osc.player.core.VideoCodecInfo
import com.github.avbox.osc.player.engine.iso.IsoAudioFallback
import com.github.avbox.osc.player.engine.iso.IsoBandwidthGuard
import com.github.avbox.osc.player.engine.iso.IsoSessionSignal
import com.github.avbox.osc.player.engine.iso.IsoThroughput
import com.github.avbox.osc.player.engine.iso.stopsIsoBandwidthRetry
import com.github.avbox.osc.player.thirdparty.PlayerCatalog
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.AppLog
import org.json.JSONObject
import java.util.HashMap

class PlaybackRetryDelegate(private val host: Host) {

    interface Host {
        fun attemptState(): PlaybackAttemptState

        fun updateAttemptState(block: (PlaybackAttemptState) -> PlaybackAttemptState)

        fun view(): PlaybackViewBridge?

        fun playerCfg(): JSONObject?

        fun commitPlayerCfg(mutate: (JSONObject) -> Unit, persist: Boolean): Boolean

        fun vod(): VodInfo?

        fun updateSelection(flag: String?, index: Int)

        fun sourceBean(): SourceBean?

        fun currentSeries(flag: String?, index: Int): VodInfo.VodSeries?

        fun progressKey(): String?

        suspend fun getSavedProgress(url: String): Long

        fun inheritProgressFrom(key: String?, position: Long)

        fun videoCodecInfo(): VideoCodecInfo

        fun webPlayUrl(): String?

        fun webHeaderMap(): HashMap<String, String>?

        fun resolverHasFoundUrls(): Boolean

        fun resolverConsumeFoundUrl()

        fun lineFailed() {}
        fun play(reset: Boolean)

        fun playUrl(url: String, headers: HashMap<String, String>?)

        fun stopParse()

        fun initParseLoadFound()

        fun cancelPlayRequest()

        fun cancelPlayTimeout()

        fun startSwitchLinePlayTimeout(isoSession: Boolean)

        fun extendSwitchLinePlayTimeout(graceMs: Long)

        fun isPlaybackStarted(): Boolean

        fun isCrossContentReuseAllowed(): Boolean

        fun stopMusicSessionForFailedPlayback()

        fun closeCastPrepare()
    }

    private fun restoreAutoSwitchedPlayer() {
        val st = host.attemptState()
        if (st.autoSwitchedPlayerType < 0) return
        host.updateAttemptState { it.setReleaseIntent(true) }
        try {
            val cfg = requireNotNull(host.playerCfg())
            AppLog.i("echo-autoRetry restore player: " + cfg.optInt("pl", -1) + " -> " + st.autoSwitchedPlayerType)
            host.commitPlayerCfg({ it.put("pl", st.autoSwitchedPlayerType) }, false)
        } catch (th: Throwable) {
            AppLog.e("PlaybackController", th)
        } finally {
            host.updateAttemptState { it.copy(autoSwitchedPlayerType = -1) }
        }
    }

    private fun restoreAutoSwitchedDecode() {
        val st = host.attemptState()
        if (st.autoSwitchedDecodeOld == null) return
        host.updateAttemptState { it.copy(hasAutoSwitchedDecode = false) }
        try {
            val cfg = host.playerCfg()
            if (cfg != null) {
                AppLog.i("echo-autoRetry restore decode: " + cfg.optString(st.autoSwitchedDecodeKey, "") + " -> " + st.autoSwitchedDecodeOld)
                host.commitPlayerCfg({ it.put(st.autoSwitchedDecodeKey, st.autoSwitchedDecodeOld) }, false)
            }
        } catch (th: Throwable) {
            AppLog.e("PlaybackController", th)
        } finally {
            host.updateAttemptState { it.copy(autoSwitchedDecodeOld = null) }
        }
    }

    private fun exoLastErrorKind(): Int {
        try {
            val live = host.view()?.mediaPlayer()
            if (live is ExoPlayer) return live.lastErrorKind()
        } catch (ignored: Throwable) {
            AppLog.d("PlaybackController", "exo error kind probe failed")
        }
        return ExoPlayer.ERROR_KIND_UNKNOWN
    }

    private fun exoLastErrorTrackKind(): Int {
        try {
            val live = host.view()?.mediaPlayer()
            if (live is ExoPlayer) return live.lastErrorTrackKind()
        } catch (ignored: Throwable) {
            AppLog.d("PlaybackController", "exo error track kind probe failed")
        }
        return ExoPlayer.ERROR_TRACK_UNKNOWN
    }

    private fun exoLastErrorFormatId(): String? {
        try {
            val live = host.view()?.mediaPlayer()
            if (live is ExoPlayer) return live.lastErrorFormatId()
        } catch (ignored: Throwable) {
            AppLog.d("PlaybackController", "exo error format id probe failed")
        }
        return null
    }

    private fun tryAudioTrackFallback(): Boolean {
        val st = host.attemptState()
        if (st.hasAutoSwitchedAudioTrack) return false
        val webUrl = host.webPlayUrl() ?: return false
        if (TextUtils.isEmpty(webUrl)) return false
        val pid = IsoAudioFallback.pidOfFormatId(exoLastErrorFormatId())
        if (pid == null) {
            AppLog.i("echo-autoRetry audio track fallback: no pid")
            return false
        }
        host.updateAttemptState { it.copy(hasAutoSwitchedAudioTrack = true) }
        IsoAudioFallback.suppress(Uri.parse(webUrl).toString(), pid)
        AppLog.i("echo-autoRetry audio track fallback:$pid")
        val view = host.view()
        if (view != null && view.isPageAlive()) {
            view.runOnUi { view.toast(PlaybackController.str(R.string.player_audio_track_fallback_tip)) }
        }
        host.stopParse()
        host.initParseLoadFound()
        host.updateAttemptState { it.copy(playbackStarted = false) }
        if (view != null && !host.isCrossContentReuseAllowed()) view.releasePlayer()
        if (view != null) host.playUrl(webUrl, host.webHeaderMap())
        host.updateAttemptState { it.copy(hasAutoSwitchedAudioTrack = true) }
        return true
    }

    private fun tryVideoRecovery(): Boolean {
        val view = host.view() ?: return false
        val player = view.mediaPlayer() as? ExoPlayer ?: return false
        val position = player.videoRecoveryPositionMs ?: return false
        val st = host.attemptState()
        val url = host.webPlayUrl() ?: return false
        if (view.currentUrl() != url) return false
        val type = host.playerCfg()?.optInt("pl", 2) ?: return false
        val recovery = st.recoverVideo(position, url, type) ?: return false
        if (isoSessionLike(st) || !view.isPageAlive() || !PlayerCatalog.exists(3)) return false
        val headers = host.webHeaderMap()?.let { HashMap(it) }
        host.updateAttemptState { recovery }
        host.cancelPlayTimeout()
        host.stopParse()
        host.initParseLoadFound()
        AppLog.i("video recovery: retry with MPV at positionMs=$position")
        view.runOnUi { view.toast(PlaybackController.str(R.string.player_video_recovery)) }
        view.releasePlayer()
        host.playUrl(url, headers)
        return true
    }

    private fun tryDecodeFallback(): Boolean {
        if (exoLastErrorTrackKind() != ExoPlayer.ERROR_TRACK_VIDEO) return false
        val st = host.attemptState()
        val cfg = host.playerCfg() ?: return false
        if (st.hasAutoSwitchedDecode) return false
        if (cfg.optInt("pl", 2) >= 10) return false
        val decodeKey = "exo"
        val toSoftware = when (cfg.optString(decodeKey, "")) {
            "硬解码" -> true // i18n: keep
            "软解码" -> false // i18n: keep
            else -> return false
        }
        val codecInfo = host.videoCodecInfo()
        val currentCodec = codecInfo.decoderName
        val player = host.view()?.mediaPlayer() as? ExoPlayer ?: return false
        val candidate = player.compatibleDecoder(toSoftware)
        if (candidate == null || candidate == currentCodec) {
            AppLog.i("decode fallback skipped: no distinct compatible decoder software=$toSoftware current=$currentCodec")
            return false
        }
        if (toSoftware) {
            if (DecodeDecision.shouldSkipSoftDecodeFallback(
                    candidate,
                    currentCodec,
                    codecInfo.kind,
                )
            ) {
                AppLog.i("echo-autoRetry skip soft decode: software target already in use ($currentCodec)")
                return false
            }
        } else {
            val hardCandidate = candidate
            if (DecodeDecision.shouldSkipHardDecodeFallback(
                    hardCandidate,
                    currentCodec,
                    codecInfo.kind,
                )
            ) {
                AppLog.i(
                    "echo-autoRetry skip hard decode: kind=${codecInfo.kind}" +
                        " current=$currentCodec candidate=$hardCandidate",
                )
                return false
            }
        }
        val webUrl = host.webPlayUrl() ?: return false
        if (TextUtils.isEmpty(webUrl)) return false
        val position = host.view()?.currentPosition() ?: 0L
        val oldDecode = cfg.optString(decodeKey, "")
        if (!host.commitPlayerCfg({ it.put(decodeKey, if (toSoftware) "软解码" else "硬解码") }, false)) { // i18n: keep
            return false
        }
        if (position > 0L) host.inheritProgressFrom(host.progressKey(), position)
        AppLog.i(if (toSoftware) "echo-autoRetry hard->soft decode" else "echo-autoRetry soft->hard decode")
        host.updateAttemptState {
            it.copy(autoSwitchedDecodeOld = oldDecode, autoSwitchedDecodeKey = decodeKey, hasAutoSwitchedDecode = true,
                playbackStarted = false, hasRetriedSameUrlOnBoot = true)
        }
        host.stopParse()
        host.initParseLoadFound()
        val view = host.view()
        if (view != null && view.isPageAlive()) {
            val tip = if (toSoftware) {
                R.string.player_decode_fallback_tip
            } else {
                R.string.player_decode_fallback_hard_tip
            }
            view.runOnUi { view.toast(PlaybackController.str(tip)) }
        }
        view?.releasePlayer()
        if (view != null) host.playUrl(webUrl, host.webHeaderMap())
        return true
    }

    private fun dropRetryIfCastAborted(reason: String): Boolean {
        val st = host.attemptState()
        if (!st.castAborted) return false
        AppLog.i("echo-cast abort: drop retry ($reason)")
        host.cancelPlayRequest()
        host.stopParse()
        host.cancelPlayTimeout()
        return true
    }

    internal fun incompatibleDolbyVision(): Boolean =
        (host.view()?.mediaPlayer() as? MpvPlayer)?.incompatibleDolbyVision == true

    private fun transport() = (host.view()?.mediaPlayer() as? ExoPlayer)?.transport()
        ?.takeUnless { it == RetryPolicy.Transport.OTHER } ?: RetryPolicy.transport(host.attemptState().lastHttpStatus)

    fun retryAfterStartedError(): Boolean {
        if (dropRetryIfCastAborted("retryAfterStartedError")) return false
        // Reopening the same stream on the same output cannot restore P5 colors.
        if (incompatibleDolbyVision()) return false
        val st = host.attemptState()
        // Let autoRetry request a fresh URL, rather than replaying a rejected one.
        if (st.isAddressError() || transport() != RetryPolicy.Transport.OTHER) return false
        if (exoLastErrorKind() == ExoPlayer.ERROR_KIND_DECODE
            && exoLastErrorTrackKind() == ExoPlayer.ERROR_TRACK_AUDIO
        ) {
            return tryAudioTrackFallback()
        }
        if (exoLastErrorKind() == ExoPlayer.ERROR_KIND_DECODE && (tryVideoRecovery() || tryDecodeFallback())) return true
        if (isoSessionLike(st) && exoLastErrorKind() != ExoPlayer.ERROR_KIND_DECODE) {
            val view = host.view()
            val durationMs = view?.mediaPlayer()?.duration?.takeIf { it > 0L } ?: (view?.duration() ?: 0L)
            val verdict = IsoBandwidthGuard.evaluate(durationMs)
            if (verdict != null) {
                AppLog.i("echo-iso-bandwidth-mid:${verdict.measuredBytesPerSecond}:${verdict.requiredBytesPerSecond}")
                view?.showTip(PlaybackController.str(R.string.player_iso_bandwidth_low), false, true)
                host.updateAttemptState { it.copy(isoBandwidthSwitchTried = true, playbackStarted = false) }
                return false
            }
        }
        if (st.hasRetriedAfterStart) return false
        val webUrl = host.webPlayUrl() ?: return false
        if (TextUtils.isEmpty(webUrl)) return false
        host.updateAttemptState { it.copy(hasRetriedAfterStart = true, hasRetriedSameUrlOnBoot = true) }
        AppLog.i("echo-autoRetry retry after started error")
        val view = host.view()
        if (view != null && view.isPageAlive()) {
            view.runOnUi { view.toast(PlaybackController.str(R.string.player_play_error_retry)) }
        }
        host.stopParse()
        host.initParseLoadFound()
        host.updateAttemptState { it.copy(playbackStarted = false) }
        if (view != null && !host.isCrossContentReuseAllowed()) view.releasePlayer()
        if (view != null) host.playUrl(webUrl, host.webHeaderMap())
        return true
    }

    private fun retryWithFreshResolve(reason: String): Boolean {
        val st = host.attemptState()
        if (!st.usedPreloadedResult) return false
        host.updateAttemptState { it.copy(usedPreloadedResult = false, playbackStarted = false) }
        AppLog.i("echo-preload-stale: re-resolve current episode ($reason)")
        host.stopParse()
        host.initParseLoadFound()
        if (!host.isCrossContentReuseAllowed()) host.view()?.releasePlayer()
        host.play(false)
        return true
    }

    private fun exoLastErrorCodeName(): String? {
        try {
            val live = host.view()?.mediaPlayer()
            if (live is ExoPlayer) return live.lastErrorCodeName()
        } catch (ignored: Throwable) {
            AppLog.d("PlaybackController", "exo error code probe failed")
        }
        return null
    }

    private fun retryWithFreshResolveOnFormatError(): Boolean {
        if (!RetryPolicy.shouldRefreshResolve(exoLastErrorCodeName())) return false
        if (TextUtils.isEmpty(host.webPlayUrl())) return false
        val st = host.attemptState()
        if (st.hasRefreshedOnFormatError) return false
        host.updateAttemptState { it.copy(hasRefreshedOnFormatError = true, refreshKeepsProgress = true, playbackStarted = false) }
        AppLog.i("echo-autoRetry refresh resolve on malformed manifest")
        host.stopParse()
        host.initParseLoadFound()
        if (!host.isCrossContentReuseAllowed()) host.view()?.releasePlayer()
        host.play(false)
        return true
    }

    private suspend fun retryIsoHttpError(): Boolean {
        val st = host.attemptState()
        if (!isoSessionLike(st)) return false
        if (!RetryPolicy.isHttpStatusError(exoLastErrorCodeName())) return false
        if (st.hasRefreshedOnIsoHttpError) {
            AppLog.i("echo-iso-refresh-resolve-exhausted, try next line")
            return tryNextLineIfEnabled()
        }
        host.updateAttemptState { it.copy(hasRefreshedOnIsoHttpError = true, refreshKeepsProgress = true, playbackStarted = false) }
        AppLog.i("echo-iso-refresh-resolve")
        host.stopParse()
        host.initParseLoadFound()
        if (!host.isCrossContentReuseAllowed()) host.view()?.releasePlayer()
        host.play(false)
        return true
    }

    suspend fun autoRetry(): Boolean {
        if (dropRetryIfCastAborted("autoRetry")) return false
        val st = host.attemptState()
        val failure = transport()
        if (failure.delayMs < 0) return tryNextLineIfEnabled()
        val invalidContent = failure == RetryPolicy.Transport.INVALID_CONTENT
        if ((st.isAddressError() || invalidContent) && !isoSessionLike(st)) {
            if (invalidContent && host.resolverHasFoundUrls()) {
                host.resolverConsumeFoundUrl()
                return true
            }
            val key = host.progressKey()
            val refresh = st.refreshRejectedAddress(key, invalidContent) ?: return tryNextLineIfEnabled()
            if (st.playbackStarted) {
                val position = host.view()?.currentPosition() ?: 0L
                if (position > 0L) host.inheritProgressFrom(key, position)
            }
            host.updateAttemptState { refresh }
            host.stopParse()
            host.initParseLoadFound()
            if (!host.isCrossContentReuseAllowed()) host.view()?.releasePlayer()
            host.play(false)
            return true
        }
        if (st.videoRecoveryPositionMs != null || incompatibleDolbyVision()) return tryNextLineIfEnabled()
        if (exoLastErrorKind() == ExoPlayer.ERROR_KIND_DECODE && tryVideoRecovery()) return true
        if (retryWithFreshResolve("autoRetry")) return true
        if (retryIsoHttpError()) return true
        if (stopsIsoBandwidthRetry(isoSessionLike(st), st.isoBandwidthSwitchTried)) {
            AppLog.i("echo-iso-bandwidth-exhausted")
            return false
        }
        val currentTime = System.currentTimeMillis()
        if (currentTime - st.lastRetryTime > 60_000) {
            AppLog.i("echo-reset-autoRetryCount")
            host.updateAttemptState { it.resetAutoRetryLadder() }
        }
        host.updateAttemptState { it.copy(lastRetryTime = currentTime) }
        if (host.resolverHasFoundUrls()) {
            host.resolverConsumeFoundUrl()
            return true
        }
        val exoErrorKind = exoLastErrorKind()
        if (retryWithFreshResolveOnFormatError()) return true
        val webUrl = host.webPlayUrl()
        if (exoErrorKind != ExoPlayer.ERROR_KIND_DECODE
            && !host.attemptState().hasRetriedSameUrlOnBoot && !TextUtils.isEmpty(webUrl)
        ) {
            host.updateAttemptState { it.copy(hasRetriedSameUrlOnBoot = true) }
            if (failure.delayMs > 0) {
                val key = host.progressKey()
                val player = host.view()?.mediaPlayer()
                kotlinx.coroutines.delay(failure.delayMs)
                if (key != host.progressKey() || webUrl != host.webPlayUrl() || host.view()?.isPageAlive() != true ||
                    player !== host.view()?.mediaPlayer() || host.attemptState().switchStopPending ||
                    !host.attemptState().hasRetriedSameUrlOnBoot) return true
            }
            AppLog.i("echo-autoRetry replay transport=$failure")
            host.stopParse()
            host.initParseLoadFound()
            val view = host.view()
            if (view != null && !host.isCrossContentReuseAllowed()) view.releasePlayer()
            if (view != null) host.playUrl(requireNotNull(webUrl), host.webHeaderMap())
            return true
        }
        if (exoErrorKind == ExoPlayer.ERROR_KIND_DECODE
            && exoLastErrorTrackKind() == ExoPlayer.ERROR_TRACK_AUDIO
        ) {
            return tryAudioTrackFallback()
        }
        if (exoErrorKind == ExoPlayer.ERROR_KIND_DECODE && tryDecodeFallback()) return true
        if (failure != RetryPolicy.Transport.OTHER) return tryNextLineIfEnabled()
        if (webUrl != null) {
            val beforeSwitch = host.attemptState()
            if (beforeSwitch.allowSwitchPlayer && !beforeSwitch.hasAutoSwitchedPlayer) {
                AppLog.i("echo-autoRetry switch player and replay current url")
                val playerType = requireNotNull(host.playerCfg()).optInt("pl", -1)
                val view = host.view()
                val cfg = requireNotNull(host.playerCfg())
                val automaticMpv = cfg.optBoolean("autoKernel", false) && playerType == 2 && PlayerCatalog.exists(3) && exoErrorKind != ExoPlayer.ERROR_KIND_NETWORK
                val switchSkipped = if (automaticMpv) {
                    !host.commitPlayerCfg({ it.put("pl", 3) }, false)
                } else true
                host.updateAttemptState { it.copy(hasAutoSwitchedPlayer = true, allowSwitchPlayer = false) }
                if (!switchSkipped) {
                    val progressKey = host.progressKey()
                    val savedProgress = if (progressKey.isNullOrEmpty()) 0L else host.getSavedProgress(progressKey)
                    val position = maxOf(savedProgress, view?.currentPosition() ?: 0L)
                    host.inheritProgressFrom(progressKey, position)
                    host.updateAttemptState { it.copy(autoSwitchedPlayerType = playerType) }
                    host.stopParse()
                    host.initParseLoadFound()
                    if (view != null && !host.isCrossContentReuseAllowed()) view.releasePlayer()
                    if (view != null) host.playUrl(webUrl, host.webHeaderMap())
                    return true
                }
            }
            AppLog.i("echo-autoRetry current url failed after player switch, try next line")
            return tryNextLineIfEnabled()
        }
        return tryNextLineIfEnabled()
    }

    suspend fun tryNextLineIfEnabled(): Boolean {
        restoreAutoSwitchedPlayer()
        restoreAutoSwitchedDecode()
        if (host.attemptState().allowAutoSwitchLine && (KV.get(KVKeys.AUTO_SWITCH_LINE, KVKeys.AUTO_SWITCH_LINE_DEFAULT) as Boolean)) {
            return tryNextLine()
        }
        AppLog.i("echo-autoRetry line switching disabled")
        host.updateAttemptState { it.resetAutoRetryLadder() }
        return false
    }

    suspend fun tryNextLine(): Boolean {
        val vod = host.vod()
        val seriesMap = vod?.seriesMap
        if (vod == null || seriesMap == null || seriesMap.isEmpty()) {
            host.updateAttemptState { it.linesExhausted() }
            return false
        }
        val currentFlag = vod.playFlag
        val currentIndex = Math.max(vod.playIndex, 0)
        val currentSeries = host.currentSeries(currentFlag, currentIndex)
        if (!currentFlag.isNullOrEmpty()) {
            host.updateAttemptState { it.withTriedLine(currentFlag) }
        }
        host.lineFailed()
        val scores = RouteLearning.scores(vod.sourceKey, EpisodeMatcher.lineFlagsInDisplayOrder(vod))
        val next = EpisodeMatcher.nextRetryLine(vod, currentSeries, host.attemptState().triedLineFlags, scores)
        val view = host.view()
        if (next == null) {
            AppLog.i("echo-autoRetry all lines exhausted")
            host.updateAttemptState { it.linesExhausted() }
            return view != null && view.onLinesExhausted()
        }
        val (flagToSwitch, nextIndex) = next
        val preProgressKey = host.progressKey()
        val savedProgress = if (preProgressKey.isNullOrEmpty()) 0L else host.getSavedProgress(preProgressKey)
        val preProgress = Math.max(savedProgress, if (view == null) 0L else view.currentPosition())
        AppLog.i("echo-autoRetry switch line: " + vod.playFlag + " -> " + flagToSwitch)
        if (view != null && view.isPageAlive()) {
            view.runOnUi { view.toast(PlaybackController.str(R.string.player_switch_line, flagToSwitch)) }
        }
        host.updateSelection(flagToSwitch, nextIndex)
        host.updateAttemptState { it.onLineSwitched() }
        IsoSessionSignal.reset()
        host.inheritProgressFrom(preProgressKey, preProgress)
        host.play(false)
        return true
    }

    private fun abortIfCastPrepare(reason: String): Boolean {
        val st = host.attemptState()
        if (!st.castPrepareOnly) return false
        AppLog.i("echo-cast prepare aborted: $reason")
        host.cancelPlayRequest()
        host.stopParse()
        host.cancelPlayTimeout()
        host.closeCastPrepare()
        return true
    }

    private fun recoverStalledOpen(): Boolean {
        val view = host.view() ?: return false
        if (!view.isPageAlive()) return false
        val next = host.attemptState().recoverStalledOpen(host.progressKey()) ?: return false
        host.updateAttemptState { next }
        host.cancelPlayTimeout()
        host.cancelPlayRequest()
        host.stopParse()
        host.initParseLoadFound()
        view.releasePlayer()
        AppLog.i("echo-player: retry stalled startup once with a fresh player and source")
        host.play(false)
        return true
    }

    suspend fun handleResolvePlayUrlTimeout() {
        if (dropRetryIfCastAborted("resolveTimeout")) {
            host.stopMusicSessionForFailedPlayback()
            showErrorTip(PlaybackController.str(R.string.player_get_url_timeout))
            return
        }
        val st = host.attemptState()
        if (abortIfCastPrepare("resolveTimeout")) return
        // No URL yet: restarting the decoder alone would just reuse a stale result.
        if (recoverStalledOpen()) return
        if (retryWithFreshResolve("resolveTimeout")) return
        AppLog.i("echo-resolvePlayUrl timeout, try next line")
        host.cancelPlayRequest()
        host.stopParse()
        if (st.userPickedLine) {
            host.updateAttemptState { it.copy(userPickedLine = false) }
            host.stopMusicSessionForFailedPlayback()
            showErrorTip(PlaybackController.str(R.string.player_get_url_timeout))
            return
        }
        if (!tryNextLineIfEnabled()) {
            host.stopMusicSessionForFailedPlayback()
            showErrorTip(PlaybackController.str(R.string.player_get_url_timeout))
        }
    }

    suspend fun handleResolvePlayUrlFailed(err: String) {
        if (dropRetryIfCastAborted("resolveFailed")) {
            host.stopMusicSessionForFailedPlayback()
            showErrorTip(resolveFailedTip(err))
            return
        }
        val st = host.attemptState()
        AppLog.i("echo-resolvePlayUrl failed, try next line: $err")
        if (abortIfCastPrepare(err)) return
        host.cancelPlayRequest()
        host.stopParse()
        if (st.userPickedLine) {
            host.updateAttemptState { it.copy(userPickedLine = false) }
            host.cancelPlayTimeout()
            host.stopMusicSessionForFailedPlayback()
            showErrorTip(resolveFailedTip(err))
            return
        }
        if (tryNextLineIfEnabled()) return
        host.cancelPlayTimeout()
        host.stopMusicSessionForFailedPlayback()
        showErrorTip(resolveFailedTip(err))
    }

    private fun resolveFailedTip(err: String): String {
        val site = host.sourceBean()?.name?.trim().orEmpty()
        if (site.isEmpty()) return err
        val text = PlaybackController.str(R.string.player_site_failed, site, err)
        if (text.isEmpty()) return err
        AppLog.i("echo-resolve-failed tip: $text")
        return text
    }

    suspend fun handleSwitchLinePlayTimeout() {
        if (dropRetryIfCastAborted("switchLineTimeout")) {
            host.stopMusicSessionForFailedPlayback()
            showErrorTip(PlaybackController.str(R.string.player_play_timeout))
            return
        }
        val st = host.attemptState()
        val view = host.view()
        val state = view?.playState()
        AppLog.i("echo-switchLinePlay timeout state: $state, started: " + st.playbackStarted)
        if (abortIfCastPrepare("switchLineTimeout")) return
        val slowOpenExtend = st.localProxySession && !isoSessionLike(st) &&
            SlowOpenSignal.shouldExtend(host.isPlaybackStarted(), st.slowOpenExtended)
        if (slowOpenExtend) {
            host.updateAttemptState { it.copy(slowOpenExtended = true) }
            AppLog.i("echo-slow-open extend bytes=${SlowOpenSignal.bytes()} localProxy=${st.localProxySession}")
            host.extendSwitchLinePlayTimeout(PlaybackTimeouts.SLOW_OPEN_GRACE_MS)
            return
        }
        if (host.isPlaybackStarted()) {
            host.cancelPlayTimeout()
            view?.hideTipOnUiThread()
            return
        }
        if (IsoSessionSignal.consumeWindowExtension()) {
            AppLog.i("echo-iso-bdav-timeout-extend")
            host.updateAttemptState { it.copy(isoSession = true) }
            host.startSwitchLinePlayTimeout(true)
            return
        }
        if (host.attemptState().isoSession) {
            val durationMs = view?.mediaPlayer()?.duration?.takeIf { it > 0L } ?: (view?.duration() ?: 0L)
            AppLog.i(
                "echo-iso-bandwidth-probe:dur=$durationMs" +
                    ":bps=${IsoThroughput.bytesPerSecond()}:target=${IsoThroughput.targetLength()}",
            )
            val verdict = IsoBandwidthGuard.evaluate(durationMs)
            if (verdict != null) {
                AppLog.i("echo-iso-bandwidth:${verdict.measuredBytesPerSecond}:${verdict.requiredBytesPerSecond}")
                view?.showTip(PlaybackController.str(R.string.player_iso_bandwidth_low), false, true)
                host.stopParse()
                if (st.isoBandwidthSwitchTried) {
                    host.stopMusicSessionForFailedPlayback()
                    host.cancelPlayTimeout()
                    return
                }
                host.updateAttemptState { it.copy(isoBandwidthSwitchTried = true) }
                if (!tryNextLineIfEnabled()) {
                    host.stopMusicSessionForFailedPlayback()
                    host.cancelPlayTimeout()
                }
                return
            }
        }
        if (!isoSessionLike(st) && exoLastErrorKind() != ExoPlayer.ERROR_KIND_NETWORK &&
            !st.hasAutoSwitchedPlayer && !st.hasAutoSwitchedDecode) {
            // Prefer a known compatible alternate decoder before leaving the selected line.
            if (tryDecodeFallback()) return
            // With 0 x 0 output the codec often isn't known yet. Rebuild the idle kernel once.
            if (recoverStalledOpen()) return
        }
        AppLog.i("echo-switchLinePlay timeout, try next line")
        host.stopParse()
        if (st.hasAutoSwitchedPlayer) {
            if (!tryNextLineIfEnabled()) {
                host.stopMusicSessionForFailedPlayback()
                host.cancelPlayTimeout()
                showErrorTip(PlaybackController.str(R.string.player_play_timeout))
            }
            return
        }
        if (!autoRetry()) {
            host.stopMusicSessionForFailedPlayback()
            host.cancelPlayTimeout()
            showErrorTip(PlaybackController.str(R.string.player_play_timeout))
        }
    }

    private fun showErrorTip(err: String) {
        host.view()?.showTip(err, false, true)
    }

    private fun isoSessionLike(st: PlaybackAttemptState): Boolean =
        st.isoSession || IsoSessionSignal.escalated()
}
