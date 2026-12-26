package com.github.avbox.osc.ui.page

import com.github.avbox.osc.api.TmdbPoster
import com.github.avbox.osc.bean.TmdbEpisode
import com.github.avbox.osc.data.FollowDays
import com.github.avbox.osc.data.FollowWatched
import com.github.avbox.osc.util.KV
import kotlinx.coroutines.*
import java.time.LocalDate

internal data class DeskItem(
    val entry: FollowEntry,
    val date: LocalDate,
    val ref: String,
    val watched: Boolean,
    val key: String? = null,
)

internal fun datedEpisodes(entry: FollowEntry, tv: Int, rows: List<TmdbEpisode>): List<DeskItem> =
    rows.filter { it.seasonNumber > 0 && it.episodeNumber > 0 }
        .groupBy { "S${it.seasonNumber} E${it.episodeNumber}" }
        .mapNotNull { (ref, copies) ->
            val date = copies.mapNotNull { row ->
                row.airDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            }.distinct().singleOrNull() ?: return@mapNotNull null
            DeskItem(entry, date, ref, false, "desk_${entry.follow.id}_${entry.follow.addedTime}_${tv}_$ref")
        }

internal fun weeklyReminders(entries: List<FollowEntry>, today: LocalDate): List<DeskItem> {
    val monday = today.minusDays(today.dayOfWeek.value - 1L)
    return entries.flatMap { entry ->
        FollowDays.decode(entry.follow.updateDays).map { index ->
            DeskItem(entry, monday.plusDays(index.toLong()),
                entry.follow.updateHour.toString().padStart(2, '0') + ":00", index in entry.watchedDays)
        }
    }.sortedWith(compareBy({ it.date }, { it.ref }))
}

internal suspend fun calendarRows(entries: List<FollowEntry>, force: Boolean, publish: (List<DeskItem>) -> Unit) {
    val all = mutableListOf<DeskItem>()
    for (batch in entries.chunked(2)) {
        all += coroutineScope {
            batch.map { entry ->
                async(Dispatchers.IO) {
                    val row = entry.follow
                    try {
                        val result = withTimeoutOrNull(8500L) {
                            TmdbPoster.calendarEpisodes(row.sourceKey, row.vodId, row.name.orEmpty(), entry.history?.year ?: 0, force)
                        } ?: return@async emptyList<DeskItem>()
                        datedEpisodes(entry, result.first, result.second).map {
                            it.copy(watched = KV.get(it.key.orEmpty(), false))
                        }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        emptyList()
                    }
                }
            }.awaitAll().flatten()
        }
        publish(all.sortedBy { it.date })
    }
}

internal suspend fun markDeskItem(item: DeskItem): Boolean = withContext(Dispatchers.IO) {
    val key = item.key
    if (key != null) return@withContext KV.put(key, !item.watched)
    val week = FollowWatched.weekStart()
    val index = item.date.toEpochDay() - week
    if (index !in 0L..6L) return@withContext false
    val owner = FollowWatched.ownerOf(item.entry.follow.sourceKey, item.entry.follow.vodId)
    val day = setOf(index.toInt())
    if (item.watched) FollowWatched.clear(owner, day, week) else FollowWatched.mark(owner, day, week)
    true
}
