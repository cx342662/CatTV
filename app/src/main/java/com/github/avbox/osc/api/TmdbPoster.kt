package com.github.avbox.osc.api

import com.github.avbox.osc.api.TmdbApi
import com.github.avbox.osc.bean.SkipMetadata
import com.github.avbox.osc.bean.TmdbDetail
import com.github.avbox.osc.bean.TmdbEpisode
import com.github.avbox.osc.bean.TmdbPerson
import com.github.avbox.osc.bean.TmdbSearchHit
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.MD5
import com.github.avbox.osc.util.TmdbImages
import com.github.avbox.osc.util.net.HttpException
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.lang.reflect.Type
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

object TmdbPoster {

    private const val CACHE_KEY_PREFIX = "cache_tmdb_"
    private const val HITS_CACHE_PREFIX = "cache_tmdb_hits_genre_"
    private const val IMAGES_CACHE_PREFIX = "cache_tmdb_images_v2_"
    private const val LOGOS_CACHE_PREFIX = "cache_tmdb_logos2_"
    private const val DETAIL_CACHE_PREFIX = "cache_tmdb_detail6_"
    private const val EPISODES_CACHE_PREFIX = "cache_tmdb_episodes3_"
    private const val SEASON_CACHE_PREFIX = "cache_tmdb_season_"
    private const val STILLS_CACHE_PREFIX = "cache_tmdb_stills_"
    private const val PERSON_CACHE_PREFIX = "cache_tmdb_person2_"
    private const val ALIAS_HIT_CACHE_PREFIX = "cache_tmdb_alias_"
    private const val ALTS_CACHE_PREFIX = "cache_tmdb_alts_"
    private const val MAX_ALIAS_CANDIDATES = 2
    private const val NEGATIVE_MARK = "-"
    private const val NEGATIVE_TTL_MS = 7L * 24 * 60 * 60 * 1000
    private const val BACKOFF_MS = 60_000L
    private const val MAX_MEMORY_ENTRIES = 512
    private const val MAX_CONCURRENT_REQUESTS = 4
    private const val LIST_SEPARATOR = ","

    private val hitsType: Type = object : TypeToken<List<TmdbSearchHit>>() {}.type

    private val detailType: Type = object : TypeToken<TmdbDetail>() {}.type

    private val personType: Type = object : TypeToken<TmdbPerson>() {}.type

    private val aliasHitType: Type = object : TypeToken<TmdbSearchHit>() {}.type

    private val titlesType: Type = object : TypeToken<List<String>>() {}.type

    private val episodeListType: Type = object : TypeToken<List<TmdbEpisode>>() {}.type

    private val gson = Gson()

    internal var clientFactory: () -> TmdbApi.TmdbClient = { TmdbApi.DefaultTmdbClient() }

    @Volatile
    private var backoffUntil = 0L

    private val memory = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
            size > MAX_MEMORY_ENTRIES
    }

    private val inflight = HashMap<String, Deferred<String?>>()

    private val semaphore: Semaphore by lazy { Semaphore(MAX_CONCURRENT_REQUESTS) }

    private val scope: CoroutineScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.IO) }

    fun notifyConfigChanged() {
        synchronized(memory) { memory.clear() }
        try {
            for (key in KV.keys(CACHE_KEY_PREFIX)) KV.delete(key)
        } catch (e: Exception) {
            AppLog.e("TmdbPoster", e)
        }
        TmdbImages.notifyConfigChanged()
    }

    fun clearCachedPosters() {
        notifyConfigChanged()
    }

    private fun isActive(): Boolean = TmdbImages.isActive()

    internal suspend fun searchForBinding(query: String): List<TmdbSearchHit> {
        if (!isActive() || query.isBlank()) return emptyList()
        val results = ensureHits(query.trim()) ?: throw java.io.IOException("TMDB search unavailable")
        return results.filter { it.id > 0 && it.mediaType in setOf("tv", "movie") }
            .distinctBy { it.mediaType to it.id }
    }

    internal fun bindingKey(source: String?, id: String?, title: String, year: Int): String =
        "tmdb_binding_" + MD5.encode(listOf(source.orEmpty(), id.orEmpty(), title.trim(), year.toString()).joinToString("\n"))

    internal fun binding(key: String): TmdbSearchHit? {
        val raw = KV.get<String>(key) ?: return null
        return decodeAliasHitValue(raw)?.takeIf { it.id > 0 && it.mediaType in setOf("movie", "tv") }
    }

    internal fun bind(key: String, hit: TmdbSearchHit?) {
        if (hit == null) KV.delete(key) else KV.put(key, gson.toJson(hit, aliasHitType))
        TmdbImages.notifyConfigChanged()
    }

    internal fun nameCandidates(name: String?, altName: String?): List<String> {
        val primary = name.orEmpty().trim()
        val alt = altName.orEmpty().trim()
        return when {
            primary.isEmpty() -> if (alt.isEmpty()) emptyList() else listOf(alt)
            alt.isEmpty() || alt == primary -> listOf(primary)
            else -> listOf(primary, alt)
        }
    }

    internal fun cardBinding(source: String?, id: String?, title: String, year: Int): TmdbSearchHit? {
        if (source.isNullOrBlank() || id.isNullOrBlank() || !isActive()) return null
        val index = "entry_" + bindingKey(source, id, "", 0)
        return binding(bindingKey(source, id, title, year)) ?: indexedBinding(index, title)
    }

    internal fun indexedBinding(index: String, title: String?): TmdbSearchHit? {
        val saved = KV.get<String>(index)?.let(::binding) ?: return null
        val owner = KV.get(index + "_title", "").ifBlank { saved.title }
        return saved.takeIf { !title.isNullOrBlank() &&
            TmdbApi.normalizeForMatch(owner) == TmdbApi.normalizeForMatch(title) }
    }

    internal fun animated(type: String?, name: String?): Boolean =
        listOf("动漫", "动画", "动画版", "国漫", "番剧", "動漫", "動畫", "anime", "animation").any {
            type.orEmpty().contains(it, true) || name.orEmpty().contains(it, true)
        }

    internal fun cardHit(hits: List<TmdbSearchHit>, title: String, year: Int, anime: Boolean): TmdbSearchHit? =
        if (anime) {
            val candidates = hits.filter { it.animation }
            bestHit(candidates, title, year) ?: bestHit(candidates,
                title.replace(Regex("[（(【]?动[画漫]版[）)】]?$"), "").trim(), year)
        } else bestHit(hits, title, year)

    internal fun cachedAnimation(title: String?, year: Int): TmdbSearchHit? {
        if (title.isNullOrBlank()) return null
        return cachedHits(title)?.let { cardHit(it, title, year, true) }
    }

    internal fun libraryHint(
        source: String?, metadata: com.github.avbox.osc.bean.SkipMetadata?, title: String?, year: Int,
    ): TmdbSearchHit? {
        if (!com.github.avbox.osc.util.LibrarySources.privateKey(source)) return null
        val id = metadata?.tmdb?.takeIf { it > 0 } ?: return null
        val type = metadata.mediaType?.takeIf { it == "tv" || it == "movie" } ?: return null
        return TmdbSearchHit(id, type, title.orEmpty(), "", year, "", selectedSeason = metadata.season)
    }

    internal fun workType(category: String?): String? {
        val text = category.orEmpty().trim().lowercase()
        val movie = text in setOf("movie", "film") || text.contains("电影") || text.contains("電影")
        val tv = text in setOf("tv", "series", "剧集", "劇集", "美剧", "日剧", "韩剧", "港剧", "国产剧", "台剧", "英剧", "欧美剧", "日韩剧", "连续剧") ||
            text.contains("电视剧") || text.contains("電視劇")
        return when {
            movie == tv -> null
            movie -> "movie"
            else -> "tv"
        }
    }

    internal class Work(
        title: String?, alt: String?, year: Int, category: String?, metadata: SkipMetadata?,
        binding: TmdbSearchHit?,
    ) {
        private val name = metadata?.tmdbTitle ?: title
        private val names = nameCandidates(name, alt)
        private val release = metadata?.tmdbYear ?: year
        private val kind = workType(metadata?.mediaType) ?: workType(category)
        private val anime = animated(category, title)
        private val season = metadata?.season ?: TmdbApi.parseSeasonHint(title)
        val fixed = binding ?: metadata?.tmdb?.takeIf { it > 0 && kind != null }?.let {
            TmdbSearchHit(it, requireNotNull(kind), name.orEmpty(), "", release, "", selectedSeason = metadata.season)
        }

        private fun accepts(hit: TmdbSearchHit): Boolean {
            if (kind != null && hit.mediaType != kind) return false
            if (anime && !hit.animation) return false
            if (season != null && hit.mediaType == "tv" && release >= hit.year) return true
            return release <= 0 || hit.year == release
        }

        internal fun pick(hits: List<TmdbSearchHit>, candidate: String): TmdbSearchHit? {
            val eligible = hits.filter(::accepts)
            val best = cardHit(eligible, candidate, release, anime) ?: return null
            if (release <= 0 && kind == null && !anime &&
                eligible.any { it.animation != best.animation && it.title == best.title }) return null
            return best
        }

        fun cached(): TmdbSearchHit? = if (!isActive()) null else fixed ?: names.firstNotNullOfOrNull { candidate ->
            cachedHits(candidate)?.let { pick(it, candidate) } ?: cachedAliasHit(candidate)?.takeIf(::accepts)
        }

        suspend fun resolve(aliases: Boolean = true): TmdbSearchHit? {
            if (!isActive()) return null
            fixed?.let { return it }
            for (candidate in names) {
                val hits = ensureHits(candidate) ?: continue
                pick(hits, candidate)?.let { return it }
                cachedAliasHit(candidate)?.takeIf(::accepts)?.let { return it }
                if (aliases) findHitByAlias(hits.filter(::accepts), candidate)?.let { return it }
            }
            return null
        }
    }

    internal fun cachedWorkPoster(hit: TmdbSearchHit): String? =
        hit.posterPath.ifBlank { cachedImagesById(hit.mediaType, hit.id)?.firstOrNull() }

    internal suspend fun workPoster(hit: TmdbSearchHit): String =
        hit.posterPath.ifBlank { ensureImages(hit.mediaType, hit.id).firstOrNull().orEmpty() }

    internal suspend fun cardPath(video: com.github.avbox.osc.bean.Movie.Video, wide: Boolean, hero: Boolean, type: String?): String? {
        if (!isActive()) return null
        val title = video.name.orEmpty()
        val library = com.github.avbox.osc.util.LibrarySources.privateKey(video.sourceKey)
        if (library && video.tag == "folder" && video.year <= 0 && video.skipMetadata?.tmdb == null) return null
        val manual = cardBinding(video.sourceKey, video.id, title, video.year)
            ?: libraryHint(video.sourceKey, video.skipMetadata, title, video.year)
        val work = Work(title, video.en, video.year, video.type?.takeIf { workType(it) != null } ?: type, video.skipMetadata, manual)
        if (work.fixed == null && (video.id.orEmpty().startsWith("msearch:tmdb:") ||
                (hero && !animated(type, title) && !library && video.skipMetadata?.tmdbTitle == null &&
                    video.skipMetadata?.mediaType == null && workType(type) == null))) return null
        val hit = work.resolve(aliases = false) ?: return ""
        fun custom(horizontal: Boolean) = KV.get("custom_hero_" + hit.mediaType + "_" + hit.id + "_" + horizontal, "")
        if (wide) {
            custom(true).takeIf { it.isNotBlank() }?.let { return it }
            cachedBackdrops(title, video.year, video.en, hit)?.firstOrNull { it.startsWith("/") }?.let { return it }
        }
        if (hit.posterPath.isBlank()) {
            if (wide) resolveBackdrops(title, video.year, video.en, hit).firstOrNull()?.let { return it }
            return custom(false).ifBlank { ensureImages(hit.mediaType, hit.id).firstOrNull().orEmpty() }
        }
        return custom(false).ifBlank { hit.posterPath }
    }

    fun cachedPoster(name: String?, year: Int, altName: String? = null): String? {
        if (!isActive()) return null
        var known = false
        for (candidate in nameCandidates(name, altName)) {
            val hits = cachedHits(candidate) ?: continue
            known = true
            val best = bestHit(hits, candidate, year) ?: cachedAliasHit(candidate) ?: continue
            return best.posterPath
        }
        return if (known) "" else null
    }

    fun cachedImages(name: String?, year: Int, altName: String? = null, match: TmdbSearchHit? = null): List<String>? {
        if (!isActive()) return null
        var known = false
        for (candidate in nameCandidates(name, altName)) {
            val best = match ?: run {
                val hits = cachedHits(candidate) ?: return@run null
                known = true
                bestHit(hits, candidate, year) ?: cachedAliasHit(candidate)
            } ?: continue
            return cachedImagesById(best.mediaType, best.id)
        }
        return if (known) emptyList() else null
    }

    fun cachedBackdrops(name: String?, year: Int, altName: String? = null, match: TmdbSearchHit? = null): List<String>? {
        if (!isActive()) return null
        var known = false
        for (candidate in nameCandidates(name, altName)) {
            val best = match ?: run {
                val hits = cachedHits(candidate) ?: return@run null
                known = true
                bestHit(hits, candidate, year) ?: cachedAliasHit(candidate)
            } ?: continue
            return cachedStillsById(best.mediaType, best.id)
        }
        return if (known) emptyList() else null
    }

    fun cachedLogo(name: String?, year: Int, altName: String? = null, match: TmdbSearchHit? = null): String? {
        if (!isActive()) return ""
        var known = false
        for (candidate in nameCandidates(name, altName)) {
            val best = match ?: run {
                val hits = cachedHits(candidate) ?: return@run null
                known = true
                bestHit(hits, candidate, year) ?: cachedAliasHit(candidate)
            } ?: continue
            val logos = cachedLogosById(best.mediaType, best.id) ?: return null
            return logos.firstOrNull().orEmpty()
        }
        return if (known) "" else null
    }

    suspend fun resolvePoster(name: String?, year: Int, altName: String? = null): String? {
        for (candidate in nameCandidates(name, altName)) {
            val hits = ensureHits(candidate) ?: continue
            val best = pickBestWithAlias(hits, candidate, year)
            val tvOnly = TmdbApi.parseSeasonHint(candidate) != null
            AppLog.i("echo-tmdb pick q=${TmdbApi.searchQuery(candidate)} tvOnly=$tvOnly -> ${best?.posterPath ?: "none"}")
            best?.let { return it.posterPath }
        }
        return ""
    }

    suspend fun resolveImages(name: String?, year: Int, altName: String? = null, match: TmdbSearchHit? = null): List<String> {
        for (candidate in nameCandidates(name, altName)) {
            val best = match ?: ensureHits(candidate)?.let { pickBestWithAlias(it, candidate, year) } ?: continue
            return ensureImages(best.mediaType, best.id)
        }
        return emptyList()
    }

    suspend fun resolveBackdrops(name: String?, year: Int, altName: String? = null, match: TmdbSearchHit? = null): List<String> {
        for (candidate in nameCandidates(name, altName)) {
            val best = match ?: ensureHits(candidate)?.let { pickBestWithAlias(it, candidate, year) } ?: continue
            return ensureStills(best.mediaType, best.id)
        }
        return emptyList()
    }

    suspend fun resolveLogo(name: String?, year: Int, altName: String? = null, match: TmdbSearchHit? = null): String {
        if (!isActive()) return ""
        for (candidate in nameCandidates(name, altName)) {
            val best = match ?: ensureHits(candidate)?.let { pickBestWithAlias(it, candidate, year) } ?: continue
            val language = ensureDetail(best.mediaType, best.id)?.originalLanguage
            return ensureLogos(best.mediaType, best.id, language).firstOrNull().orEmpty()
        }
        return ""
    }

    fun cachedDetail(name: String?, year: Int, altName: String? = null, match: TmdbSearchHit? = null): TmdbDetail? {
        if (!isActive()) return null
        for (candidate in nameCandidates(name, altName)) {
            val best = match ?: cachedHits(candidate)?.let { bestHit(it, candidate, year) ?: cachedAliasHit(candidate) } ?: continue
            val raw = readCached(detailKey(best.mediaType, best.id)) ?: return null
            return decodeDetailValue(raw)?.copy(tmdbId = best.id, mediaType = best.mediaType)
        }
        return null
    }

    fun cachedPerson(id: Int): TmdbPerson? {
        if (id <= 0 || !isActive()) return null
        val raw = readCached(personKey(id)) ?: return null
        return decodePersonValue(raw)
    }

    internal suspend fun personId(name: String): Int? {
        if (!isActive() || name.isBlank()) return null
        return TmdbApi.findPersonId(readApiKey(), readApiBase(), name)
    }

    suspend fun resolvePerson(id: Int): TmdbPerson? {
        if (id <= 0) return null
        val key = personKey(id)
        val cachedRaw = readCached(key)
        if (cachedRaw != null) return decodePersonValue(cachedRaw)
        if (!isActive() || onBackoff()) return null
        val raw = requestShared(key) { fetchPerson(id) } ?: return null
        writeCached(key, raw)
        return decodePersonValue(raw)
    }

    internal suspend fun matchedTitle(name: String, year: Int): TmdbSearchHit? {
        if (!isActive() || name.isBlank()) return null
        val hits = ensureHits(name) ?: return null
        return pickBestWithAlias(hits, name, year)?.takeIf { year <= 0 || it.year == year }
    }

    suspend fun resolveDetail(name: String?, year: Int, altName: String? = null, match: TmdbSearchHit? = null): TmdbDetail? {
        for (candidate in nameCandidates(name, altName)) {
            val best = match ?: ensureHits(candidate)?.let { pickBestWithAlias(it, candidate, year) } ?: continue
            return ensureDetail(best.mediaType, best.id)?.copy(tmdbId = best.id, mediaType = best.mediaType)
        }
        return null
    }

    internal fun seasonRefs(seasons: List<com.github.avbox.osc.bean.TmdbSeason>, hint: Int?, numbers: List<Int>): List<com.github.avbox.osc.bean.TmdbEpisodeRef>? {
        val season = seasons.firstOrNull { it.seasonNumber == hint && it.seasonNumber > 0 } ?: return null
        if (numbers.isEmpty() || numbers.distinct().size != numbers.size || numbers.any { it !in 1..season.episodeCount }) return null
        return numbers.map { com.github.avbox.osc.bean.TmdbEpisodeRef(season.seasonNumber, it) }
    }

    internal fun movieArtwork(paths: List<String>, count: Int): List<TmdbEpisode> {
        val path = paths.firstOrNull { it.startsWith("/") && it.length > 1 } ?: return emptyList()
        return List(count) { TmdbEpisode("", path, backdrop = true) }
    }

    fun cachedEpisodeMeta(
        name: String?,
        episodeCount: Int,
        seasonHint: Int?,
        episodeNumbers: List<Int>?,
        altName: String? = null,
        match: TmdbSearchHit? = null,
    ): List<TmdbEpisode>? {
        if (!isActive() || episodeCount <= 0) return null
        if (match?.mediaType == "movie") {
            return cachedStillsById(match.mediaType, match.id)?.let { movieArtwork(it, episodeCount) }
        }
        for (candidate in nameCandidates(name, altName)) {
            val key = episodesKey(candidate, episodeCount, seasonHint, episodeNumbers, match) ?: continue
            val raw = readCached(key) ?: continue
            return decodeEpisodesValue(raw)
        }
        return null
    }

    suspend fun resolveEpisodeMeta(
        name: String?,
        year: Int,
        episodeCount: Int,
        seasonHint: Int?,
        episodeNumbers: List<Int>?,
        altName: String? = null,
        match: TmdbSearchHit? = null,
    ): List<TmdbEpisode>? {
        if (episodeCount <= 0) return null
        if (match?.mediaType == "movie") return movieArtwork(ensureStills(match.mediaType, match.id), episodeCount)
        val candidates = nameCandidates(name, altName)
        for (candidate in candidates) {
            val key = episodesKey(candidate, episodeCount, seasonHint, episodeNumbers, match) ?: continue
            val cachedRaw = readCached(key)
            if (cachedRaw != null) return decodeEpisodesValue(cachedRaw)
            val resolved = resolveEpisodeMetaForName(candidate, year, episodeCount, seasonHint, episodeNumbers, match)
            if (resolved != null) return resolved
        }
        AppLog.i("echo-tmdb episodes names=${candidates.joinToString("|")} count=$episodeCount")
        return null
    }

    private suspend fun resolveEpisodeMetaForName(
        name: String,
        year: Int,
        episodeCount: Int,
        seasonHint: Int?,
        episodeNumbers: List<Int>?,
        match: TmdbSearchHit?,
    ): List<TmdbEpisode>? {
        val key = episodesKey(name, episodeCount, seasonHint, episodeNumbers, match) ?: return null
        val query = TmdbApi.searchQuery(name)
        val best = match ?: ensureHits(name)?.let { pickBestWithAlias(it, name, year) }
        if (best == null) {
            AppLog.i("echo-tmdb episodes skip q=$query reason=nomatch count=$episodeCount")
            return null
        }
        if (best.mediaType == "movie") return movieArtwork(ensureStills(best.mediaType, best.id), episodeCount)
        if (best.mediaType != TmdbApi.MEDIA_TV) return null
        val detail = ensureDetail(best.mediaType, best.id)
        if (detail == null) {
            AppLog.i("echo-tmdb episodes skip q=$query reason=detail count=$episodeCount")
            return null
        }
        val byNumber = episodeNumbers?.let {
            TmdbApi.mapEpisodesByNumber(detail.seasons, episodeCount, seasonHint, it)
        }
        val selected = match?.selectedSeason ?: seasonHint
        val numbered = episodeNumbers?.let {
            seasonRefs(detail.seasons, selected, it) ?: partialEpisodeRefs(detail.seasons, selected, it)
        }
        val refs = numbered ?: if (match?.selectedSeason != null) {
            val season = detail.seasons.firstOrNull { it.seasonNumber == match.selectedSeason } ?: return emptyList()
            TmdbApi.mapEpisodes(listOf(season), episodeCount, null)
        } else byNumber ?: TmdbApi.mapEpisodes(detail.seasons, episodeCount, seasonHint)
        if (refs == null) {
            AppLog.i(
                "echo-tmdb episodes skip q=$query reason=map count=$episodeCount hint=$seasonHint " +
                    "seasons=${detail.seasons.joinToString("|") { it.seasonNumber.toString() + ":" + it.episodeCount }}",
            )
            return null
        }
        val seasonCache = kotlinx.coroutines.coroutineScope {
            refs.map { it.seasonNumber }.filter { it >= 0 }.distinct()
                .associateWith { season -> async { ensureSeason(best.id, season) } }
                .mapValues { (_, request) -> request.await() }
        }
        val episodes = refs.map { ref ->
            seasonCache[ref.seasonNumber]?.firstOrNull { it.episodeNumber == ref.episodeNumber }
                ?.copy(seasonNumber = ref.seasonNumber) ?: TmdbEpisode("", "", ref.seasonNumber, ref.episodeNumber)
        }
        val fold = TmdbApi.foldSegmentsPerEpisode(detail.seasons, episodeCount, seasonHint)
        AppLog.i("echo-tmdb episodes tv=${best.id} count=$episodeCount hint=$seasonHint fold=$fold byNumber=${byNumber != null}")
        if (seasonCache.values.none { it.isEmpty() } && episodes.any { it.stillPath.isNotBlank() }) {
            writeCached(key, gson.toJson(episodes, episodeListType))
        }
        return episodes
    }

    internal fun encodeHitsValue(hits: List<TmdbSearchHit>, now: Long): String =
        if (hits.isEmpty()) NEGATIVE_MARK + (now + NEGATIVE_TTL_MS) else gson.toJson(hits, hitsType)

    internal fun decodeHitsValue(raw: String, now: Long): List<TmdbSearchHit>? {
        if (raw.startsWith(NEGATIVE_MARK)) {
            val expireAt = raw.substring(1).toLongOrNull() ?: return null
            return if (expireAt > now) emptyList() else null
        }
        return try {
            gson.fromJson<List<TmdbSearchHit>>(raw, hitsType).orEmpty()
        } catch (e: Exception) {
            AppLog.e("TmdbPoster", e)
            null
        }
    }

    internal fun decodeImagesValue(raw: String, now: Long): List<String>? {
        if (!raw.startsWith(NEGATIVE_MARK)) return splitPaths(raw)
        val expireAt = raw.substring(1).toLongOrNull() ?: return null
        return if (expireAt > now) emptyList() else null
    }

    internal fun bestHit(
        hits: List<TmdbSearchHit>,
        name: String?,
        year: Int,
    ): TmdbSearchHit? {
        val tvOnly = TmdbApi.parseSeasonHint(name) != null
        TmdbApi.pickBest(hits, name, year, tvOnly)?.let { return it }
        val variant = TmdbApi.qualityTagVariant(name)
        if (variant.isEmpty()) return null
        return TmdbApi.pickBest(hits, variant, year, tvOnly)
    }

    private suspend fun pickBestWithAlias(
        hits: List<TmdbSearchHit>,
        name: String?,
        year: Int,
    ): TmdbSearchHit? {
        bestHit(hits, name, year)?.let { return it }
        cachedAliasHit(name)?.let { return it }
        return findHitByAlias(hits, name)
    }

    private fun cachedAliasHit(name: String?): TmdbSearchHit? {
        val key = aliasHitKey(name) ?: return null
        val raw = readCached(key) ?: return null
        val hit = decodeAliasHitValue(raw) ?: return null
        if (TmdbApi.parseSeasonHint(name) != null && hit.mediaType != TmdbApi.MEDIA_TV) return null
        return hit
    }

    private suspend fun findHitByAlias(
        hits: List<TmdbSearchHit>,
        name: String?,
    ): TmdbSearchHit? {
        val target = TmdbApi.normalizeForMatch(name)
        if (target.isEmpty()) return null
        val tvOnly = TmdbApi.parseSeasonHint(name) != null
        val candidates = hits.filter { it.posterPath.isNotEmpty() && (!tvOnly || it.mediaType == TmdbApi.MEDIA_TV) }
        for (hit in candidates.take(MAX_ALIAS_CANDIDATES)) {
            val titles = ensureAlternativeTitles(hit.mediaType, hit.id) ?: continue
            if (titles.any { TmdbApi.normalizeForMatch(it) == target }) {
                AppLog.i("echo-tmdb alias hit id=${hit.id} media=${hit.mediaType} title=${hit.title}")
                writeAliasHit(name, hit)
                return hit
            }
        }
        return null
    }

    private fun writeAliasHit(name: String?, hit: TmdbSearchHit) {
        val key = aliasHitKey(name) ?: return
        writeCached(key, gson.toJson(hit, aliasHitType))
    }

    private suspend fun ensureAlternativeTitles(mediaType: String, id: Int): List<String>? {
        val key = altsKey(mediaType, id)
        val cachedRaw = readCached(key)
        if (cachedRaw != null) return decodeTitlesValue(cachedRaw)
        if (!isActive() || onBackoff()) return null
        val raw = requestShared(key) { fetchAlternativeTitles(mediaType, id) } ?: return null
        writeCached(key, raw)
        return decodeTitlesValue(raw)
    }

    private fun aliasHitKey(name: String?): String? {
        val normalized = TmdbApi.normalizeForMatch(name)
        if (normalized.isEmpty()) return null
        return ALIAS_HIT_CACHE_PREFIX + MD5.encode(normalized)
    }

    private fun altsKey(mediaType: String, id: Int): String = ALTS_CACHE_PREFIX + mediaType + "_" + id

    private fun episodesKey(
        name: String?,
        episodeCount: Int,
        seasonHint: Int?,
        episodeNumbers: List<Int>?,
        match: TmdbSearchHit?,
    ): String? {
        val normalized = match?.let { it.mediaType + ":" + it.id } ?: TmdbApi.normalizeForMatch(name)
        if (normalized.isEmpty()) return null
        val numbers = episodeNumbers?.joinToString(",").orEmpty()
        return EPISODES_CACHE_PREFIX + "numbered_v5_" + MD5.encode(
            normalized + (match?.selectedSeason?.let { "/S" + it } ?: "") + "|" + episodeCount + "|" + (seasonHint ?: 0) + "|" + numbers,
        )
    }

    private fun seasonKey(tvId: Int, seasonNumber: Int): String = SEASON_CACHE_PREFIX + "numbered_v3_" + tvId + "_" + seasonNumber

    internal fun decodeAliasHitValue(raw: String): TmdbSearchHit? = try {
        gson.fromJson(raw, aliasHitType)
    } catch (e: Exception) {
        AppLog.e("TmdbPoster", e)
        null
    }

    internal fun decodeTitlesValue(raw: String): List<String>? = try {
        gson.fromJson<List<String>>(raw, titlesType).orEmpty()
    } catch (e: Exception) {
        AppLog.e("TmdbPoster", e)
        null
    }

    private fun cachedHits(name: String?): List<TmdbSearchHit>? {
        val key = hitsKey(name) ?: return emptyList()
        val raw = readCached(key) ?: return null
        return decodeHitsValue(raw, System.currentTimeMillis())
    }

    private suspend fun ensureHits(name: String?): List<TmdbSearchHit>? {
        val key = hitsKey(name) ?: return emptyList()
        val cached = cachedHits(name)
        if (cached != null) return cached
        if (!isActive() || onBackoff()) return null
        val raw = requestShared(key) { fetchHits(name.orEmpty()) } ?: return null
        writeCached(key, raw)
        return decodeFreshHits(raw)
    }

    private fun cachedImagesById(mediaType: String, id: Int): List<String>? {
        val raw = readCached(imagesKey(mediaType, id)) ?: return null
        return decodeImagesValue(raw, System.currentTimeMillis())
    }

    private fun cachedStillsById(mediaType: String, id: Int): List<String>? {
        val raw = readCached(stillsKey(mediaType, id)) ?: return null
        return decodeImagesValue(raw, System.currentTimeMillis())
    }

    private fun cachedLogosById(mediaType: String, id: Int): List<String>? {
        val raw = readCached(logosKey(mediaType, id)) ?: return null
        return decodeImagesValue(raw, System.currentTimeMillis())
    }

    private suspend fun ensureImages(mediaType: String, id: Int): List<String> {
        val key = imagesKey(mediaType, id)
        val cached = cachedImagesById(mediaType, id)
        if (cached != null) return cached
        if (!isActive() || onBackoff()) return emptyList()
        val raw = requestShared(key) { fetchImages(mediaType, id) } ?: return emptyList()
        writeCached(key, raw)
        return decodeFreshImages(raw)
    }

    private val ratingRetries = android.util.LruCache<String, Long>(128)

    suspend fun refreshMissingRating(detail: TmdbDetail): TmdbDetail {
        val type = detail.mediaType ?: return detail
        if (detail.rating > 0 || detail.tmdbId <= 0 || !isActive() || onBackoff()) return detail
        val key = detailKey(type, detail.tmdbId)
        val now = android.os.SystemClock.elapsedRealtime()
        val last = ratingRetries.get(key)
        if (last != null && now - last < 1800000L) return detail
        val raw = requestShared(key) { fetchDetail(type, detail.tmdbId) } ?: return detail
        val updated = decodeDetailValue(raw) ?: return detail
        ratingRetries.put(key, now)
        writeCached(key, raw)
        return updated.copy(tmdbId = detail.tmdbId, mediaType = type)
    }

    suspend fun refreshCompanyMetadata(detail:TmdbDetail):TmdbDetail {
        val type=detail.mediaType ?: return detail
        if(detail.badgeCompanyLogos!=null || detail.tmdbId<=0 || !isActive() || onBackoff()) return detail
        val key=detailKey(type,detail.tmdbId)
        val raw=requestShared(key) { fetchDetail(type,detail.tmdbId) } ?: return detail
        val updated=decodeDetailValue(raw) ?: return detail
        writeCached(key,raw)
        return updated.copy(tmdbId=detail.tmdbId,mediaType=type)
    }

    private suspend fun ensureDetail(mediaType: String, id: Int): TmdbDetail? {
        val key = detailKey(mediaType, id)
        val cachedRaw = readCached(key)
        if (cachedRaw != null) decodeDetailValue(cachedRaw)?.let { return it }
        if (!isActive() || onBackoff()) return null
        val raw = requestShared(key) { fetchDetail(mediaType, id) } ?: return null
        writeCached(key, raw)
        return decodeDetailValue(raw)
    }

    private suspend fun ensureStills(mediaType: String, id: Int): List<String> {
        val key = stillsKey(mediaType, id)
        val cachedRaw = readCached(key)
        if (cachedRaw != null) decodeImagesValue(cachedRaw, System.currentTimeMillis())?.let { return it }
        if (!isActive() || onBackoff()) return emptyList()
        val raw = requestShared(key) { fetchStills(mediaType, id) } ?: return emptyList()
        writeCached(key, raw)
        return decodeFreshImages(raw)
    }

    private suspend fun ensureLogos(mediaType: String, id: Int, language: String? = null): List<String> {
        val key = logosKey(mediaType, id)
        val cached = cachedLogosById(mediaType, id)
        if (cached != null) return cached
        if (!isActive() || onBackoff()) return emptyList()
        val raw = requestShared(key) { fetchLogos(mediaType, id, language) } ?: return emptyList()
        writeCached(key, raw)
        return decodeFreshImages(raw)
    }

    internal suspend fun scheduleDates(tvId: Int, season: Int): List<String> =
        scheduleEpisodes(tvId, season).mapNotNull { it.airDate }

    // Avoid a new fuzzy title search or assuming the last season belongs to this source.
    internal suspend fun calendarEpisodes(source: String?, id: String?, name: String, year: Int, force: Boolean): Pair<Int, List<TmdbEpisode>>? {
        if (!isActive() || name.isBlank()) return null
        val hit = cardBinding(source, id, name, year) ?: cachedHits(name).orEmpty()
            .filter { it.mediaType == "tv" && (it.title == name || it.originalTitle == name) && (year <= 0 || year == it.year) }
            .distinctBy { it.id }.singleOrNull() ?: return null
        if (hit.mediaType != "tv" || hit.id <= 0) return null
        val season = hit.selectedSeason ?: TmdbApi.parseSeasonHint(name)
            ?: cachedDetail(name, year, match = hit)?.seasons?.filter { it.seasonNumber > 0 }?.singleOrNull()?.seasonNumber
            ?: return null
        if (season <= 0) return null
        return hit.id to scheduleEpisodes(hit.id, season, force).filter { it.seasonNumber == season }
    }

    internal suspend fun scheduleEpisodes(tvId: Int, season: Int, force: Boolean = false): List<TmdbEpisode> {
        if (!isActive() || onBackoff()) return emptyList()
        val key = seasonKey(tvId, season)
        val stamp = key + "_schedule_time"
        if (!force && System.currentTimeMillis() - KV.get(stamp, 0L) in 0 until 6 * 3600_000L) {
            readCached(key)?.let { return decodeEpisodesValue(it).orEmpty() }
        }
        val raw = requestShared(key) { fetchSeason(tvId, season) } ?: return emptyList()
        val rows = decodeEpisodesValue(raw).orEmpty()
        if (rows.any { !it.airDate.isNullOrBlank() }) {
            writeCached(key, raw)
            KV.put(stamp, System.currentTimeMillis())
        }
        return rows
    }

    private suspend fun ensureSeason(tvId: Int, seasonNumber: Int): List<TmdbEpisode> {
        val key = seasonKey(tvId, seasonNumber)
        val cachedRaw = readCached(key)
        if (cachedRaw != null) return decodeEpisodesValue(cachedRaw).orEmpty()
        if (!isActive() || onBackoff()) return emptyList()
        val raw = requestShared(key) { fetchSeason(tvId, seasonNumber) } ?: return emptyList()
        val episodes = decodeEpisodesValue(raw).orEmpty()
        if (episodes.any { it.stillPath.isNotBlank() }) writeCached(key, raw)
        return episodes
    }

    internal fun decodeDetailValue(raw: String): TmdbDetail? = try {
        gson.fromJson(raw, detailType)
    } catch (e: Exception) {
        AppLog.e("TmdbPoster", e)
        null
    }

    internal fun decodeEpisodesValue(raw: String): List<TmdbEpisode>? = try {
        gson.fromJson<List<TmdbEpisode>>(raw, episodeListType).orEmpty()
    } catch (e: Exception) {
        AppLog.e("TmdbPoster", e)
        null
    }

    internal fun decodePersonValue(raw: String): TmdbPerson? = try {
        gson.fromJson(raw, personType)
    } catch (e: Exception) {
        AppLog.e("TmdbPoster", e)
        null
    }

    private fun detailKey(mediaType: String, id: Int): String = DETAIL_CACHE_PREFIX + mediaType + "_" + id

    private fun personKey(id: Int): String = PERSON_CACHE_PREFIX + id

    private fun hitsKey(name: String?): String? {
        val normalized = TmdbApi.normalizeForMatch(name)
        if (normalized.isEmpty()) return null
        return HITS_CACHE_PREFIX + MD5.encode(normalized)
    }

    private fun imagesKey(mediaType: String, id: Int): String = IMAGES_CACHE_PREFIX + mediaType + "_" + id

    private fun stillsKey(mediaType: String, id: Int): String = STILLS_CACHE_PREFIX + mediaType + "_" + id

    private fun logosKey(mediaType: String, id: Int): String = LOGOS_CACHE_PREFIX + mediaType + "_" + id

    private fun decodeFreshHits(raw: String): List<TmdbSearchHit> =
        decodeHitsValue(raw, System.currentTimeMillis()).orEmpty()

    private fun decodeFreshImages(raw: String): List<String> =
        if (raw.startsWith(NEGATIVE_MARK)) emptyList() else splitPaths(raw)

    private fun splitPaths(raw: String): List<String> =
        if (raw.isEmpty()) emptyList() else raw.split(LIST_SEPARATOR).filter { it.isNotEmpty() }

    private fun readCached(key: String): String? {
        synchronized(memory) { memory[key] }?.let { return it }
        val raw = kvGetString(key) ?: return null
        synchronized(memory) { memory[key] = raw }
        return raw
    }

    private fun writeCached(key: String, value: String) {
        synchronized(memory) { memory[key] = value }
        kvPutString(key, value)
    }

    private suspend fun requestShared(key: String, fetch: suspend () -> String?): String? {
        val deferred = synchronized(inflight) {
            inflight[key] ?: scope.async { fetch() }.also { task ->
                // The pager can lose a waiter on every swipe. Keep the request shared
                // with the details screen until the producer itself has finished.
                inflight[key] = task
                task.invokeOnCompletion {
                    synchronized(inflight) { if (inflight[key] === task) inflight.remove(key) }
                }
            }
        }
        return try {
            deferred.await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.e("TmdbPoster", e)
            null
        }
    }

    private suspend fun fetchHits(name: String): String? = semaphore.withPermit {
        val query = TmdbApi.searchQuery(name)
        try {
            var hits = clientFactory().search(readApiKey(), readApiBase(), query)
            AppLog.i("echo-tmdb search q=$query hits=${hits.size} top=${describeHits(hits)}")
            if (hits.isEmpty()) {
                val variant = TmdbApi.qualityTagVariant(name)
                if (variant.isNotEmpty() && variant != query) {
                    hits = clientFactory().search(readApiKey(), readApiBase(), variant)
                    AppLog.i("echo-tmdb search retry q=$variant hits=${hits.size} top=${describeHits(hits)}")
                }
            }
            encodeHitsValue(hits, System.currentTimeMillis())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.i("echo-tmdb fail q=$query code=${httpCodeOf(e)} msg=${e.message}")
            markBackoff(e)
            null
        }
    }

    private suspend fun fetchImages(mediaType: String, id: Int): String? = semaphore.withPermit {
        try {
            val paths = clientFactory().images(readApiKey(), readApiBase(), mediaType, id)
            AppLog.i("echo-tmdb images id=$id media=$mediaType count=${paths.size}")
            if (paths.isEmpty()) negativeValue() else paths.joinToString(LIST_SEPARATOR)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.i("echo-tmdb fail path=images id=$id code=${httpCodeOf(e)} msg=${e.message}")
            markBackoff(e)
            null
        }
    }

    private suspend fun fetchStills(mediaType: String, id: Int): String? = semaphore.withPermit {
        try {
            val paths = clientFactory().stills(readApiKey(), readApiBase(), mediaType, id)
            AppLog.i("echo-tmdb stills id=$id media=$mediaType count=${paths.size}")
            if (paths.isEmpty()) negativeValue() else paths.joinToString(LIST_SEPARATOR)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.i("echo-tmdb fail path=stills id=$id code=${httpCodeOf(e)} msg=${e.message}")
            markBackoff(e)
            null
        }
    }

    private suspend fun fetchLogos(mediaType: String, id: Int, language: String?): String? = semaphore.withPermit {
        try {
            val paths = clientFactory().logosForLanguage(readApiKey(), readApiBase(), mediaType, id, language)
            AppLog.i("echo-tmdb logos id=$id media=$mediaType count=${paths.size}")
            if (paths.isEmpty()) negativeValue() else paths.joinToString(LIST_SEPARATOR)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.i("echo-tmdb fail path=logos id=$id code=${httpCodeOf(e)} msg=${e.message}")
            markBackoff(e)
            null
        }
    }

    private suspend fun fetchDetail(mediaType: String, id: Int): String? = semaphore.withPermit {
        try {
            val detail = clientFactory().detail(readApiKey(), readApiBase(), mediaType, id)
                ?: return@withPermit null
            AppLog.i("echo-tmdb detail id=$id media=$mediaType cast=${detail.cast.size} genres=${detail.genres.size}")
            gson.toJson(detail, detailType)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.i("echo-tmdb fail path=detail id=$id code=${httpCodeOf(e)} msg=${e.message}")
            markBackoff(e)
            null
        }
    }

    // User-initiated actor requests should not queue behind home poster prefetch.
    private val personSlots = Semaphore(2)
    private suspend fun fetchPerson(id: Int): String? = personSlots.withPermit {
        try {
            val person = clientFactory().person(readApiKey(), readApiBase(), id) ?: return@withPermit null
            AppLog.i("echo-tmdb person id=$id bio=${person.biography.length}")
            gson.toJson(person, personType)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.i("echo-tmdb fail path=person id=$id code=${httpCodeOf(e)} msg=${e.message}")
            markBackoff(e)
            null
        }
    }

    private suspend fun fetchAlternativeTitles(mediaType: String, id: Int): String? = semaphore.withPermit {
        try {
            val titles = clientFactory().alternativeTitles(readApiKey(), readApiBase(), mediaType, id)
            AppLog.i("echo-tmdb alts id=$id media=$mediaType count=${titles.size}")
            gson.toJson(titles, titlesType)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.i("echo-tmdb fail path=alts id=$id code=${httpCodeOf(e)} msg=${e.message}")
            markBackoff(e)
            null
        }
    }

    private suspend fun fetchSeason(tvId: Int, seasonNumber: Int): String? = semaphore.withPermit {
        try {
            val episodes = clientFactory().season(readApiKey(), readApiBase(), tvId, seasonNumber)
            AppLog.i("echo-tmdb season tv=$tvId s=$seasonNumber count=${episodes.size}")
            gson.toJson(episodes, episodeListType)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.i("echo-tmdb fail path=season tv=$tvId s=$seasonNumber code=${httpCodeOf(e)} msg=${e.message}")
            markBackoff(e)
            null
        }
    }

    private fun describeHits(hits: List<TmdbSearchHit>): String =
        hits.take(3).joinToString("|") { it.title + "#" + it.year }

    private fun httpCodeOf(e: Exception): Int = (e as? HttpException)?.code ?: -1

    private fun negativeValue(): String = NEGATIVE_MARK + (System.currentTimeMillis() + NEGATIVE_TTL_MS)

    private fun markBackoff(e: Exception) {
        if (e is HttpException && e.code == TmdbApi.HTTP_TOO_MANY_REQUESTS) {
            backoffUntil = System.currentTimeMillis() + BACKOFF_MS
        }
        AppLog.e("TmdbPoster", e)
    }

    private fun onBackoff(): Boolean = System.currentTimeMillis() < backoffUntil

    private fun readApiKey(): String = try {
        TmdbImages.apiKey()
    } catch (e: Exception) {
        AppLog.e("TmdbPoster", e)
        ""
    }

    private fun readApiBase(): String = try {
        KV.get(KVKeys.TMDB_API_BASE, "")
    } catch (e: Exception) {
        AppLog.e("TmdbPoster", e)
        ""
    }

    private val recommendationsLock = kotlinx.coroutines.sync.Mutex()

    suspend fun posterChoices(mediaType: String, id: Int, season: Int?): List<com.github.avbox.osc.bean.TmdbPosterChoice> = kotlinx.coroutines.withContext(Dispatchers.IO) {
        if (!isActive() || id <= 0 || mediaType !in listOf("movie", "tv")) return@withContext emptyList()
        val key = "cache_tmdb_poster_choices_${mediaType}_${id}_${season}_${MD5.encode(readApiBase())}"
        semaphore.withPermit {
            var previous = emptyList<com.github.avbox.osc.bean.TmdbPosterChoice>()
            kvGetString(key)?.let { raw ->
                try {
                    val cache = org.json.JSONObject(raw)
                    previous = TmdbApi.parsePosterChoices(cache.getString("document"))
                    if (System.currentTimeMillis() - cache.getLong("at") in 0 until 86_400_000L) return@withPermit previous
                } catch (error: Exception) { AppLog.e("Poster choice cache could not be parsed") }
            }
            try {
                val document = TmdbApi.posterChoiceDocument(readApiKey(), readApiBase(), mediaType, id, season)
                val choices = TmdbApi.parsePosterChoices(document)
                kvPutString(key, org.json.JSONObject().put("at", System.currentTimeMillis()).put("document", document).toString())
                choices
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { AppLog.e("Poster choices failed: " + error.javaClass.simpleName); previous }
        }
    }

    suspend fun recommendations(mediaType: String, id: Int): List<TmdbSearchHit> = kotlinx.coroutines.withContext(Dispatchers.IO) {
        if (id <= 0 || mediaType !in listOf("movie", "tv") || !isActive()) return@withContext emptyList()
        val key = "cache_tmdb_recommendations_v2_${mediaType}_${id}_${MD5.encode(readApiBase())}_${java.util.Locale.getDefault().toLanguageTag()}"
        recommendationsLock.lock()
        try {
            var previous = emptyList<TmdbSearchHit>()
            val raw = kvGetString(key)
            if (!raw.isNullOrEmpty()) try {
                val saved = org.json.JSONObject(raw)
                previous = gson.fromJson<List<TmdbSearchHit>>(saved.getString("items"), hitsType).orEmpty()
                val age = System.currentTimeMillis() - saved.getLong("at")
                if (age in 0 until 24L * 60 * 60 * 1000) return@withContext previous
            } catch (error: Exception) {
                AppLog.e("Recommendation cache could not be parsed")
            }
            try {
                val fresh = TmdbApi.recommendations(readApiKey(), readApiBase(), mediaType, id)
                    .filter { it.id != id || it.mediaType != mediaType }
                kvPutString(key, org.json.JSONObject().put("at", System.currentTimeMillis()).put("items", gson.toJson(fresh, hitsType)).toString())
                fresh
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                AppLog.e("Recommendation refresh failed: " + error.javaClass.simpleName)
                previous
            }
        } finally {
            recommendationsLock.unlock()
        }
    }

    private fun kvGetString(key: String): String? {
        return try {
            val value: String? = KV.get(key)
            value
        } catch (e: Exception) {
            AppLog.e("TmdbPoster", e)
            null
        }
    }

    private fun kvPutString(key: String, value: String) {
        try {
            KV.put(key, value)
        } catch (e: Exception) {
            AppLog.e("TmdbPoster", e)
        }
    }
}

internal fun partialEpisodeRefs(seasons: List<com.github.avbox.osc.bean.TmdbSeason>, hint: Int?, numbers: List<Int>): List<com.github.avbox.osc.bean.TmdbEpisodeRef>? {
    if (numbers.isEmpty() ||
        numbers.max() <= numbers.size) return null
    val regular = seasons.filter { it.seasonNumber > 0 && it.episodeCount > 0 }
    val target = if (hint != null) regular.find { it.seasonNumber == hint }
        else regular.singleOrNull() ?: regular.singleOrNull { it.episodeCount >= numbers.max() }
    return numbers.map { number ->
        com.github.avbox.osc.bean.TmdbEpisodeRef(target?.seasonNumber?.takeIf { number > 0 } ?: -1, number)
    }
}
