package com.github.avbox.osc.api

import com.github.avbox.osc.bean.SkipMetadata
import com.github.avbox.osc.bean.TmdbEpisodeRef
import com.github.avbox.osc.player.SkipLookup
import com.github.avbox.osc.player.SkipSegment
import com.github.avbox.osc.player.SkipSegmentKind
import com.github.avbox.osc.player.SkipSegmentPolicy
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.net.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject

internal data class SkipTarget(
    val type: String,
    val episode: TmdbEpisodeRef?,
    val tmdb: Int? = null,
    val tvdb: Int? = null,
    val imdb: String? = null,
) {
    val validImdb = SkipMetadata.imdbId(imdb)
    val primaryId = when {
        tmdb != null && tmdb > 0 -> "tmdb_id" to tmdb.toString()
        tvdb != null && tvdb > 0 -> "tvdb_id" to tvdb.toString()
        validImdb != null -> "imdb_id" to validImdb
        else -> null
    }
    val valid = primaryId != null && when (type) {
        "movie" -> episode == null
        "tv" -> episode != null && episode.seasonNumber >= 0 && episode.episodeNumber > 0
        else -> false
    }
}

internal object IntroDbApi {
    suspend fun lookup(
        tmdbId: Int,
        mediaType: String,
        durationMs: Long,
        season: Int? = null,
        episode: Int? = null,
        fetch: suspend (String) -> String = { Http.getLimitedUtf8(it, 256 * 1024L) },
    ): SkipLookup {
        val ref = if (season != null && episode != null) TmdbEpisodeRef(season, episode) else null
        return lookup(SkipTarget(mediaType, ref, tmdb = tmdbId), durationMs, fetch = fetch)
    }

    suspend fun lookup(
        target: SkipTarget,
        durationMs: Long,
        alternate: Boolean = false,
        fetch: suspend (String) -> String = { Http.getLimitedUtf8(it, 256 * 1024L) },
    ): SkipLookup {
        if (!target.valid || durationMs <= 0) return SkipLookup.Unmatched
        val url = if (alternate) {
            val imdb = target.validImdb ?: return SkipLookup.Unmatched
            "https://api.introdb.app/segments".toHttpUrl().newBuilder()
                .addQueryParameter("imdb_id", imdb)
                .apply { if (target.type == "movie") addQueryParameter("is_movie", "true") }
        } else {
            val (key, id) = target.primaryId ?: return SkipLookup.Unmatched
            "https://api.theintrodb.org/v4/media".toHttpUrl().newBuilder()
                .addQueryParameter(key, id)
                .addQueryParameter("duration_ms", durationMs.toString())
        }
        target.episode?.let { ref ->
            url.addQueryParameter("season", ref.seasonNumber.toString())
                .addQueryParameter("episode", ref.episodeNumber.toString())
        }
        val address = url.build().toString()
        repeat(2) { attempt ->
            try {
                val body = withTimeoutOrNull(6_000) { fetch(address) }
                if (body != null) {
                    val root = JSONObject(body)
                    val (key, id) = if (alternate) "imdb_id" to target.validImdb
                        else target.primaryId ?: return SkipLookup.Unmatched
                    if (!root.isNull(key) && root.optString(key) != id) return SkipLookup.Failed
                    target.episode?.let { ref ->
                        if (!root.isNull("season") && root.optInt("season") != ref.seasonNumber ||
                            !root.isNull("episode") && root.optInt("episode") != ref.episodeNumber) return SkipLookup.Failed
                    }
                    val segments = if (alternate) parseAlternate(root, target, durationMs)
                        else parse(root, target.type, durationMs)
                    return if (segments.isEmpty()) SkipLookup.NoData else SkipLookup.Found(segments)
                }
                AppLog.e("IntroDB request timed out")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: com.github.avbox.osc.util.net.HttpException) {
                if (error.code == 404) return SkipLookup.NoData
                AppLog.e("IntroDB HTTP " + error.code)
                if (error.code !in 500..599) return SkipLookup.Failed
            } catch (error: java.io.IOException) {
                AppLog.e("IntroDB request failed: " + error.javaClass.simpleName)
            } catch (error: org.json.JSONException) {
                AppLog.e("IntroDB response could not be parsed")
                return SkipLookup.Failed
            } catch (error: IllegalArgumentException) {
                AppLog.e("IntroDB response rejected")
                return SkipLookup.Failed
            }
            if (attempt == 0) delay(500)
        }
        return SkipLookup.Failed
    }

    private fun parseAlternate(root: JSONObject, target: SkipTarget, durationMs: Long): List<SkipSegment> {
        if (root.optString("imdb_id") != target.validImdb || root.optString("media_type") != target.type) return emptyList()
        if (target.episode != null && (root.isNull("season") || root.isNull("episode"))) return emptyList()
        val segments = buildList {
            for ((key, kind) in listOf("intro" to SkipSegmentKind.INTRO, "outro" to SkipSegmentKind.OUTRO)) {
                if (root.optBoolean("no_$key") || (key == "intro" && target.type == "movie")) continue
                val entry = root.optJSONObject(key) ?: continue
                val start = entry.optLong("start_ms", -1)
                val end = entry.optLong("end_ms", -1)
                val postCredits = root.optJSONObject("post_credits")?.optLong("start_ms", -1) ?: -1
                if (kind == SkipSegmentKind.OUTRO && postCredits in start until end) continue
                add(SkipSegment(kind, start, end))
            }
        }
        return SkipSegmentPolicy.validated(segments, durationMs)
    }

    internal fun parse(body: String, mediaType: String, durationMs: Long) = parse(JSONObject(body), mediaType, durationMs)

    private fun parse(root: JSONObject, mediaType: String, durationMs: Long): List<SkipSegment> {
        if (root.optString("type") != mediaType) return emptyList()
        val segments = buildList {
            for ((field, kind) in listOf("intro" to SkipSegmentKind.INTRO, "credits" to SkipSegmentKind.OUTRO)) {
                val entries = root.optJSONArray(field) ?: continue
                for (index in 0 until entries.length()) {
                    val entry = entries.optJSONObject(index) ?: continue
                    val start = if (entry.isNull("start_ms") && kind == SkipSegmentKind.INTRO) 0L else entry.optLong("start_ms", -1)
                    val end = if (entry.isNull("end_ms") && kind == SkipSegmentKind.OUTRO) durationMs else entry.optLong("end_ms", -1)
                    add(SkipSegment(kind, start, end))
                }
            }
        }
        return SkipSegmentPolicy.validated(segments, durationMs)
    }
}
