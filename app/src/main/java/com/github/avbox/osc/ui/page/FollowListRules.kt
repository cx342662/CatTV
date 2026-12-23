package com.github.avbox.osc.ui.page

import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.data.FollowDays

internal object FollowListRules {
    private val numbered = Regex("""(?i)^(?:第\s*|(?:EP?|episode)[. ]*)?(\d{1,4})(?:\s*[集期话話](?:\s.*)?|\.[a-z0-9]{1,5})?$""")
    private val updated = Regex("""(?:更新至|更新到|全)\s*(\d{1,4})\s*[集期话話]""")

    private fun number(label: String?) = numbered.matchEntire(label.orEmpty().trim())
        ?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..5000 && it !in 1900..2099 }

    fun latest(video: Movie.Video, line: String?): Int? {
        val sources = video.urlBean?.infoList.orEmpty()
        fun last(source: Movie.Video.UrlBean.UrlInfo): Int? {
            val ids = source.beanList.orEmpty().mapNotNull { number(it.name) }.distinct()
            return ids.maxOrNull()?.takeIf { ids.size > 1 }
        }
        return sources.firstOrNull { !line.isNullOrEmpty() && it.flag == line }?.let(::last)
            ?: sources.mapNotNull(::last).maxOrNull()
            ?: listOf(video.note, video.state).firstNotNullOfOrNull {
                updated.find(it.orEmpty())?.groupValues?.get(1)?.toIntOrNull()?.takeIf { count -> count in 1..5000 }
            }
    }

    fun current(history: VodInfo?, total: Int): Int? {
        if (history == null) return 0
        val label = history.playNote
        if (label.isNotBlank()) return number(label)?.takeIf { it <= total }
        val pos = if (history.reverseSort) {
            val size = history.seriesMap?.get(history.playFlag)?.size ?: return null
            size - history.playIndex
        } else history.playIndex + 1
        return pos.takeIf { it in 1..total }
    }

    fun behind(history: VodInfo?, total: Int?): Int? =
        total?.let { count -> current(history, count)?.let { count - it } }


    fun nextAiring(days: Set<Int>, hour: Int, now: java.time.ZonedDateTime): java.time.ZonedDateTime? =
        (0L..7L).asSequence().map { now.toLocalDate().plusDays(it) }
            .filter { it.dayOfWeek.value - 1 in days }
            .map { it.atTime(hour.coerceIn(0, 23), 0).atZone(now.zone) }
            .firstOrNull { it.isAfter(now) }

    fun dayCounts(items: List<FollowEntry>): Map<Int, Int> =
        items.flatMap { entry ->
            FollowDays.decode(entry.follow.updateDays) - entry.watchedDays
        }.groupingBy { it }.eachCount()

    fun visible(items: List<FollowEntry>, day: Int?): List<FollowEntry> =
        if (day == null) {
            items.sortedByDescending { it.follow.addedTime }
        } else {
            items.filter { day in FollowDays.decode(it.follow.updateDays) }
                .sortedWith(compareBy({ it.follow.updateHour }, { -it.follow.addedTime }))
        }

    fun isWatched(entry: FollowEntry, day: Int?): Boolean {
        if (day != null) return day in entry.watchedDays
        val days = FollowDays.decode(entry.follow.updateDays)
        return days.isNotEmpty() && entry.watchedDays.containsAll(days)
    }
}
