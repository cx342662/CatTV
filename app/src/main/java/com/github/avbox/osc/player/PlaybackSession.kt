package com.github.avbox.osc.player

import com.github.avbox.osc.bean.VodInfo

class PlaybackSession internal constructor(
    vod: VodInfo,
    sourceKey: String?,
    userPickedLine: Boolean,
    private var remoteResume: RemoteResume?,
    private var clickedAtMs: Long = -1L,
) {
    constructor(vod: VodInfo, sourceKey: String?, userPickedLine: Boolean) : this(vod, sourceKey, userPickedLine, null)

    internal val awaitingRemotePosition get() = remoteResume != null

    internal fun takePlayClickMs(): Long = clickedAtMs.also { clickedAtMs = -1L }

    internal fun takeRemotePosition(key: String?, duration: Long, playing: Boolean): Long? {
        val pending = remoteResume ?: return null
        if (duration <= 0L && !playing) return null
        remoteResume = null
        return pending.consume(vod, key, duration)
    }

    private var vod: VodInfo = vod

    private val sourceKey: String = sourceKey ?: ""

    private val userPickedLine: Boolean = userPickedLine

    fun vod(): VodInfo = vod

    internal fun adoptVod(value: VodInfo) {
        vod = value
    }

    fun sourceKey(): String = sourceKey

    internal fun matchesVideo(expectedSource: String, expectedId: String?): Boolean =
        !expectedId.isNullOrBlank() && vod.id == expectedId &&
            sourceKey.ifBlank { vod.sourceKey.orEmpty() } == expectedSource

    fun userPickedLine(): Boolean = userPickedLine

    fun vodKey(): String = sourceKey + "|" + vod.id + "|" + vod.playFlag + "|"

    fun playbackKey(): String =
        vodKey() + vod.playIndex + "|" + vod.reverseSort + "|" + episodeName()

    private fun episodeName(): String =
        vod.seriesMap?.get(vod.playFlag)?.getOrNull(vod.playIndex)?.name.orEmpty()
}
