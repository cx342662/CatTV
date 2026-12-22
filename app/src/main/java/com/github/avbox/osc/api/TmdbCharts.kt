package com.github.avbox.osc.api

import com.github.avbox.osc.bean.ChartFeed
import com.github.avbox.osc.bean.PlatformFilter
import com.github.avbox.osc.bean.ChartPage
import com.github.avbox.osc.bean.ChartTitle
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.osc.util.TmdbImages
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private val posterPath = Regex("/[A-Za-z0-9_-]{3,128}\\.(jpg|png|webp)", RegexOption.IGNORE_CASE)

private fun JsonObject.field(name: String): String = get(name)
    ?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()

internal fun parseChart(json: String, feed: ChartFeed, page: Int): ChartPage {
    val root = JsonParser.parseString(json).asJsonObject
    require(root.field("page").toIntOrNull()?.let { it == page } != false)
    val rows = requireNotNull(root.getAsJsonArray("results"))
    val items = rows.mapNotNull { row ->
        val entry = row.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
        if (entry.field("adult").equals("true", true)) return@mapNotNull null
        val type = entry.field("media_type").ifEmpty { feed.type.orEmpty() }
        if (type !in listOf("movie", "tv") || (feed.type != null && feed.type != type)) return@mapNotNull null
        val tv = type == "tv"
        val id = entry.field("id").toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
        val name = entry.field(if (tv) "name" else "title")
            .ifBlank { entry.field(if (tv) "original_name" else "original_title") }
        if (name.isBlank()) return@mapNotNull null
        ChartTitle(
            id, type, name,
            entry.field(if (tv) "first_air_date" else "release_date").take(4).toIntOrNull() ?: 0,
            entry.field("poster_path").takeIf(posterPath::matches).orEmpty(),
            entry.field("vote_average").toDoubleOrNull()?.takeIf { it in 0.0..10.0 } ?: 0.0,
            entry.field("backdrop_path").takeIf(posterPath::matches).orEmpty(),
            entry.field("first_air_date").takeIf { it.length == 10 }.orEmpty(),
        )
    }.distinctBy { it.type to it.id }
    val last = (root.field("total_pages").toIntOrNull() ?: page).coerceAtMost(500)
    return ChartPage(items, items.isNotEmpty() && page < last)
}

internal fun platformParams(feed: ChartFeed, filter: PlatformFilter?): Map<String, String> {
    require(feed.network > 0)
    return buildMap {
        put("with_networks", feed.network.toString())
        put("sort_by", if (filter?.latest == true) "first_air_date.desc" else "popularity.desc")
        if (filter != null) {
            filter.first?.let { put("first_air_date.gte", it) }
            put("first_air_date.lte", filter.last)
            put("include_null_first_air_dates", "false")
        }
    }
}

internal fun topicParams(feed: ChartFeed, today: LocalDate = LocalDate.now()): Map<String, String> {
    require(feed.isTopic)
    return buildMap {
        put("include_adult", "false")
        put("sort_by", "popularity.desc")
        if (feed.origin.isNotEmpty()) put("with_origin_country", feed.origin)
        if (feed.genre > 0) put("with_genres", feed.genre.toString())
        put(if (feed.type == "movie") "primary_release_date.lte" else "first_air_date.lte", today.toString())
    }
}

internal class TmdbCharts(
    private val fetch: suspend (ChartFeed, Int, PlatformFilter?) -> String = { feed, page, filter ->
        TmdbApi.chart(TmdbImages.apiKey(), KV.get(KVKeys.TMDB_API_BASE, ""), feed, page, filter)
    },
    private val now: () -> Long = System::currentTimeMillis,
) {
    private data class Cached(val epoch: Int, val savedAt: Long, val page: ChartPage)
    data class Result(val page: ChartPage, val stale: Boolean = false)
    private val firstPages = linkedMapOf<Pair<ChartFeed, PlatformFilter?>, Cached>()

    suspend fun load(feed: ChartFeed, page: Int, epoch: Int, refresh: Boolean, filter: PlatformFilter? = null): Result? {
        val key = feed to filter
        val old = firstPages[key]?.takeIf { page == 1 && it.epoch == epoch }
        if (old != null && !refresh && now() - old.savedAt in 0 until 20 * 60_000L) return Result(old.page)
        val result = try {
            withTimeoutOrNull(9_000L) {
                withContext(Dispatchers.IO) { parseChart(fetch(feed, page, filter), feed, page) }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
        if (result == null) return old?.let { Result(it.page, stale = true) }
        if (page == 1) {
            firstPages.remove(key)
            if (result.items.isNotEmpty()) firstPages[key] = Cached(epoch, now(), result)
            if (firstPages.size > 8) firstPages.remove(firstPages.keys.first())
        }
        return Result(result)
    }
}
