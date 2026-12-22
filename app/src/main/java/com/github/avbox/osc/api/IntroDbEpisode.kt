package com.github.avbox.osc.api

import com.github.avbox.osc.bean.StreamLabels
import com.github.avbox.osc.bean.TmdbEpisodeRef
import com.github.avbox.osc.bean.TmdbSeason
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.data.EpisodeMatcher

internal object IntroDbEpisode {
    private val seasonEpisode = Regex("""(?i)S(\d{1,3})[ ._-]*E(?:P)?(\d{1,4})(?!\d)""")
    private val episodeLabel = Regex("""第\s*([0-9]+|[一二三四五六七八九十]+)\s*[集话話]""") // i18n: keep
    private val extra = Regex("""(?i)花絮|预告|預告|番外|特典|彩蛋|解说|解說|上集回顾|trailer|preview|^SP\d""") // i18n: keep

    data class Label(val season: Int?, val number: Int)

    fun parseLabel(info: VodInfo): Label? {
        val entries = info.seriesMap?.get(info.playFlag) ?: return null
        val label = entries.getOrNull(info.playIndex)?.name?.trim() ?: return null
        if (label.isEmpty() || StreamLabels.isQuality(label) || extra.containsMatchIn(label)) return null
        val code = seasonEpisode.find(label)
        val season = code?.groupValues?.get(1)?.toIntOrNull()
            ?: TmdbApi.parseSeasonHint(label)
            ?: info.skipMetadata?.season
            ?: TmdbApi.parseSeasonHint(info.name)
            ?: TmdbApi.parseSeasonHint(info.playFlag)
        val ordinal = episodeLabel.find(label)?.groupValues?.get(1)
        val number = when {
            code != null -> code.groupValues[2].toIntOrNull()
            ordinal != null -> ordinal.toIntOrNull() ?: TmdbApi.cnNumberToInt(ordinal)
            else -> EpisodeMatcher.extractEpisodeNumber(label)
        }?.takeIf { it in 1..9999 } ?: return null
        return Label(season, number)
    }

    fun resolve(info: VodInfo, seasons: List<TmdbSeason>): TmdbEpisodeRef? {
        val (season, number) = parseLabel(info) ?: return null
        val entries = info.seriesMap?.get(info.playFlag) ?: return null
        if (season != null) return TmdbEpisodeRef(season, number)
        val regular = seasons.filter { it.seasonNumber > 0 && it.episodeCount > 0 }
        if (regular.isEmpty()) return null
        val episodes = entries.indices.filterNot { extra.containsMatchIn(entries[it].name.orEmpty().trim()) }
        val only = regular.singleOrNull()
        if (only != null) {
            if (episodes.size > only.episodeCount || number > only.episodeCount) return null
            return TmdbEpisodeRef(only.seasonNumber, number)
        }
        val current = episodes.indexOf(info.playIndex)
        val index = if (info.reverseSort) episodes.lastIndex - current else current
        val mapped = TmdbApi.mapEpisodes(regular, episodes.size, null)?.getOrNull(index) ?: return null
        if (number == mapped.episodeNumber) return mapped
        return mapped.takeIf { episodes.size == regular.sumOf { it.episodeCount } && number == index + 1 }
    }
}
