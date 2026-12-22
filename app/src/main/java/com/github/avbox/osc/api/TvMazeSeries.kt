package com.github.avbox.osc.api

import com.github.avbox.osc.bean.SkipMetadata
import com.github.avbox.osc.bean.TmdbSeason
import com.github.avbox.osc.util.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject

internal class TvMazeSeries(
    private val fetch: suspend (String) -> String = { Http.getLimitedUtf8(it, 512 * 1024L) },
) {
    data class Match(val imdb: String?, val tvdb: Int?, val seasons: List<TmdbSeason>)

    private data class Key(val name: String, val year: Int, val season: Int?)
    @Volatile private var cached: Pair<Key, Match>? = null

    suspend fun find(name: String?, year: Int, season: Int?): Match? {
        val raw = name?.trim() ?: return null
        if (raw.length !in 1..160 || unsafe.containsMatchIn(raw)) return null
        val query = TmdbApi.cleanTitle(raw)
        val normalized = TmdbApi.normalizeForMatch(query)
        if (query.length !in 1..96 || normalized.isBlank()) return null
        val key = Key(normalized, year, season)
        cached?.takeIf { it.first == key }?.let { return it.second }
        val result = withContext(Dispatchers.Default) {
            val url = "$base/search/shows".toHttpUrl().newBuilder().addQueryParameter("q", query).build()
            val hits = JSONArray(fetch(url.toString())).objects().mapNotNull { it.optJSONObject("show") }
            val candidates = hits.filter { show ->
                show.optInt("id") > 0 && (year <= 0 || show.year("premiered") == year || (season ?: 0) > 1)
            }
            val direct = candidates.filter { it.matches(normalized) }
            val show = when {
                candidates.size == 1 -> candidates.first()
                direct.size == 1 && year > 0 -> direct.first()
                else -> return@withContext null
            }
            val ids = show.optJSONObject("externals") ?: return@withContext null
            val imdb = SkipMetadata.imdbId(ids.optString("imdb"))
            val tvdb = ids.optInt("thetvdb").takeIf { it > 0 }
            if (imdb == null && tvdb == null) return@withContext null
            val id = show.optInt("id")
            val seasonData = async { JSONArray(fetch("$base/shows/$id/seasons")).objects().toList() }
            if (!show.matches(normalized)) {
                val aliases = JSONArray(fetch("$base/shows/$id/akas"))
                if (aliases.objects().none { it.matches(normalized) }) {
                    seasonData.cancel()
                    return@withContext null
                }
            }
            val rows = seasonData.await()
            if (year > 0 && show.year("premiered") != year &&
                rows.none { it.optInt("number") == season && it.year("premiereDate") == year }) return@withContext null
            val seasons = rows.map { TmdbSeason(it.optInt("number"), it.optInt("episodeOrder")) }
                .filter { it.seasonNumber in 1..999 && it.episodeCount in 1..9999 }
            Match(imdb, tvdb, seasons)
        }
        if (result != null) cached = key to result
        return result
    }

    private fun JSONArray.objects() = (0 until length()).mapNotNull { optJSONObject(it) }
    private fun JSONObject.year(field: String) = optString(field).take(4).toIntOrNull()
    private fun JSONObject.matches(key: String) =
        optString("name").split('/').any { TmdbApi.normalizeForMatch(it) == key }

    private companion object {
        const val base = "https://api.tvmaze.com"
        val unsafe = Regex("""(?i)://|[/\\?#=@&%]|[\u0000-\u001f]|\.(mkv|mp4|avi|ts|mov|m3u8|flv|webm|iso|m2ts)$""")
    }
}
