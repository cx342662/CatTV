package com.github.avbox.osc.data

import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.bean.DiskFileLabel
import java.util.ArrayList

object EpisodeMatcher {

    @JvmStatic
    fun lineFlagsInDisplayOrder(vod: VodInfo?): List<String> {
        val lineFlags = ArrayList<String>()
        if (vod == null) {
            return lineFlags
        }
        val seriesMap = vod.seriesMap ?: return lineFlags
        val seriesFlags = vod.seriesFlags
        if (seriesFlags != null) {
            for (flag in seriesFlags) {
                val name = flag.name
                if (!name.isNullOrEmpty() && seriesMap.containsKey(name) && !lineFlags.contains(name)) {
                    lineFlags.add(name)
                }
            }
        }
        for (flag in seriesMap.keys) {
            if (!flag.isNullOrEmpty() && !lineFlags.contains(flag)) {
                lineFlags.add(flag)
            }
        }
        return lineFlags
    }

    @JvmStatic
    fun lineFlagIndex(lineFlags: List<String>?, currentFlag: String?): Int {
        if (lineFlags == null || currentFlag.isNullOrEmpty()) {
            return -1
        }
        for (i in lineFlags.indices) {
            if (currentFlag == lineFlags[i]) {
                return i
            }
        }
        return -1
    }

    @JvmStatic
    fun sameEpisodeIndex(currentSeries: VodInfo.VodSeries?, targetList: List<VodInfo.VodSeries>?, fallbackIndex: Int): Int {
        if (targetList.isNullOrEmpty()) return 0
        val matched = matchingEpisodeIndex(currentSeries, targetList)
        return if (matched >= 0) matched else fallbackIndex.coerceIn(targetList.indices)
    }

    internal fun matchingEpisodeIndex(current: VodInfo.VodSeries?, targets: List<VodInfo.VodSeries>?): Int {
        val name = current?.name?.takeIf { it.isNotBlank() } ?: return -1
        if (targets.isNullOrEmpty()) return -1
        val exact = targets.indexOfFirst { name.equals(it.name, ignoreCase = true) }
        if (exact >= 0) return exact
        val label = DiskFileLabel.forMatching(name)
        var best = 0
        var index = -1
        for (i in targets.indices) {
            val score = score(name, label, targets[i].name)
            if (score > best) {
                best = score
                index = i
                if (best == 90 || best == 80 && label.season == null) break
            }
        }
        return index
    }

    internal fun restoredIndex(saved: VodInfo?, targets: List<VodInfo.VodSeries>?): Int {
        if (saved == null || targets.isNullOrEmpty()) return 0
        val index = saved.playIndex.coerceIn(targets.indices)
        val previous = saved.seriesMap?.get(saved.playFlag)?.getOrNull(saved.playIndex)
        val label = previous?.name?.takeIf { it.isNotBlank() } ?: saved.playNote.orEmpty()
        if (label.isBlank() || label == targets[index].name) return index
        return sameEpisodeIndex(VodInfo.VodSeries(label, null), targets, index)
    }

    internal fun retryEpisodeIndex(
        current: VodInfo.VodSeries?,
        targets: List<VodInfo.VodSeries>,
        fallback: Int,
        fromMultipleEpisodes: Boolean = false,
    ): Int {
        val index = matchingEpisodeIndex(current, targets).takeIf { it >= 0 } ?: fallback
        if (index !in targets.indices) return -1
        val from = DiskFileLabel.forMatching(current?.name)
        val to = DiskFileLabel.forMatching(targets[index].name)
        if (fromMultipleEpisodes && targets.size == 1 && (from.episode == null || to.episode == null)) return -1
        return if (from.conflictsWith(to)) -1 else index
    }

    internal fun nextRetryLine(
        vod: VodInfo,
        current: VodInfo.VodSeries?,
        tried: Set<String>,
        scores: Map<String,Int> = emptyMap(),
    ): Pair<String, Int>? {
        val lines = vod.seriesMap ?: return null
        val flags = lineFlagsInDisplayOrder(vod)
        val start = lineFlagIndex(flags, vod.playFlag) + 1
        val multiple = (lines[vod.playFlag]?.size ?: 0) > 1
        val ordered = flags.indices.map { flags[(start + it) % flags.size] }
        for (flag in ordered.sortedByDescending { scores[it] ?: 0 }) {
            if (flag == vod.playFlag || flag in tried) continue
            val targets = lines[flag] ?: continue
            val index = retryEpisodeIndex(current, targets, vod.playIndex, multiple)
            if (index >= 0) return flag to index
        }
        return null
    }

    @JvmStatic
    fun episodeMatchScore(currentName: String?, currentEpisode: Int, targetName: String?): Int {
        if (currentName.isNullOrEmpty()) return 0
        val label = DiskFileLabel.forMatching(currentName).copy(episode = currentEpisode.takeIf { it >= 0 })
        return score(currentName, label, targetName)
    }

    private fun score(name: String, label: DiskFileLabel, target: String?): Int {
        if (target.isNullOrEmpty()) return 0
        if (target.equals(name, ignoreCase = true)) return 100
        val other = DiskFileLabel.forMatching(target)
        if (label.conflictsWith(other)) return 0
        if (label.episode != null) {
            if (label.episode != other.episode) return 0
            return if (label.season != null && label.season == other.season) 90 else 80
        }
        if (name.length >= 2 && target.contains(name, ignoreCase = true)) return 70
        if (target.length >= 2 && name.contains(target, ignoreCase = true)) return 60
        return 0
    }

    @JvmStatic
    fun extractEpisodeNumber(name: String?): Int = DiskFileLabel.forMatching(name).episode ?: -1
}
