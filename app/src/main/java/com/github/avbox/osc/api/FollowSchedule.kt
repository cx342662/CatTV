package com.github.avbox.osc.api

import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.TmdbImages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate

internal object FollowSchedule {
    private const val WEEK = "一二三四五六日"
    private val weekly = Regex("""(?:每周|每週|每星期|周|週|星期)\s*([一二三四五六日天1-7])(?:\s*(至|到|[-~—])\s*(?:周|週|星期)?([一二三四五六日天1-7]))?""")
    private val extra = Regex("""^[、,，和及/]\s*([一二三四五六日天])""")

    private fun day(token: String) = token.toIntOrNull()?.minus(1) ?: WEEK.indexOf(token.replace('天','日'))

    fun fromText(text: String): Set<Int> {
        val result = mutableSetOf<Int>()
        for (line in text.split('。', '\n', '；')) {
            if (!line.contains("更新") && !line.contains("播出") && !line.contains("上线")) continue
            if (line.contains("每天") || line.contains("每日")) return (0..6).toSet()
            for (hit in weekly.findAll(line)) {
                val first = day(hit.groupValues[1])
                val last = hit.groupValues[3].takeIf { it.isNotBlank() }?.let(::day) ?: first
                for (offset in 0..((last - first + 7) % 7)) result += (first + offset) % 7
                var rest = line.substring(hit.range.last + 1).trimStart()
                while (true) {
                    val tag = extra.find(rest) ?: break
                    result += day(tag.groupValues[1])
                    rest = rest.drop(tag.value.length).trimStart()
                }
            }
        }
        return result
    }

    fun fromDates(values: List<String>, today: LocalDate = LocalDate.now()): Set<Int> {
        val dates = values.mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }.distinct().sorted()
        val next = dates.firstOrNull { !it.isBefore(today) }
        if (next != null) return dates.filter { !it.isBefore(next) && it.isBefore(next.plusDays(7)) }
            .map { it.dayOfWeek.value - 1 }.toSet()
        if (dates.isEmpty() || dates.last().isBefore(today.minusDays(7))) return emptySet()
        return dates.filter { it.isAfter(today.minusDays(15)) && it.minusWeeks(1) in dates }
            .map { it.dayOfWeek.value - 1 }.toSet()
    }

    suspend fun detect(info: VodInfo?, name: String?, source: String?, id: String?): Set<Int> = withContext(Dispatchers.IO) {
        val stated = listOfNotNull(info?.note, info?.playNote, info?.des).firstNotNullOfOrNull {
            fromText(it).takeIf { days -> days.isNotEmpty() }
        }
        if (stated != null) return@withContext stated
        if (name.isNullOrBlank() || !TmdbImages.isActive()) return@withContext emptySet()
        withTimeoutOrNull(6500L) {
            val year = info?.year ?: 0
            val key = TmdbPoster.bindingKey(source, id, name, year)
            val index = "entry_" + TmdbPoster.bindingKey(source, id, "", 0)
            val manual = TmdbPoster.binding(key) ?: KV.get<String>(index)?.let(TmdbPoster::binding)
            val detail = TmdbPoster.cachedDetail(name, year, info?.en, manual)
                ?: TmdbPoster.resolveDetail(name, year, info?.en, manual)
            if (detail?.mediaType != "tv" || detail.tmdbId <= 0) return@withTimeoutOrNull emptySet<Int>()
            val season = manual?.selectedSeason ?: TmdbApi.parseSeasonHint(name) ?: TmdbApi.parseSeasonHint(info?.playFlag)
                ?: detail.seasons.maxOfOrNull { it.seasonNumber } ?: 1
            fromDates(TmdbPoster.scheduleDates(detail.tmdbId, season.coerceAtLeast(1)))
        }.orEmpty()
    }
}
