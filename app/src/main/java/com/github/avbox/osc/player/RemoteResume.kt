package com.github.avbox.osc.player

import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.data.AppGraph
import com.github.avbox.osc.data.WatchProgressIndex
import com.github.avbox.osc.data.WatchProgressStore
import com.github.avbox.osc.sync.RemoteWatch
import com.github.avbox.osc.util.HistoryHelper
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.MD5

internal fun VodInfo.playerProgressKey(flag: String?, index: Int, episode: String?) =
    sourceKey + id + flag + index + episode

internal class RemoteResume private constructor(
    val item: RemoteWatch.Item,
    val flag: String,
    val index: Int,
    private val owner: String,
    private val progressKey: String,
    private val savedIndex: String,
) {
    fun matches(info: VodInfo, actualKey: String?, duration: Long): Boolean {
        if (info.playFlag != flag || info.playIndex != index || WatchProgressStore.ownerOf(info) != owner) return false
        val name = info.seriesMap?.get(flag)?.getOrNull(index)?.name ?: return false
        return actualKey == progressKey && info.playerProgressKey(flag, index, name) == progressKey &&
            RemoteWatch.matches(item, info.name, name, duration)
    }

    private val createdAt = System.nanoTime()
    private var consumed = false

    internal fun eligible(incognito: Boolean, currentIndex: String): Boolean =
        !consumed && !incognito && savedIndex == currentIndex && System.nanoTime() - createdAt < 300_000_000_000L

    private fun currentIndex() = KV.get(WatchProgressIndex.keyOf(owner), "")

    fun active(info: VodInfo): Boolean =
        matches(info, progressKey, 0L) && eligible(HistoryHelper.isIncognito(), currentIndex())

    fun consume(
        info: VodInfo, key: String?, duration: Long,
        incognito: Boolean = HistoryHelper.isIncognito(), raw: String = currentIndex(),
    ): Long? {
        val valid = duration > 0L && matches(info, key, duration) && eligible(incognito, raw)
        consumed = true
        return item.positionMs.takeIf { valid }
    }

    companion object {
        suspend fun forDetail(item: RemoteWatch.Item, info: VodInfo, localTime: Long): RemoteResume? {
            if (HistoryHelper.isIncognito()) return null
            val owner = WatchProgressStore.ownerOf(info) ?: return null
            val indexKey = WatchProgressIndex.keyOf(owner)
            val raw = KV.get(indexKey, "")
            val candidate = find(info, item, localTime, raw) ?: return null
            val hash = MD5.string2MD5(candidate.progressKey) ?: return null
            val cache = AppGraph.cacheRepository
            return WatchProgressStore.submitAndAwait {
                if (KV.get(indexKey, "") != raw) return@submitAndAwait null
                val pos = cache.get(hash)?.toString()?.toLongOrNull() ?: 0L
                if (pos > 0L && candidate.progressKey !in WatchProgressIndex.decode(raw)?.eps.orEmpty()) return@submitAndAwait null
                val duration = cache.get(hash + "_duration") as? Long ?: 0L
                val name = info.seriesMap?.get(candidate.flag)?.getOrNull(candidate.index)?.name
                candidate.takeIf { RemoteWatch.matches(item, info.name, name, duration) }
            }
        }

        fun find(info: VodInfo, item: RemoteWatch.Item, localTime: Long, raw: String): RemoteResume? {
            if (item.favorite || item.positionMs <= 0L || item.title.isBlank() || info.name.isNullOrBlank()) return null
            if (item.durationMs > 0L && item.positionMs >= item.durationMs) return null
            val owner = WatchProgressStore.ownerOf(info) ?: return null
            val latest = if (raw.isBlank()) 0L else WatchProgressIndex.decode(raw)?.at ?: return null
            val local = maxOf(localTime, latest)
            if (local > 0L && local >= item.updatedAt) return null
            val lines = info.seriesMap ?: return null
            for (flag in (listOf(info.playFlag) + lines.keys).filterNotNull().distinct()) {
                val entries = lines[flag] ?: continue
                val index = entries.indices.singleOrNull { i ->
                    !entries[i].url.isNullOrBlank() && RemoteWatch.matches(item, info.name, entries[i].name, 0L)
                } ?: continue
                return RemoteResume(item, flag, index, owner, info.playerProgressKey(flag, index, entries[index].name), raw)
            }
            return null
        }
    }
}
