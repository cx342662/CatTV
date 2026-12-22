package com.github.avbox.osc.api

import com.github.avbox.osc.bean.SkipMetadata
import com.github.avbox.osc.bean.TmdbDetail
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.player.SkipLookup
import com.github.avbox.osc.player.SkipPlan
import com.github.avbox.osc.player.SkipSegmentKind
import com.github.avbox.osc.util.net.HttpException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONException
import java.io.IOException

internal class SkipMatcher(
    private val maze: TvMazeSeries = TvMazeSeries(),
    private val versionLookup: suspend (SkipTarget, Long) -> SkipLookup = { target, duration -> TodbApi.lookup(target, duration) },
    private val load: suspend (SkipTarget, Long, Boolean) -> SkipLookup = { target, duration, alternate ->
        IntroDbApi.lookup(target, duration, alternate)
    },
) {
    private data class Entry(val target: SkipTarget, val duration: Long, val result: SkipLookup)
    private var cached: Entry? = null

    suspend fun prepare(info: VodInfo, detail: TmdbDetail?, allowTitleSearch: Boolean): SkipPlan {
        val site = info.skipMetadata
        val matching = detail?.takeIf {
            (site?.tmdb == null || it.tmdbId == site.tmdb) &&
                (site?.imdb == null || it.imdbId == null || it.imdbId == site.imdb) &&
                (site?.mediaType == null || it.mediaType == site.mediaType)
        }
        val hasSiteId = site?.tmdb != null || site?.imdb != null || site?.tvdb != null
        val verifiedImdb = site?.imdb != null && site.imdb == matching?.imdbId
        val tmdb = site?.tmdb ?: matching?.tmdbId?.takeIf { it > 0 && (!hasSiteId || verifiedImdb) }
        val imdb = site?.imdb ?: SkipMetadata.imdbId(matching?.imdbId)?.takeIf { !hasSiteId || site?.tmdb != null }
        val tvdb = site?.tvdb
        val label = IntroDbEpisode.parseLabel(info)
        val mediaType = site?.mediaType ?: matching?.mediaType ?: when {
            movieType.containsMatchIn(info.type.orEmpty()) -> "movie"
            label != null -> "tv"
            else -> null
        }
        val hasId = tmdb != null || imdb != null || tvdb != null
        if (mediaType == "movie") {
            if (!hasId) return SkipPlan.fixed(SkipLookup.MissingMetadata)
            return plan(SkipTarget("movie", null, tmdb, tvdb, imdb))
        }
        if (label == null) return SkipPlan.fixed(if (hasId) SkipLookup.Unmatched else SkipLookup.MissingMetadata)
        val episode = IntroDbEpisode.resolve(info, matching?.seasons.orEmpty())
        if (hasId && episode != null) {
            return plan(SkipTarget("tv", episode, tmdb, tvdb, imdb))
        }
        if (!allowTitleSearch) return SkipPlan.fixed(SkipLookup.TitleSearchAvailable)
        val found = try {
            withTimeout(8_000) { maze.find(info.name, info.year, label.season) }
                ?: return SkipPlan.fixed(SkipLookup.MissingMetadata)
        } catch (_: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            return SkipPlan.fixed(SkipLookup.Failed)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            return SkipPlan.fixed(SkipLookup.Failed)
        } catch (_: HttpException) {
            return SkipPlan.fixed(SkipLookup.Failed)
        } catch (_: JSONException) {
            return SkipPlan.fixed(SkipLookup.Failed)
        } catch (_: IllegalArgumentException) {
            return SkipPlan.fixed(SkipLookup.Failed)
        }
        if (tvdb != null && found.tvdb != null && tvdb != found.tvdb ||
            imdb != null && found.imdb != null && imdb != found.imdb) return SkipPlan.fixed(SkipLookup.Unmatched)
        val ref = IntroDbEpisode.resolve(info, found.seasons) ?: return SkipPlan.fixed(SkipLookup.Unmatched)
        if (found.seasons.none { it.seasonNumber == ref.seasonNumber && it.episodeCount >= ref.episodeNumber }) {
            return SkipPlan.fixed(SkipLookup.Unmatched)
        }
        return plan(SkipTarget("tv", ref, tmdb, tvdb ?: found.tvdb, imdb ?: found.imdb))
    }

    private fun plan(target: SkipTarget) = SkipPlan { duration, onPartial ->
        query(target, duration, onPartial)
    }

    private suspend fun query(target: SkipTarget, duration: Long, onPartial: (SkipLookup.Found) -> Unit): SkipLookup {
        if (!target.valid || duration <= 0) return SkipLookup.Unmatched
        cached?.takeIf { it.target == target && it.duration == duration }?.let { return it.result }
        val version = if (target.type == "tv" && target.tmdb != null) versionLookup(target, duration) else null
        val result = when {
            version is SkipLookup.Found && version.complete -> version
            version is SkipLookup.Found -> {
                onPartial(version)
                combine(version, databases(target, duration) { partial ->
                    val merged = combine(version, partial)
                    if (merged is SkipLookup.Found && merged != version) onPartial(merged)
                })
            }
            else -> {
                val fallback = databases(target, duration, onPartial)
                if (version == SkipLookup.Failed && fallback == SkipLookup.NoData) SkipLookup.Failed else fallback
            }
        }
        if (result is SkipLookup.Found || result == SkipLookup.NoData) cached = Entry(target, duration, result)
        return result
    }

    private val SkipLookup.Found.complete: Boolean
        get() = SkipSegmentKind.entries.all { kind -> segments.any { it.kind == kind } }

    private suspend fun databases(target: SkipTarget, duration: Long, onPartial: (SkipLookup.Found) -> Unit): SkipLookup =
        if (target.validImdb == null) load(target, duration, false) else coroutineScope {
            val primary = async { load(target, duration, false) }
            val alternate = async { load(target, duration, true) }
            val (first, pending) = select {
                primary.onAwait { it to alternate }
                alternate.onAwait { it to primary }
            }
            if (first is SkipLookup.Found) {
                if (first.complete) {
                    pending.cancel()
                    return@coroutineScope first
                }
                onPartial(first)
            }
            combine(first, pending.await())
        }

    private fun combine(first: SkipLookup, second: SkipLookup): SkipLookup {
        if (first !is SkipLookup.Found) {
            if (second is SkipLookup.Found) return second
            return if (first == SkipLookup.Failed || second == SkipLookup.Failed) SkipLookup.Failed else SkipLookup.NoData
        }
        if (second !is SkipLookup.Found) return first
        val additions = second.segments.filter { next ->
            first.segments.none {
                it.kind == next.kind || (it.startMs < next.endMs && next.startMs < it.endMs)
            }
        }
        return SkipLookup.Found((first.segments + additions).sortedBy { it.startMs })
    }

    private companion object {
        val movieType = Regex("(?i)电影|電影|片$|^movie$|^film$") // i18n: keep
    }
}
