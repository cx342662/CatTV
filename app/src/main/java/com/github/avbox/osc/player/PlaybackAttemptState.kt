package com.github.avbox.osc.player

data class PlaybackAttemptState(
    val allowSwitchPlayer: Boolean = true,
    val hasAutoSwitchedPlayer: Boolean = false,
    val autoSwitchedPlayerType: Int = -1,
    val hasAutoSwitchedDecode: Boolean = false,
    val hasAutoSwitchedAudioTrack: Boolean = false,
    val autoSwitchedDecodeOld: String? = null,
    val autoSwitchedDecodeKey: String = "exo",
    val hasRetriedAfterStart: Boolean = false,
    val usedPreloadedResult: Boolean = false,
    val hasRetriedSameUrlOnBoot: Boolean = false,
    val hasRefreshedOnFormatError: Boolean = false,
    val refreshKeepsProgress: Boolean = false,
    val playbackStarted: Boolean = false,
    val playTimeoutBasePosition: Long = 0,
    val triedLineFlags: Set<String> = emptySet(),
    val lastRetryTime: Long = 0,
    val userPickedLine: Boolean = false,
    val allowAutoSwitchLine: Boolean = true,
    val switchIntent: SwitchIntent = SwitchIntent.NONE,
    val switchStopPending: Boolean = false,
    val pendingInheritKey: String? = null,
    val pendingInheritProgress: Long = 0,
    val switchingPlayback: Boolean = false,
    val castPrepareOnly: Boolean = false,
    val isoSession: Boolean = false,
    val hasRefreshedOnIsoHttpError: Boolean = false,
    val isoBandwidthSwitchTried: Boolean = false,
    val localProxySession: Boolean = false,
    val slowOpenExtended: Boolean = false,
    val lastHttpStatus: Int = 0,
    val lastFailureHint: Int = 0,
    val refreshedHttpKey: String? = null,
    val castAborted: Boolean = false,
    val skipEndPending: Boolean = true,
    val recoveredOpenKey: String? = null,
    val videoRecoveryPositionMs: Long? = null,
    val retryPosition: RetryPosition? = null,
) {

    data class RetryPosition(val key: String, val positionMs: Long)

    internal fun canFinishSwitch(hasAudio: Boolean, playing: Boolean): Boolean =
        switchingPlayback && !switchStopPending && (hasAudio || (playing && playbackStarted))

    internal fun interruptedAt(key: String?, positionMs: Long, live: Boolean): PlaybackAttemptState {
        if (!playbackStarted || key.isNullOrBlank() || positionMs <= 0 || live ||
            switchStopPending || castAborted || castPrepareOnly) return this
        return copy(retryPosition = RetryPosition(key, positionMs))
    }

    internal fun takeRetryPosition(key: String?): Transition<Long?> =
        Transition(if (retryPosition == null) this else copy(retryPosition = null),
            retryPosition?.takeIf { it.key == key }?.positionMs)

    enum class SwitchIntent { NONE, REUSE, REBUILD }

    data class Transition<T>(val state: PlaybackAttemptState, val value: T)

    fun beginSession(): PlaybackAttemptState = copy(
        retryPosition = null,
        videoRecoveryPositionMs = null,
        refreshedHttpKey = null,
        recoveredOpenKey = null,
        playbackStarted = false,
        switchStopPending = false,
        autoSwitchedDecodeOld = null,
        castAborted = false,
        hasRefreshedOnFormatError = false,
        refreshKeepsProgress = false,
        isoBandwidthSwitchTried = false,
        localProxySession = false,
        slowOpenExtended = false,
        lastHttpStatus = 0,
        lastFailureHint = 0,
    )

    // Survive play(false) and retry counters resetting during the same attempt.
    internal fun recoverStalledOpen(key: String?): PlaybackAttemptState? {
        if (key.isNullOrBlank() || key == recoveredOpenKey || playbackStarted || switchStopPending ||
            castPrepareOnly || castAborted || isoSession || lastHttpStatus >= 400) return null
        return copy(recoveredOpenKey = key, refreshKeepsProgress = true, usedPreloadedResult = false)
    }

    fun beginNewPlay(): PlaybackAttemptState = copy(
        videoRecoveryPositionMs = null,
        playbackStarted = false,
        playTimeoutBasePosition = 0,
        allowSwitchPlayer = true,
        hasAutoSwitchedPlayer = false,
        hasAutoSwitchedDecode = false,
        hasAutoSwitchedAudioTrack = false,
        hasRetriedAfterStart = false,
        hasRetriedSameUrlOnBoot = false,
        usedPreloadedResult = false,
        isoSession = false,
        hasRefreshedOnIsoHttpError = false,
        localProxySession = false,
        slowOpenExtended = false,
        lastHttpStatus = 0,
        lastFailureHint = 0,
    )

    fun userSelfRescue(): PlaybackAttemptState = copy(
        retryPosition = null,
        refreshedHttpKey = null,
        recoveredOpenKey = null,
        hasAutoSwitchedPlayer = false,
        hasRetriedAfterStart = false,
        hasRetriedSameUrlOnBoot = false,
        hasRefreshedOnFormatError = false,
        hasRefreshedOnIsoHttpError = false,
        isoBandwidthSwitchTried = false,
    )

    fun stoppedForSourceSwitch(): PlaybackAttemptState = copy(
        retryPosition = null,
        playbackStarted = false,
        playTimeoutBasePosition = 0,
        switchIntent = SwitchIntent.NONE,
        switchStopPending = true,
    )

    fun resetAutoRetryLadder(): PlaybackAttemptState = copy(
        allowSwitchPlayer = true,
        hasAutoSwitchedPlayer = false,
        hasAutoSwitchedAudioTrack = false,
        hasRetriedSameUrlOnBoot = false,
        hasRefreshedOnFormatError = false,
        hasRefreshedOnIsoHttpError = false,
        triedLineFlags = emptySet(),
    )

    fun onLineSwitched(): PlaybackAttemptState = copy(
        retryPosition = null,
        videoRecoveryPositionMs = null,
        refreshedHttpKey = null,
        recoveredOpenKey = null,
        allowSwitchPlayer = true,
        hasAutoSwitchedPlayer = false,
        hasRefreshedOnFormatError = false,
        hasRefreshedOnIsoHttpError = false,
        slowOpenExtended = false,
        switchIntent = if (switchIntent == SwitchIntent.REBUILD) SwitchIntent.REBUILD else SwitchIntent.REUSE,
    )

    // This is an in-memory override for this stream only. Never rewrite the user's player setting.
    internal fun recoverVideo(positionMs: Long, url: String, playerType: Int): PlaybackAttemptState? {
        if (playerType != 2 || !allowSwitchPlayer || hasAutoSwitchedPlayer || videoRecoveryPositionMs != null ||
            (hasAutoSwitchedDecode && autoSwitchedDecodeOld == null) ||
            castPrepareOnly || castAborted || switchStopPending || isoSession || lastHttpStatus >= 400) return null
        if (!url.startsWith("https://", true) && !url.startsWith("http://", true) &&
            !url.startsWith("file://", true) && !url.startsWith("/")) return null
        return copy(
            videoRecoveryPositionMs = positionMs.coerceAtLeast(0),
            hasAutoSwitchedPlayer = true,
            allowSwitchPlayer = false,
            hasRetriedAfterStart = true,
            hasRetriedSameUrlOnBoot = true,
            usedPreloadedResult = false,
            playbackStarted = false,
        )
    }

    // Keep this guard across beginNewPlay(): refreshing an address starts the same episode again.
    internal fun isAddressError(): Boolean = !isoSession && (lastHttpStatus == 403 || lastHttpStatus == 410 || lastHttpStatus == 404 || lastHttpStatus == 416)

    internal fun isForbiddenRefresh(key: String?): Boolean =
        lastHttpStatus == 403 && refreshKeepsProgress && !key.isNullOrBlank() && key == refreshedHttpKey

    internal fun refreshRejectedAddress(key: String?, invalidContent: Boolean = false): PlaybackAttemptState? {
        if (isoSession || (!invalidContent && !isAddressError()) || key.isNullOrBlank() || key == refreshedHttpKey) return null
        return copy(
            refreshedHttpKey = key,
            usedPreloadedResult = false,
            refreshKeepsProgress = true,
            playbackStarted = false,
        )
    }

    internal fun canUsePreload(key: String?): Boolean =
        !key.isNullOrBlank() && key != refreshedHttpKey && key != recoveredOpenKey

    fun consumeRefreshKeepsProgress(): Transition<Boolean> =
        Transition(copy(refreshKeepsProgress = false), refreshKeepsProgress)

    fun linesExhausted(): PlaybackAttemptState = copy(triedLineFlags = emptySet())

    fun consumeSkipEnd(): PlaybackAttemptState = copy(skipEndPending = false)

    fun withTriedLine(flag: String): PlaybackAttemptState = copy(triedLineFlags = triedLineFlags + flag)

    fun setReuseIntent(reuse: Boolean): PlaybackAttemptState {
        if (reuse) {
            return if (switchIntent == SwitchIntent.NONE) copy(switchIntent = SwitchIntent.REUSE) else this
        }
        return if (switchIntent == SwitchIntent.REUSE) copy(switchIntent = SwitchIntent.NONE) else this
    }

    fun setReleaseIntent(release: Boolean): PlaybackAttemptState {
        if (release) return copy(switchIntent = SwitchIntent.REBUILD)
        return if (switchIntent == SwitchIntent.REBUILD) copy(switchIntent = SwitchIntent.NONE) else this
    }

    fun consumeReuseIntent(): Transition<Boolean> =
        Transition(copy(switchIntent = SwitchIntent.NONE), switchIntent == SwitchIntent.REUSE)

    fun clearSessionFlags(): PlaybackAttemptState = copy(switchingPlayback = false)

    fun abortCastSession(): PlaybackAttemptState = copy(castPrepareOnly = false, castAborted = true)

    fun clearCastAbort(): Transition<Boolean> {
        if (!castAborted) return Transition(this, false)
        return Transition(copy(castAborted = false), true)
    }
}
