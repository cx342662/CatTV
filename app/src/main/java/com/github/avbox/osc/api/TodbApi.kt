package com.github.avbox.osc.api

import com.github.avbox.osc.bean.TmdbEpisodeRef
import com.github.avbox.osc.player.SkipLookup
import com.github.avbox.osc.player.SkipSegment
import com.github.avbox.osc.player.SkipSegmentKind
import com.github.avbox.osc.player.SkipSegmentPolicy
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.net.Http
import com.github.avbox.osc.util.net.HttpException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import kotlin.math.abs
import kotlin.math.roundToLong

internal object TodbApi {
    private const val ENDPOINT = "https://playback.theotherdb.org/api/metadata"
    private const val MAX_DURATION_DELTA_MS = 3_000L

    suspend fun lookup(
        target: SkipTarget,
        duration: Long,
        post: suspend (String, String) -> String = { url, json -> Http.postJsonLimitedUtf8(url, json, 256 * 1024L) },
    ): SkipLookup {
        val id = target.tmdb?.takeIf { it > 0 } ?: return SkipLookup.Unmatched
        val ref = target.episode ?: return SkipLookup.Unmatched
        if (!target.valid || duration <= 0) return SkipLookup.Unmatched
        val request = JSONObject()
            .put("platform_type", "tmdb_id_tv")
            .put("platform_value", id.toString())
            .put("season_number", ref.seasonNumber)
            .put("episode_number", ref.episodeNumber)
            .put("includes", JSONArray(listOf("base_video_season", "base_video_episode", "marker")))
            .put("page_size", 10)
        return try {
            withTimeoutOrNull(3_500) {
                val body = post(ENDPOINT, request.toString())
                withContext(Dispatchers.Default) { decode(JSONObject(body), ref, duration) }
            } ?: SkipLookup.Failed
        } catch (error: HttpException) {
            if (error.code == 404) SkipLookup.NoData else failed(error)
        } catch (error: IOException) {
            failed(error)
        } catch (error: JSONException) {
            failed(error)
        } catch (error: IllegalArgumentException) {
            failed(error)
        }
    }

    private fun failed(error: Exception): SkipLookup {
        AppLog.e("TODB marker request failed: " + error.javaClass.simpleName)
        return SkipLookup.Failed
    }

    private fun JSONObject.ms(key: String): Long? = optDouble(key, Double.NaN)
        .takeIf { it.isFinite() && it >= 0 && it <= Int.MAX_VALUE / 1000.0 }
        ?.let { (it * 1000).roundToLong() }

    private fun decode(root: JSONObject, episode: TmdbEpisodeRef, duration: Long): SkipLookup {
        val rows = root.optJSONArray("items") ?: return SkipLookup.Failed
        val candidates = (0 until rows.length()).mapNotNull { index ->
            val item = rows.optJSONObject(index) ?: return@mapNotNull null
            if (item.optString("video_type") != "tv" ||
                item.optJSONObject("base_video_season")?.optInt("season_number", -1) != episode.seasonNumber ||
                item.optJSONObject("base_video_episode")?.optInt("episode_number", -1) != episode.episodeNumber
            ) return@mapNotNull null
            val runtime = item.ms("version_runtime")?.takeIf { it > 0 } ?: return@mapNotNull null
            val distance = abs(duration - runtime)
            if (distance > MAX_DURATION_DELTA_MS) return@mapNotNull null
            val markers = item.optJSONArray("marker") ?: return@mapNotNull null
            distance to segments(markers, runtime, duration)
        }
        val best = candidates.minOfOrNull { it.first } ?: return SkipLookup.NoData
        val matches = candidates.filter { it.first == best }.map { it.second }
        val agreed = matches.first().filter { segment -> matches.all { segment in it } }
        return if (agreed.isEmpty()) SkipLookup.NoData else SkipLookup.Found(agreed)
    }

    private fun segments(markers: JSONArray, runtime: Long, duration: Long): List<SkipSegment> {
        val entries = (0 until markers.length()).mapNotNull { markers.optJSONObject(it) }
        val scenes = entries.filter { it.optString("marker_type") == "post_credits" }
        val segments = entries.mapNotNull { entry ->
            val kind = when (entry.optString("marker_type")) {
                "intro" -> SkipSegmentKind.INTRO
                "credits" -> SkipSegmentKind.OUTRO
                else -> return@mapNotNull null
            }
            val start = entry.ms("time_start") ?: return@mapNotNull null
            val end = entry.ms("time_end") ?: return@mapNotNull null
            if (end > runtime || start >= end) return@mapNotNull null
            if (kind == SkipSegmentKind.OUTRO && scenes.any { scene ->
                val at = scene.ms("time_start")
                at == null || at in start until end
            }) return@mapNotNull null
            val finish = if (kind == SkipSegmentKind.OUTRO && end == runtime) duration else end
            SkipSegment(kind, start, finish)
        }
        return SkipSegmentPolicy.validated(segments, duration, runtime)
    }
}
