package com.github.avbox.osc.ui

import com.github.avbox.osc.api.SkipMatcher
import com.github.avbox.osc.player.SkipLookup
import com.github.avbox.osc.player.SkipPlan
import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.avbox.osc.R
import kotlinx.coroutines.flow.first
import com.github.avbox.osc.api.ApiConfig
import com.github.avbox.osc.event.UiChange
import com.github.avbox.osc.event.UiEvents
import com.github.avbox.osc.bean.AbsXml
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.SourceInteraction
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.data.AppGraph
import com.github.avbox.osc.data.EpisodeMatcher
import com.github.avbox.osc.data.EpisodeTotals
import com.github.avbox.osc.data.HistoryWriter
import com.github.avbox.osc.data.VodFollow
import com.github.avbox.osc.util.SearchSettingsState
import com.github.avbox.osc.player.PlaybackService
import com.github.avbox.osc.player.PlaybackSession
import com.github.avbox.osc.player.RemoteResume
import com.github.avbox.osc.player.playerProgressKey
import com.github.avbox.osc.sync.RemoteWatch
import com.github.avbox.osc.ui.page.takeRemoteRecord
import com.github.avbox.osc.ui.settings.UiSettingsState
import com.github.avbox.osc.sourcedata.PushUrlParser
import com.github.avbox.osc.sourcedata.SourceViewModel
import com.github.avbox.osc.util.AppContextHolder
import com.github.avbox.osc.api.MdbListRatings
import com.github.avbox.osc.api.DoubanRatings
import com.github.avbox.osc.api.TmdbApi
import com.github.avbox.osc.api.TmdbPoster
import com.github.avbox.osc.bean.TmdbDetail
import com.github.avbox.osc.bean.TmdbEpisode
import com.github.avbox.osc.bean.TmdbSearchHit
import com.github.avbox.osc.bean.TmdbPosterCache
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.osc.util.TmdbImages
import com.github.avbox.osc.util.HistoryHelper
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.LanguageManager
import com.github.avbox.osc.sourcedata.Thunder
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.github.avbox.osc.ui.components.toVodInfo

internal fun matchedEntryPath(custom: String, images: List<String>?, poster: String?): String? =
    custom.takeIf { it.isNotBlank() } ?: images?.firstOrNull { it.isNotBlank() } ?: poster?.takeIf { it.isNotBlank() }

internal fun episodeNumbersFor(items: List<VodInfo.VodSeries>): List<Int> =
    items.map { EpisodeMatcher.extractEpisodeNumber(it.name) }

internal fun episodeLinesFor(info: VodInfo): List<String> = EpisodeMatcher.lineFlagsInDisplayOrder(info)

class DetailViewModel : ViewModel(), TmdbPosterCache {

    val tmdbPosterStyleCode: StateFlow<Int> = TmdbImages.configEpoch
        .map { KV.get(KVKeys.TMDB_POSTER_STYLE, 0) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, KV.get(KVKeys.TMDB_POSTER_STYLE, 0))

    override fun tmdbCachedPoster(name: String?, year: Int, altName: String?): String? =
        TmdbPoster.cachedPoster(name, year, altName)

    private val heroPreviewResolver = com.github.avbox.osc.sourcedata.HeroPreviewResolver()

    fun rejectHeroPreview(preview: com.github.avbox.osc.bean.HeroPreview) = heroPreviewResolver.reject(preview)

    fun heroPreviewDataSource(headers: Map<String, String>): androidx.media3.datasource.DataSource.Factory {
        val client = com.github.avbox.osc.net.HttpClients.itvClient()
            ?: com.github.avbox.osc.net.HttpClients.defaultClient
            ?: okhttp3.OkHttpClient()
        return com.github.avbox.osc.player.core.OkHttpDataSource.Factory(client)
            .setDefaultRequestProperties(headers)
    }

    suspend fun resolveHeroPreview(): com.github.avbox.osc.bean.HeroPreview? {
        val info = vodInfo ?: return null
        if (ApiConfig.get().getSource(sourceKey)?.manualOnly == true || SourceInteraction.isCommand(info.name)) return null
        if (_inlinePlayback.value || _fullScreen.value || _audioCheck.value != null) return null
        return heroPreviewResolver.resolve(info)
    }

    private fun str(resId: Int, vararg args: Any): String {
        val context = AppContextHolder.context() ?: return ""
        return LanguageManager.localized(context).getString(resId, *args)
    }

    sealed interface PageState {
        data object Loading : PageState
        data class Empty(val msg: String? = null) : PageState
        data object Ready : PageState
    }

    data class SourceChip(val key: String, val name: String)

    private val _pageState = MutableStateFlow<PageState>(PageState.Loading)
    val pageState = _pageState.asStateFlow()

    data class VodUiSnapshot(val rev: Int, val info: VodInfo)

    private val _vodUi = MutableStateFlow<VodUiSnapshot?>(null)
    val vodUi: StateFlow<VodUiSnapshot?> = _vodUi.asStateFlow()
    private val _fullScreen = MutableStateFlow(false)
    val fullScreen = _fullScreen.asStateFlow()
    private val _rotating = MutableStateFlow(false)
    val rotating: StateFlow<Boolean> = _rotating.asStateFlow()
    private val _enteringFullscreen = MutableStateFlow(false)
    val enteringFullscreen = _enteringFullscreen.asStateFlow()
    private val _exitingFullscreen = MutableStateFlow(false)
    val exitingFullscreen = _exitingFullscreen.asStateFlow()
    private val _playSignal = MutableStateFlow(0)
    private var pendingPlayClickMs = -1L
    private val _audioCheck = MutableStateFlow<DetailAudioCheck?>(null)
    internal val audioCheck = _audioCheck.asStateFlow()
    private val _inlinePlayback = MutableStateFlow(false)
    val inlinePlayback = _inlinePlayback.asStateFlow()

    fun closeInlinePlayback() {
        com.github.avbox.osc.sync.LanAuto.trigger()
        _audioCheck.value = null
        _inlinePlayback.value = false
    }

    val playSignal = _playSignal.asStateFlow()
    private val _collected = MutableStateFlow(false)
    val collected = _collected.asStateFlow()
    private val _follow = MutableStateFlow<VodFollow?>(null)
    val follow = _follow.asStateFlow()

    private val _tmdbDetail = MutableStateFlow<TmdbDetail?>(null)
    val tmdbDetail = _tmdbDetail.asStateFlow()
    private val _mdbListRatings = MutableStateFlow<Map<String, Double>>(emptyMap())
    val mdbListRatings = _mdbListRatings.asStateFlow()
    private val publicDouban=com.github.avbox.osc.api.DoubanPublicRatings()
    private val matchedSubjects = kotlinx.coroutines.flow.MutableStateFlow<Pair<com.github.avbox.osc.api.DoubanRatingQuery,String>?>(null)
    private val doubanLoader = com.github.avbox.osc.api.DoubanRatingLoader(viewModelScope) { query ->
        val resolver = com.github.avbox.osc.api.DoubanRatingResolver(
            metadataSources = {
                ApiConfig.get().getSourceBeanList()
                    .filter(com.github.avbox.osc.sourcedata.SourceHelper::isDoubanSource)
                    .mapNotNull { it.key }
            },
            search = sourceViewModel::lookupSearch,
            detail = sourceViewModel::lookupDetail,
            fetchScore = DoubanRatings::score,
            cachedScore = { DoubanRatings.rememberedScore(it.title, it.year) },
            matchedSubject = { id -> matchedSubjects.value = query to id },
            publicScore = publicDouban::lookup,
        )
        resolver.resolve(query)?.also { DoubanRatings.rememberScore(query.title, query.year, it) }
    }
    val doubanRating = doubanLoader.rating
    private var navigationDoubanScore: Double? = null
    private var navigationDoubanId: String? = null
    private var detailRatingsJob: Job? = null
    private val _tmdbLogoPath = MutableStateFlow<String?>(null)
    val tmdbLogoPath = _tmdbLogoPath.asStateFlow()
    private val _tmdbEpisodeMeta = MutableStateFlow<List<TmdbEpisode>?>(null)
    val tmdbEpisodeMeta = _tmdbEpisodeMeta.asStateFlow()
    private val _tmdbHeroImages = MutableStateFlow<TmdbImagesState?>(null)
    val tmdbHeroImages = _tmdbHeroImages.asStateFlow()
    private val _tmdbHeroBackdrops = MutableStateFlow<TmdbImagesState?>(null)
    val tmdbHeroBackdrops = _tmdbHeroBackdrops.asStateFlow()
    private val _tmdbPosterPath = MutableStateFlow<TmdbPosterPathState?>(null)
    val tmdbPosterPath = _tmdbPosterPath.asStateFlow()

    fun seasonHintFor(name: String?, flag: String?): Int? =
        manualMatch(name, vodInfo?.year ?: 0)?.selectedSeason ?: TmdbApi.parseSeasonHint(name) ?: TmdbApi.parseSeasonHint(flag)

    fun doubanBinding(source: String?, id: String?, title: String, year: Int): String? {
        val configured = KV.get<String>(DoubanRatings.bindingKey(title, year))
            ?: KV.get<String>(DoubanRatings.bindingKey(title, 0))
        if (configured != null || source.isNullOrBlank() || id.isNullOrBlank()) return configured
        val legacyKey = "douban_binding_" + com.github.avbox.osc.util.MD5.string2MD5("$source\n$id")
        return KV.get(legacyKey)
    }

    internal suspend fun loadReviews(id: String, long: Boolean) =
        com.github.avbox.osc.api.DoubanPublicRatings().reviews(id, long).orEmpty()

    internal suspend fun reviewSubject(): String? {
        val info = vodInfo ?: return null
        val source = info.sourceKey ?: firstsourceKey
        val title = info.name.orEmpty()
        val bound = doubanBinding(source, info.id, title, info.year)
        val isDouban = com.github.avbox.osc.sourcedata.SourceHelper.isDoubanSource(ApiConfig.get().getSource(source))
        return DoubanRatings.parseBinding(bound.orEmpty())
            ?: DoubanRatings.parseBinding(info.doubanId.orEmpty())
            ?: DoubanRatings.parseBinding(info.id.orEmpty()).takeIf { isDouban }
            ?: publicDouban.subjectId(
                com.github.avbox.osc.api.DoubanRatingQuery(title, info.year, source, info.id,
                    info.doubanId, info.doubanScore, bound, isDouban, info.en))
    }

    fun refreshDoubanRating() {
        val info = vodInfo
        if (info == null) {
            loadSocial(null)
            doubanLoader.load(null)
            return
        }
        val source = info.sourceKey ?: firstsourceKey
        doubanLoader.load(com.github.avbox.osc.api.DoubanRatingQuery(
            title = info.name.orEmpty(), year = info.year, sourceKey = source, videoId = info.id,
            subjectId = info.doubanId, sourceScore = info.doubanScore,
            binding = doubanBinding(source, info.id, info.name.orEmpty(), info.year),
            sourceIsDouban = com.github.avbox.osc.sourcedata.SourceHelper.isDoubanSource(ApiConfig.get().getSource(source)),
            altTitle = info.en,
        ).also { loadSocial(it) })
    }

    private val skipMatcher = SkipMatcher()

    internal suspend fun prepareSkip(allowTitleSearch: Boolean): SkipPlan {
        val info = vodUi.value?.info ?: return SkipPlan.fixed(SkipLookup.MissingMetadata)
        val detail = tmdbDetail.value?.takeIf { tmdbDetailKey?.take(3) == listOf(info.name, info.en, info.year) }
        val manual = manualMatch(info.name, info.year)
        val target = if (manual == null) info else info.copy(skipMetadata = com.github.avbox.osc.bean.SkipMetadata(
            tmdb = manual.id, mediaType = manual.mediaType, season = manual.selectedSeason ?: info.skipMetadata?.season))
        return skipMatcher.prepare(target, detail, allowTitleSearch)
    }

    private val posterSlots = kotlinx.coroutines.sync.Semaphore(2)
    private val sitePosters = android.util.LruCache<Pair<String, String>, String>(80)
    internal suspend fun siteCover(source: String, hit: com.github.avbox.osc.api.DoubanSuggestion): String? {
        if (source.isBlank() || ApiConfig.get().getSource(source)?.isSearchable() != true) return null
        val key = source to hit.id
        sitePosters.get(key)?.let { return it }
        posterSlots.acquire()
        try {
            return sitePosters.get(key) ?: kotlinx.coroutines.withTimeoutOrNull(4500L) {
                val matches = sourceViewModel.lookupSearch(source, hit.title)
                com.github.avbox.osc.api.stationPoster(hit, matches)?.also { sitePosters.put(key, it) }
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { return null }
        finally { posterSlots.release() }
    }

    internal suspend fun recommendationCover(hit: com.github.avbox.osc.api.DoubanSuggestion) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { publicDouban.cover(hit) }

    private val _recommendations = MutableStateFlow<List<com.github.avbox.osc.api.DoubanSuggestion>>(emptyList())
    internal val recommendations = _recommendations.asStateFlow()
    internal val shortReviews = MutableStateFlow<Pair<String?,List<com.github.avbox.osc.bean.DoubanReview>>?>(null)
    private var socialJob:kotlinx.coroutines.Job?=null
    private var socialKey:List<Any?>?=null

    private fun loadSocial(query:com.github.avbox.osc.api.DoubanRatingQuery?) {
        val key=query?.let { listOf(it) }
        if(key==socialKey) return
        socialKey=key
        socialJob?.cancel()
        matchedSubjects.value = null
        _recommendations.value=emptyList()
        shortReviews.value=null
        if(query==null) return
        socialJob=viewModelScope.launch {
            var fromAlias = false
            var subject = reviewSubject()
            if (subject == null && query.binding == null) {
                val hit = TmdbPoster.matchedTitle(query.title, query.year)
                if (hit != null && key == socialKey) {
                    val names = listOf(hit.title, hit.originalTitle).distinct().filter {
                        it.isNotBlank() && !com.github.avbox.osc.api.DoubanRatingResolver.sameTitle(it, query.title)
                    }
                    for (name in names) {
                        subject = publicDouban.subjectId(query.copy(title = name, altTitle = query.title))
                        if (subject != null) { fromAlias = true; break }
                    }
                }
                if (subject == null) subject = kotlinx.coroutines.withTimeoutOrNull(8000L) {
                    matchedSubjects.first { it?.first == query }?.second
                }
            }
            val id = subject
            if (fromAlias && id != null && key == socialKey && doubanRating.value == null && query.binding == null &&
                query.sourceScore == null && query.subjectId.isNullOrBlank()) {
                doubanLoader.load(query.copy(subjectId = id))
            }
            if(key!=socialKey) return@launch
            if(id!=null) launch {
                val hits=publicDouban.recommendations(id)
                if(key==socialKey) _recommendations.value=hits
            }
            val rows=id?.let { loadReviews(it,false) }.orEmpty()
            if(key==socialKey) shortReviews.value=id to rows
        }
    }

    internal fun matchKey(title: String, year: Int) =
        TmdbPoster.bindingKey(vodInfo?.sourceKey ?: firstsourceKey, vodInfo?.id ?: vodId, title, year)

    internal fun matchedItem(key: String) = TmdbPoster.binding(key)

    internal suspend fun seasonChoices(hit: TmdbSearchHit) = withContext(Dispatchers.IO) {
        TmdbPoster.resolveDetail(hit.title, hit.year, match = hit)?.seasons.orEmpty()
            .map { it.seasonNumber }.filter { it > 0 }.distinct().sorted()
    }

    internal suspend fun searchTmdb(query: String) =
        withContext(Dispatchers.IO) { TmdbPoster.searchForBinding(query) }

    internal fun setMatch(key: String, hit: TmdbSearchHit?) {
        bindingIndex()?.let { index ->
            val previous = KV.get<String>(index)
            if (previous != null && previous != key) KV.delete(previous)
            if (hit == null) {
                KV.delete(index)
                KV.delete(index + "_title")
            } else {
                KV.put(index + "_title", vodInfo?.name.orEmpty())
                KV.put(index, key)
            }
        }
        TmdbPoster.bind(key, hit)
    }

    // List entries may omit the year or use a different title from the detail response.
    private fun bindingIndex(): String? {
        val source = vodInfo?.sourceKey ?: firstsourceKey
        val id = vodInfo?.id ?: vodId
        if (source.isBlank() || id.isBlank()) return null
        return "entry_" + TmdbPoster.bindingKey(source, id, "", 0)
    }

    private fun manualMatch(title: String?, year: Int): TmdbSearchHit? {
        if (!TmdbImages.isActive()) return null
        val index = bindingIndex()
        val saved = index?.let { KV.get<String>(it) }
        val key = matchKey(title.orEmpty(), year)
        index?.let { TmdbPoster.indexedBinding(it, title) }?.let { return it }
        matchedItem(key)?.let {
            if (index != null && saved != key) KV.put(index, key)
            return it
        }
        TmdbPoster.libraryHint(vodInfo?.sourceKey ?: firstsourceKey, vodInfo?.skipMetadata, title, year)?.let { return it }
        return null
    }

    internal fun artworkIdentity(info: VodInfo?) =
        listOf(info?.sourceKey, info?.id, info?.type, info?.skipMetadata)

    private fun artworkWork(title: String?, alt: String?, year: Int): TmdbPoster.Work {
        val info = vodInfo
        return TmdbPoster.Work(title, alt, year, info?.type, info?.skipMetadata, manualMatch(title, year))
    }

    internal fun entryArtwork(target: DetailNavStack.Target?, wide: Boolean): String? {
        if (target == null || !TmdbImages.isActive()) return null
        val match = artworkWork(target.title, target.altTitle, target.year).cached() ?: return null
        val custom = KV.get("custom_hero_" + match.mediaType + "_" + match.id + "_" + wide, "")
        val paths = if (wide) TmdbPoster.cachedBackdrops(target.title, target.year, target.altTitle, match)
            else TmdbPoster.cachedImages(target.title, target.year, target.altTitle, match)
        return matchedEntryPath(custom, paths, match.posterPath)
    }

    fun ensureTmdbDetail(name: String?, altName: String?, year: Int) {
        if (name.isNullOrBlank()) {
            detailRatingsJob?.cancel()
            _tmdbDetail.value = null
            _mdbListRatings.value = emptyMap()
            tmdbDetailKey = null
            return
        }
        val epoch = TmdbImages.configEpoch.value
        val mdbListKey = KV.get(KVKeys.MDBLIST_API_KEY, "")
        val key = listOf(name, altName, year, epoch, mdbListKey, artworkIdentity(vodInfo))
        if (tmdbDetailKey == key) return
        tmdbDetailKey = key
        val work = artworkWork(name, altName, year)
        val cached = work.cached()?.let { TmdbPoster.cachedDetail(name, year, altName, it) }
        _tmdbDetail.value = cached
        detailRatingsJob?.cancel()
        _mdbListRatings.value = emptyMap()
        detailRatingsJob = viewModelScope.launch {
            val resolved = cached?.let { TmdbPoster.refreshMissingRating(TmdbPoster.refreshCompanyMetadata(it)) } ?: work.resolve()?.let { TmdbPoster.resolveDetail(name, year, altName, it) }
                ?: run {
                    kotlinx.coroutines.delay(1800)
                    if (tmdbDetailKey != key) return@launch
                    work.resolve()?.let { TmdbPoster.resolveDetail(name, year, altName, it) }
                }
            if (tmdbDetailKey != key || resolved == null) return@launch
            _tmdbDetail.value = resolved
            val ratings = MdbListRatings.ratings(resolved.tmdbId, resolved.mediaType, mdbListKey)
            if (tmdbDetailKey == key) _mdbListRatings.value = ratings.orEmpty()
        }
    }

    fun ensureTmdbLogo(title: String?, altTitle: String?, year: Int) {
        if (title.isNullOrBlank()) {
            _tmdbLogoPath.value = null
            tmdbLogoKey = null
            return
        }
        val epoch = TmdbImages.configEpoch.value
        val key = listOf(title, altTitle, year, epoch, artworkIdentity(vodInfo))
        if (tmdbLogoKey == key) return
        tmdbLogoKey = key
        val work = artworkWork(title, altTitle, year)
        val cached = work.cached()?.let { TmdbPoster.cachedLogo(title, year, altTitle, it) }
        _tmdbLogoPath.value = cached
        if (cached == null) {
            viewModelScope.launch {
                val resolved = work.resolve()?.let { TmdbPoster.resolveLogo(title, year, altTitle, it) }.orEmpty()
                if (tmdbLogoKey == key) _tmdbLogoPath.value = resolved
            }
        }
    }

    fun ensureTmdbEpisodeMeta(
        name: String?,
        altName: String?,
        year: Int,
        episodeCount: Int,
        seasonHint: Int?,
        sourceOrder: List<Int>,
    ) {
        if (name.isNullOrBlank() || episodeCount <= 0) {
            _tmdbEpisodeMeta.value = null
            tmdbEpisodeMetaKey = null
            return
        }
        val epoch = TmdbImages.configEpoch.value
        val key = listOf(name, altName, year, episodeCount, seasonHint, sourceOrder, epoch, artworkIdentity(vodInfo))
        if (tmdbEpisodeMetaKey == key) return
        tmdbEpisodeMetaKey = key
        val work = artworkWork(name, altName, year)
        val cached = work.cached()?.let {
            TmdbPoster.cachedEpisodeMeta(name, episodeCount, seasonHint, sourceOrder, altName, it)
        }
        _tmdbEpisodeMeta.value = cached
        if (cached == null) {
            viewModelScope.launch {
                val resolved = work.resolve()?.let {
                    TmdbPoster.resolveEpisodeMeta(name, year, episodeCount, seasonHint, sourceOrder, altName, it)
                }
                if (tmdbEpisodeMetaKey == key) _tmdbEpisodeMeta.value = resolved
            }
        }
    }

    private val _customHeroPoster = MutableStateFlow<Map<String, String>>(emptyMap())
    val customHeroPoster = _customHeroPoster.asStateFlow()
    private var customHeroPosterJob: kotlinx.coroutines.Job? = null
    private val _posterChoices = MutableStateFlow<List<com.github.avbox.osc.bean.TmdbPosterChoice>?>(null)
    val posterChoices = _posterChoices.asStateFlow()
    private var posterChoicesJob: kotlinx.coroutines.Job? = null

    fun loadPosterChoices(mediaType: String?, id: Int, season: Int?) {
        posterChoicesJob?.cancel()
        _posterChoices.value = null
        if (id <= 0 || mediaType.isNullOrBlank()) return
        posterChoicesJob = viewModelScope.launch {
            _posterChoices.value = TmdbPoster.posterChoices(mediaType, id, season)
        }
    }

    fun loadCustomHeroPoster(mediaType: String?, id: Int, backdrop: Boolean) {
        customHeroPosterJob?.cancel()
        _customHeroPoster.value = emptyMap()
        if (id <= 0 || mediaType.isNullOrBlank()) return
        val key = "custom_hero_${mediaType}_${id}_$backdrop"
        customHeroPosterJob = viewModelScope.launch {
            val other = key.substringBeforeLast('_') + "_" + !backdrop
            _customHeroPoster.value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                mapOf(key to KV.get(key, ""), other to KV.get(other, ""))
            }
        }
    }

    fun chooseCustomHeroPoster(mediaType: String?, id: Int, backdrop: Boolean, path: String) {
        if (id <= 0 || mediaType.isNullOrBlank()) return
        customHeroPosterJob?.cancel()
        val key = "custom_hero_${mediaType}_${id}_$backdrop"
        customHeroPosterJob = viewModelScope.launch {
            val saved = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { KV.put(key, path) }
            if (saved) {
                _customHeroPoster.update { it + (key to path) }
                TmdbImages.notifyConfigChanged()
            }
            else com.github.avbox.osc.util.AppLog.e("Custom poster could not be saved")
        }
    }

    fun ensureTmdbHeroImages(title: String?, altTitle: String?, year: Int) {
        val work = artworkWork(title, altTitle, year)
        ensureTmdbImages(
            title, altTitle, year, _tmdbHeroImages,
            cached = { name, y, alt -> work.cached()?.let { TmdbPoster.cachedImages(name, y, alt, it) } },
            resolve = { name, y, alt -> work.resolve()?.let { TmdbPoster.resolveImages(name, y, alt, it) }.orEmpty() },
        )
    }

    fun ensureTmdbHeroBackdrops(title: String?, altTitle: String?, year: Int) {
        val work = artworkWork(title, altTitle, year)
        ensureTmdbImages(
            title, altTitle, year, _tmdbHeroBackdrops,
            cached = { name, y, alt -> work.cached()?.let { TmdbPoster.cachedBackdrops(name, y, alt, it) } },
            resolve = { name, y, alt -> work.resolve()?.let { TmdbPoster.resolveBackdrops(name, y, alt, it) }.orEmpty() },
        )
    }

    private fun ensureTmdbImages(
        title: String?,
        altTitle: String?,
        year: Int,
        target: MutableStateFlow<TmdbImagesState?>,
        cached: (String, Int, String?) -> List<String>?,
        resolve: suspend (String, Int, String?) -> List<String>,
    ) {
        if (title.isNullOrBlank()) {
            target.value = null
            return
        }
        val key = listOf(title, altTitle, year, TmdbImages.configEpoch.value, artworkIdentity(vodInfo))
        if (target.value?.key == key) return
        val cachedPaths = cached(title, year, altTitle)
        target.value = TmdbImagesState(key, cachedPaths)
        if (cachedPaths == null) {
            viewModelScope.launch {
                val resolved = resolve(title, year, altTitle)
                if (target.value?.key == key) target.value = TmdbImagesState(key, resolved)
            }
        }
    }

    data class TmdbImagesState(val key: List<Any?>, val paths: List<String>?)


    data class TmdbPosterPathState(val key: List<Any?>, val path: String?)

    fun ensureTmdbPosterPath(title: String?, altTitle: String?, year: Int) {
        val key = listOf(title, altTitle, year, TmdbImages.configEpoch.value, artworkIdentity(vodInfo))
        if (title.isNullOrBlank() || !TmdbImages.isActive()) {
            _tmdbPosterPath.value = TmdbPosterPathState(key, "")
            return
        }
        if (_tmdbPosterPath.value?.key == key) return
        val work = artworkWork(title, altTitle, year)
        val cached = work.cached()?.let(TmdbPoster::cachedWorkPoster).orEmpty()
        _tmdbPosterPath.value = TmdbPosterPathState(key, cached)
        if (cached.isEmpty()) {
            viewModelScope.launch {
                val resolved = work.resolve()?.let { TmdbPoster.workPoster(it) }.orEmpty()
                if (_tmdbPosterPath.value?.key == key) {
                    _tmdbPosterPath.value = TmdbPosterPathState(key, resolved)
                }
            }
        }
    }

    private var tmdbDetailKey: List<Any?>? = null
    private var tmdbLogoKey: List<Any?>? = null
    private var tmdbEpisodeMetaKey: List<Any?>? = null
    private val _qualityOptions = MutableStateFlow<List<String>>(emptyList())
    val qualityOptions = _qualityOptions.asStateFlow()
    private val _qualitySelected = MutableStateFlow(0)
    val qualitySelected = _qualitySelected.asStateFlow()
    private val _sourceChips = MutableStateFlow<List<SourceChip>>(emptyList())
    val sourceChips = _sourceChips.asStateFlow()
    private val _sourcesSearching = MutableStateFlow(false)
    val sourcesSearching = _sourcesSearching.asStateFlow()
    private val _episodeSheet = MutableStateFlow(false)
    val episodeSheet = _episodeSheet.asStateFlow()
    private val _toastEvent = MutableSharedFlow<String>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val toastEvent: SharedFlow<String> = _toastEvent.asSharedFlow()


    private val playbackCommandChannel = Channel<PlaybackCommand>(Channel.BUFFERED)
    val playbackCommands: Flow<PlaybackCommand> = playbackCommandChannel.receiveAsFlow()

    private var pendingRemote: RemoteWatch.Item? = null
    private var remoteResume: RemoteResume? = null
    var vodInfo: VodInfo? = null; private set
    var vodId = ""; private set
    var sourceKey = ""; private set
    var firstsourceKey = ""; private set

    private var manualLineSwitchPending = false

    private var manualLineSwitchTargetIndex = -1

    private var vodName = ""
    private var vodPicture = ""
    private var fromCollect = false

    val pendingPicture: String get() = vodPicture
    private val _entry = MutableStateFlow<DetailNavStack.Target?>(null)
    internal val entry = _entry.asStateFlow()

    private val sourceViewModel = SourceViewModel()
    private val navStack = DetailNavStack()
    private var searchJob: Job? = null
    private var detailBuildToken = 0

    private var detailRequestToken = 0

    private var detailRetryTarget: String? = null
    private var detailRetryJob: Job? = null

    private val fallbackCandidates = ArrayList<Movie.Video>()
    private val candidateKeys = HashSet<String>()
    private val triedKeys = HashSet<String>()
    private val usedSourceKeys = HashSet<String>()
    private val semaphore = Semaphore(SOURCE_SEARCH_CONCURRENCY)
    private val pendingSearchDone = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val searchCaller = SourceViewModel()
    private var fallbackOrigin: SwitchSnapshot? = null
    private var waitingForPlaybackFallback = false
    private var sourceHops = 0
    private var fallbackLoadingCandidate = false
    private var fallbackActive = false
    private var fallbackAutoSwitch = false
    private var fallbackEpisode: VodInfo.VodSeries? = null
    private var fallbackEpisodeIndex = -1
    private var detailTimeoutScheduled = false
    private var detailTimeoutJob: Job? = null

    private class SwitchSnapshot(
        val vodInfo: VodInfo,
        val vodId: String,
        val sourceKey: String,
        val firstsourceKey: String,
        val vodName: String,
        val vodPicture: String,
        val wasPlaying: Boolean,
    )

    private var switchSnapshot: SwitchSnapshot? = null

    private var searchToken = 0
    private var searchTitle = ""

    init {
        viewModelScope.launch {
            sourceViewModel.detailResult.flow.collect { data ->
                if (DetailResponseGuard.isCurrent(detailRequestToken, data?.detailToken)) onDetailResult(data)
            }
        }
        viewModelScope.launch {
            searchCaller.searchResult.flow.collect { onSearchResult(it) }
        }
        observeUiEvents()
        observeEngineState()
    }

    private var engineStateJob: Job? = null

    private fun observeEngineState() {
        if (engineStateJob?.isActive == true) return
        engineStateJob = viewModelScope.launch {
            while (isActive) {
                val engine = PlaybackService.peek()
                val controller = engine?.controller()
                if (engine == null || controller == null) {
                    delay(250)
                    continue
                }
                val subscriptions = launch {
                    launch {
                        controller.selection.collect {
                            val playing = controller.vod() ?: return@collect
                            syncPlayingVodInfo(playing)
                        }
                    }
                    launch {
                        controller.quality.collect { result ->
                            val playing = controller.vod() ?: return@collect
                            val info = vodInfo ?: return@collect
                            if (playing.id != info.id || playing.sourceKey != info.sourceKey) return@collect
                            updateQualityOptions(result)
                        }
                    }
                    launch {
                        controller.persistedPlayerCfg.collect { cfg ->
                            val playing = controller.vod() ?: return@collect
                            val info = vodInfo ?: return@collect
                            if (playing.id != info.id || playing.sourceKey != info.sourceKey) return@collect
                            if (cfg != null && info.playerCfg != cfg) {
                                commitVodInfo(info.copy(playerCfg = cfg))
                                insertVod()
                            }
                        }
                    }
                }
                while (isActive && PlaybackService.peek() === engine) delay(500)
                subscriptions.cancel()
            }
        }
    }

    var backgroundPlaybackRestored = false; private set

    fun initFromIntent(intent: Intent?) {
        if (vodId.isNotEmpty()) return
        val target = parseTarget(intent) ?: return
        navStack.push(target)
        val controller = PlaybackService.peek()?.controller()
        val session = controller?.currentSession()
        if (com.github.avbox.osc.player.state.PlaybackSettingsState.config.backgroundPlayback &&
            session != null && session.matchesVideo(target.sourceKey, target.vodId) && controller.isPlaybackStarted()
        ) {
            val playing = session.vod()
            vodId = target.vodId
            sourceKey = target.sourceKey
            firstsourceKey = target.sourceKey
            vodName = target.title
            vodPicture = target.picture
            _entry.value = target
            publishVodInfo(playing)
            _pageState.value = PageState.Ready
            _inlinePlayback.value = true
            backgroundPlaybackRestored = true
            return
        }
        applyTarget(target, intent?.takeRemoteRecord(target.title))
    }

    fun pushTargetFromIntent(intent: Intent?) {
        val target = parseTarget(intent) ?: return
        if (!navStack.push(target)) return
        applyTarget(target, intent?.takeRemoteRecord(target.title))
    }

    fun backToPreviousTarget(): Boolean {
        val previous = navStack.pop() ?: return false
        applyTarget(previous)
        return true
    }

    private fun parseTarget(intent: Intent?): DetailNavStack.Target? {
        val bundle = intent?.extras ?: return null
        return DetailNavStack.Target(
            vodId = bundle.getString("id", "").orEmpty(),
            sourceKey = bundle.getString("sourceKey", "").orEmpty(),
            title = bundle.getString("title", "").orEmpty(),
            picture = bundle.getString("picture", "").orEmpty(),
            fromCollect = bundle.getBoolean("collect", false),
            year = bundle.getInt("year", 0),
            altTitle = bundle.getString("altTitle"),
            doubanScore = if (bundle.containsKey("doubanScore")) bundle.getDouble("doubanScore").takeIf { it > 0 && it <= 10 } else null,
            doubanId = DoubanRatings.parseBinding(bundle.getString("doubanId").orEmpty()),
        )
    }

    private fun applyTarget(target: DetailNavStack.Target, remoteRecord: String? = null) {
        cancelInFlightContent()
        resetContentState()
        pendingRemote = remoteRecord?.let(RemoteWatch::parseItem)
        sendCommand(PlaybackCommand.StopForContentSwitch)
        sendCommand(PlaybackCommand.SetEpisodeSheetOpen(false))
        fromCollect = target.fromCollect
        navigationDoubanScore = target.doubanScore
        navigationDoubanId = target.doubanId
        vodName = target.title
        vodPicture = target.picture
        _entry.value = target
        loadDetail(target.vodId, target.sourceKey)
        AppLog.i("echo-detail-open collect=$fromCollect key=$sourceKey id=$vodId")
        if (vodName.isNotEmpty()) startSourceSearch()
    }

    private fun cancelInFlightContent() {
        searchJob?.cancel()
        searchJob = null
        pendingSearchDone.values.forEach { it.complete(Unit) }
        pendingSearchDone.clear()
        cancelDetailTimeout()
        searchToken = SEARCH_SEQ.incrementAndGet()
    }

    private fun resetContentState() {
        closeInlinePlayback()
        publishVodInfo(null)
        switchSnapshot = null
        firstsourceKey = ""
        searchTitle = ""
        manualLineSwitchPending = false
        _collected.value = false
        _follow.value = null
        _sourcesSearching.value = false
        _qualityOptions.value = emptyList()
        _qualitySelected.value = 0
        _episodeSheet.value = false
        _pageState.value = PageState.Loading
        fallbackEpisode = null
        fallbackEpisodeIndex = -1
        usedSourceKeys.clear()
        sourceHops = 0
        detailRetryTarget = null
        resetEngineState(keepChips = false)
    }

    fun onFullScreenToggleRequested(requested: Boolean, facts: DetailPlaybackFacts, keepPlaying: Boolean = false) {
        if (requested) {
            val reason = DetailFullScreenGate.refusalReason(
                _pageState.value,
                loadingText = { str(R.string.detail_content_not_ready) },
                emptyText = { str(R.string.detail_empty_source) },
            )
            if (reason != null) {
                _toastEvent.tryEmit(reason)
                return
            }
            enterFullscreen()
            return
        }
        val next = DetailFullScreenSlide.exit(slideState()) ?: return
        applySlideState(next)
        if (keepPlaying) {
            _inlinePlayback.value = true
        } else {
            cancelPendingPlaybackFallback()
            Thunder.cancelPendingParse()
        }
        _rotating.value = DetailPlaybackCommands.exitFullScreenState(facts).second
    }

    fun settleRotation() {
        if (!_rotating.value) return
        _rotating.value = false
    }

    fun bumpRevision() {
        _vodUi.update { it?.copy(rev = it.rev + 1) }
    }

    private fun commitVodInfo(info: VodInfo, refreshRatings: Boolean = true) {
        vodInfo = info
        if (refreshRatings) refreshDoubanRating()
        _vodUi.update { it?.copy(info = info, rev = it.rev + 1) }
    }

    private fun publishVodInfo(info: VodInfo?, resume: RemoteResume? = null) {
        remoteResume = resume
        vodInfo = info
        refreshDoubanRating()
        _vodUi.value = info?.let { VodUiSnapshot(0, it) }
    }

    internal fun onPlayRequested(
        entry: DetailPlaybackEntry,
        tablet: Boolean = false,
        fromMusicPage: Boolean = false,
        clickedAtMs: Long = android.os.SystemClock.elapsedRealtime(),
    ) {
        cancelPendingPlaybackFallback()
        sourceHops = 0
        val list = vodInfo?.seriesMap?.get(vodInfo?.playFlag)
        if (list.isNullOrEmpty()) {
            _toastEvent.tryEmit(str(R.string.detail_no_playable_content))
            return
        }
        applyPlaybackEntry(entry, tablet = tablet, fromMusicPage = fromMusicPage, clickedAtMs = clickedAtMs)
    }

    internal fun isMusicDetail(key: String?, info: VodInfo?): Boolean {
        val actual = info?.sourceKey?.takeIf { it.isNotBlank() } ?: key ?: return false
        return com.github.avbox.osc.util.isMusicSite(ApiConfig.get().getSource(actual)) &&
            !com.github.avbox.osc.util.hasVideoLabel(info?.type) &&
            !com.github.avbox.osc.util.hasVideoLabel(info?.playFlag)
    }

    internal fun shouldCheckAudio(fromMusicPage: Boolean = false): Boolean {
        if (!UiSettingsState.config.musicAutoOpenPage || _fullScreen.value || _inlinePlayback.value) return false
        val info = vodInfo ?: return false
        // The artist page has already identified this catalogue, even for opaque track URLs.
        if (fromMusicPage) return true
        val key = sourceKey.ifBlank { info.sourceKey.orEmpty() }
        val source = if (key.isBlank()) null else ApiConfig.get().getSource(key)
        return DetailPlaybackPolicy.audioCandidate(info, key, source)
    }

    internal fun finishAudioCheck(check: DetailAudioCheck, showVideo: Boolean) {
        if (!_audioCheck.compareAndSet(check, null)) return
        if (showVideo) showPlayback(check.plan, check.tablet)
    }

    private fun showPlayback(plan: DetailPlaybackPlan, tablet: Boolean) {
        _inlinePlayback.value = !(tablet && plan.enterFullScreen)
        if (plan.enterFullScreen) enterFullscreen(immediate = true)
    }

    internal fun applyPlaybackEntry(
        entry: DetailPlaybackEntry,
        resumable: Boolean = false,
        tablet: Boolean = false,
        fromMusicPage: Boolean = false,
        clickedAtMs: Long = -1L,
    ) {
        val plan = DetailPlaybackPolicy.plan(entry, resumable, com.github.avbox.osc.player.state.PlaybackSettingsState.config.detailPlayFullscreen, tablet)
        if (entry == DetailPlaybackEntry.Inline || entry == DetailPlaybackEntry.Episode || entry == DetailPlaybackEntry.PlayCapsule) {
            if (shouldCheckAudio(fromMusicPage)) {
                _audioCheck.value = DetailAudioCheck(plan, tablet)
            } else {
                _audioCheck.value = null
                showPlayback(plan, tablet)
            }
        }
        if (plan.startPlayback) {
            pendingPlayClickMs = clickedAtMs
            _playSignal.value += 1
        }
    }

    private fun enterFullscreen(immediate: Boolean = _inlinePlayback.value) {
        val next = if (immediate) DetailFullScreenSlide.enterInline(slideState())
            else DetailFullScreenSlide.enter(slideState())
        next ?: return
        applySlideState(next)
    }

    fun onEntrySlideFinished() {
        val next = DetailFullScreenSlide.entryFinished(slideState()) ?: return
        applySlideState(next)
    }

    fun onExitSlideFinished() {
        com.github.avbox.osc.sync.LanAuto.trigger()
        applySlideState(DetailFullScreenSlide.exitFinished(slideState()))
    }

    fun cancelEntrySlide() {
        val next = DetailFullScreenSlide.cancelEntry(slideState()) ?: return
        applySlideState(next)
    }

    private fun slideState() = DetailFullScreenSlideState(
        fullScreen = _fullScreen.value,
        entering = _enteringFullscreen.value,
        exiting = _exitingFullscreen.value,
    )

    private fun applySlideState(state: DetailFullScreenSlideState) {
        _fullScreen.value = state.fullScreen
        _enteringFullscreen.value = state.entering
        _exitingFullscreen.value = state.exiting
    }

    private fun consumeManualLineSwitch(): Boolean {
        val pending = manualLineSwitchPending
        manualLineSwitchPending = false
        return pending
    }

    fun showEpisodeSheet() {
        _episodeSheet.value = true
        sendCommand(PlaybackCommand.SetEpisodeSheetOpen(true))
    }

    fun dismissEpisodeSheet() {
        _episodeSheet.value = false
        sendCommand(PlaybackCommand.SetEpisodeSheetOpen(false))
    }

    private fun retryDetailOnce(reason: String): Boolean {
        val key = sourceKey
        val id = vodId
        if (id.isEmpty() || ApiConfig.get().getSource(key)?.manualOnly == true ||
            SourceInteraction.isCommand(vodName) || SourceInteraction.isCommand(searchTitle)) return false
        val target = key + "|" + id
        if (detailRetryTarget == target) return false
        detailRetryTarget = target
        AppLog.i("echo-detail-retry key=$key id=$id reason=$reason")
        detailRetryJob?.cancel()
        detailRetryJob = viewModelScope.launch {
            delay(DETAIL_RETRY_DELAY_MS)
            if (sourceKey == key && vodId == id) loadDetail(id, key)
        }
        return true
    }

    private fun loadDetail(vid: String, key: String) {
        val requestToken = nextDetailRequestToken()
        vodId = vid.orEmpty()
        sourceKey = key.orEmpty()
        firstsourceKey = sourceKey
        usedSourceKeys.add(firstsourceKey)
        refreshCollectState(sourceKey, vodId)
        if (DetailResponseGuard.isUnloadableTarget(vodId, ApiConfig.get().getSource(sourceKey) == null, sourceKey)) {
            onDetailUnavailable()
            return
        }
        _pageState.value = PageState.Loading
        sourceViewModel.getDetail(sourceKey, vodId, false, requestToken)
    }

    private fun nextDetailRequestToken(): Int = ++detailRequestToken

    private fun refreshCollectState(key: String, vid: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val isCollected = try {
                AppGraph.collectRepository.isVodCollect(key, vid)
            } catch (th: Throwable) {
                AppLog.e("DetailViewModel", "collect state read failed: " + th, th)
                return@launch
            }
            val followRecord = try {
                AppGraph.followRepository.find(key, vid)
            } catch (th: Throwable) {
                AppLog.e("DetailViewModel", "follow state read failed: " + th, th)
                return@launch
            }
            withContext(Dispatchers.Main) {
                if (sourceKey != key || vodId != vid) return@withContext
                _collected.value = isCollected
                _follow.value = followRecord
            }
        }
    }

    fun retry() {
        if (vodId.isEmpty()) return
        detailRetryTarget = null
        loadDetail(vodId, sourceKey)
        if (searchTitle.isNotEmpty() && !_sourcesSearching.value) startSourceSearch()
    }

    private fun onDetailUnavailable() {
        if (fallbackActive) {
            fallbackLoadingCandidate = false
            loadNextFallbackCandidate()
            return
        }
        if (vodName.isNotEmpty() && !_sourcesSearching.value) startSourceSearch()
        val staleSource = ApiConfig.get().getSource(sourceKey) == null
        if (!(staleSource && startFallbackIfNeeded(auto = true))) {
            if (!rollbackManualSwitch()) enterEmpty()
        }
    }

    fun onDetailResult(absXml: AbsXml?) {
        if (fallbackActive && !fallbackLoadingCandidate) return
        if (absXml != null && !absXml.sourceKey.isNullOrEmpty() && absXml.sourceKey != sourceKey) return
        val videoList = absXml?.movie?.videoList
        val detailToken = ++detailBuildToken
        if (videoList != null && videoList.isNotEmpty()) {
            val wasFallback = fallbackLoadingCandidate
            val origin = fallbackOrigin
            val previousPlaySignal = _playSignal.value
            // Keep the candidate reserved while history is read. Parallel search results
            // must not replace it between resolving the detail and starting playback.
            if (wasFallback) cancelDetailTimeout()
            if (isSourceErrorMsg(absXml.msg)) {
                if (wasFallback && origin != null) {
                    skipUnplayableCandidate()
                    return
                }
                fallbackLoadingCandidate = false
                if (!rollbackManualSwitch(absXml.msg)) {
                    absXml.msg?.let { _toastEvent.tryEmit(it) }
                    enterEmpty(absXml.msg)
                }
                return
            }
            val detailVideo = videoList[0]
            detailVideo.id = vodId
            if (sourceKey == PushUrlParser.PUSH_FALLBACK && detailVideo.name == vodId) {
                detailVideo.name = vodName.ifBlank { str(R.string.source_push_agent) }
            }
            if (detailVideo.name.isNullOrEmpty()) detailVideo.name = vodName
            if (detailVideo.name.isNullOrEmpty()) detailVideo.name = "TVBox"
            if (detailVideo.pic.isNullOrEmpty() && vodPicture.isNotEmpty()) {
                detailVideo.pic = vodPicture
            }
            val keep = vodInfo?.takeIf { it.id == detailVideo.id && it.sourceKey == detailVideo.sourceKey }
            val keepFlag = keep?.playFlag
            val source = ApiConfig.get().getSource(detailVideo.sourceKey ?: sourceKey)
            val isDouban = com.github.avbox.osc.sourcedata.SourceHelper.isDoubanSource(source)
            val matchesNavigation = com.github.avbox.osc.api.DoubanRatingResolver.sameTitle(detailVideo.name, vodName)
            _entry.value?.takeIf { matchesNavigation }?.let {
                if (detailVideo.year <= 0) detailVideo.year = it.year
                if (detailVideo.en.isNullOrBlank()) detailVideo.en = it.altTitle
            }
            val sourceScore = DoubanRatings.sourceScore(detailVideo, isDouban)
                ?: navigationDoubanScore.takeIf { matchesNavigation }
            val sourceSubject = DoubanRatings.parseBinding(detailVideo.doubanId.orEmpty())
                ?: DoubanRatings.parseBinding(detailVideo.id.orEmpty()).takeIf { isDouban }
            var info = VodInfo.fromVideo(detailVideo).copy(
                doubanScore = DoubanRatings.rememberScore(detailVideo.name, detailVideo.year, sourceScore)
                    ?: DoubanRatings.rememberedScore(detailVideo.name, detailVideo.year),
                doubanId = sourceSubject ?: navigationDoubanId.takeIf { matchesNavigation },
            )
            info = info.copy(sourceKey = detailVideo.sourceKey)
            sourceKey = detailVideo.sourceKey ?: sourceKey

            val recordKey = sourceKey
            val recordId = vodId
            viewModelScope.launch {
                val record = withContext(Dispatchers.IO) {
                    if (HistoryHelper.isIncognito()) null else AppGraph.historyRepository.getVodInfo(recordKey, recordId)
                }
                if (detailToken != detailBuildToken || sourceKey != recordKey || vodId != recordId) return@launch
                val selection = keep?.takeIf { keepFlag != null && !info.seriesMap?.get(keepFlag).isNullOrEmpty() }
                    ?: record
                val flag = selection?.playFlag?.takeIf { !info.seriesMap?.get(it).isNullOrEmpty() }
                    ?: run {
                        val flags = EpisodeMatcher.lineFlagsInDisplayOrder(info).filter { !info.seriesMap?.get(it).isNullOrEmpty() }
                        val scores = if (pendingRemote == null && selection == null)
                            com.github.avbox.osc.player.RouteLearning.scores(info.sourceKey, flags) else emptyMap()
                        flags.maxByOrNull { scores[it] ?: 0 }
                            ?: info.seriesMap?.entries?.firstOrNull { it.value.isNotEmpty() }?.key
                    }
                info = info.copy(
                    playFlag = flag, playerCfg = record?.playerCfg.orEmpty(),
                    reverseSort = selection?.reverseSort == true,
                )
                if (info.reverseSort) info.reverse()
                info = info.copy(playIndex = EpisodeMatcher.restoredIndex(selection, info.seriesMap?.get(flag)))
                val restored = restoredSelection(info)
                info = info.copy(playFlag = restored.first, playIndex = restored.second)
                val choice = pendingRemote
                val resume = if (choice != null && keep == null) {
                    val pending = withContext(Dispatchers.IO) {
                        RemoteResume.forDetail(choice, info, record?.updateTime ?: 0L)
                    }
                    if (detailToken != detailBuildToken || sourceKey != recordKey || vodId != recordId) return@launch
                    if (pending != null || !info.seriesMap.isNullOrEmpty()) pendingRemote = null
                    pending?.takeUnless { HistoryHelper.isIncognito() }
                } else null
                if (resume != null) info = info.copy(playFlag = resume.flag, playIndex = resume.index)
                val playingList = info.seriesMap?.get(info.playFlag)
                if (wasFallback && origin != null && playingList.isNullOrEmpty()) {
                    skipUnplayableCandidate()
                    return@launch
                }
                resetEngineState(keepChips = true)
                if (!playingList.isNullOrEmpty()) {
                    info = info.copy(playIndex = info.playIndex.coerceIn(0, playingList.size - 1))
                }
                publishVodInfo(info, resume)
                if (searchTitle.isEmpty() && !info.name.isNullOrEmpty()) {
                    searchTitle = info.name.orEmpty().trim()
                    startSourceSearch()
                }
                vodName = detailVideo.name ?: vodName
                if (!playingList.isNullOrEmpty()) switchSnapshot = null
                _pageState.value = PageState.Ready
                bumpRevision()
                if (wasFallback && !playingList.isNullOrEmpty()) {
                    val fallbackSource = ApiConfig.get().getSource(sourceKey)
                    _toastEvent.tryEmit(str(R.string.detail_switch_site, fallbackSource?.name ?: sourceKey))
                    if (origin != null && previousPlaySignal == _playSignal.value) {
                        applyPlaybackEntry(DetailPlaybackEntry.SourceFallback, resumable = hasActivePlayer())
                    }
                }
                if (playingList.isNullOrEmpty()) {
                    if (retryDetailOnce("no-line")) return@launch
                    AppLog.i("echo-detail-no-line key=$sourceKey id=$vodId name=${info.name}")
                    _toastEvent.tryEmit(str(R.string.detail_no_playable_content))
                }
            }
        } else {
            if (fallbackLoadingCandidate) {
                if (fallbackOrigin != null) {
                    skipUnplayableCandidate()
                    return
                }
                if (absXml?.pythonDetailTimedOut != true && retryDetailOnce("empty-candidate")) return
                fallbackLoadingCandidate = false
                cancelDetailTimeout()
                loadNextFallbackCandidate()
                return
            }
            handleEmptyDetail(absXml)
        }
    }

    private fun handleEmptyDetail(data: AbsXml?) {
        val msg = data?.msg.orEmpty()
        if (isSourceErrorMsg(msg)) {
            if (rollbackManualSwitch(msg)) return
            if (fallbackToPreviousTarget(msg)) return
            cancelDetailTimeout()
            resetEngineState(keepChips = true)
            enterEmpty(msg)
            return
        }
        if (data?.pythonDetailTimedOut != true && retryDetailOnce("empty-detail")) return
        if (fallbackActive) {
            fallbackLoadingCandidate = false
            loadNextFallbackCandidate()
        } else {
            AppLog.i("echo-detail-empty key=$sourceKey id=$vodId name=$vodName")
            if (!rollbackManualSwitch()) enterEmpty()
        }
    }

    private fun fallbackToPreviousTarget(reason: String?): Boolean {
        val previous = navStack.pop() ?: return false
        applyTarget(previous)
        if (!reason.isNullOrEmpty()) _toastEvent.tryEmit(reason)
        return true
    }

    private val _episodeProgress = MutableStateFlow<Map<Int, Float>>(emptyMap())
    val episodeProgress = _episodeProgress.asStateFlow()
    private val _resumeMs = MutableStateFlow(0L)
    val resumeMs = _resumeMs.asStateFlow()
    private var episodeProgressJob: kotlinx.coroutines.Job? = null

    fun loadEpisodeProgress(info: VodInfo) {
        episodeProgressJob?.cancel()
        _episodeProgress.value = emptyMap()
        _resumeMs.value = 0L
        if (HistoryHelper.isIncognito()) return
        val imported = remoteResume?.takeIf { it.active(info) }?.item
        episodeProgressJob = viewModelScope.launch {
            var resume = 0L
            val values = withContext(Dispatchers.IO) {
                val entries = info.seriesMap?.get(info.playFlag).orEmpty()
                entries.mapIndexedNotNull { index, entry ->
                    if (index == info.playIndex && imported != null) {
                        resume = imported.positionMs
                        if (imported.durationMs <= 0) return@mapIndexedNotNull null
                        return@mapIndexedNotNull index to (resume.toFloat() / imported.durationMs).coerceIn(0f, 1f)
                    }
                    fun hashAt(i: Int) = com.github.avbox.osc.util.MD5.string2MD5(info.playerProgressKey(info.playFlag, i, entry.name))
                    var hash = hashAt(index)
                    var saved = AppGraph.cacheRepository.get(hash) as? Long
                    if (saved == null && info.reverseSort && entry.name != entries[entries.lastIndex - index].name) {
                        hash = hashAt(entries.lastIndex - index)
                        saved = AppGraph.cacheRepository.get(hash) as? Long
                    }
                    val position = saved ?: return@mapIndexedNotNull null
                    val duration = AppGraph.cacheRepository.get(hash + "_duration") as? Long
                    if (position <= 0 || (duration != null && duration > 0 && position >= duration)) return@mapIndexedNotNull null
                    if (index == info.playIndex) resume = position
                    if (duration == null || duration <= 0) null else index to (position.toFloat() / duration).coerceIn(0f, 1f)
                }.toMap()
            }
            _episodeProgress.value = values
            _resumeMs.value = resume
        }
    }

    fun refreshSourceChoices() {
        if (!_sourcesSearching.value) startSourceSearch()
    }

    private fun startSourceSearch() {
        if (sourceKey == PushUrlParser.PUSH_FALLBACK) return
        val title = searchTitle.ifEmpty { vodName.trim() }
        if (title.isEmpty() || SourceInteraction.isCommand(title) ||
            ApiConfig.get().getSource(sourceKey)?.manualOnly == true) return
        if (_sourcesSearching.value && searchTitle == title) return
        searchTitle = title
        searchToken = SEARCH_SEQ.incrementAndGet()
        val myToken = searchToken
        val tokenStr = "detail_$myToken"
        val checked = SearchSettingsState.currentSelection()
        val home = ApiConfig.get().homeSourceBean()
        val sources = ApiConfig.get().getSourceBeanList()
            .filter { it.canSearchInBackground() && it.key != sourceKey && (checked == null || it.key in checked) }
            .sortedBy { it.key != home.key }
        _sourcesSearching.value = sources.isNotEmpty()
        if (sources.isEmpty()) return
        searchJob = viewModelScope.launch {
            coroutineScope {
                sources.map { bean ->
                    async {
                        semaphore.withPermit {
                            val done = CompletableDeferred<Unit>()
                            pendingSearchDone.put(bean.key.orEmpty(), done)?.complete(Unit)
                            try {
                                withTimeoutOrNull(SOURCE_SEARCH_TIMEOUT_MS) {
                                    searchCaller.getSearch(bean.key, title, tokenStr)
                                    done.await()
                                }
                            } finally {
                                pendingSearchDone.remove(bean.key)
                            }
                        }
                    }
                }.awaitAll()
            }
            if (tokenStr == currentTokenStr()) {
                _sourcesSearching.value = false
                if (fallbackActive && fallbackAutoSwitch && !fallbackLoadingCandidate) loadNextFallbackCandidate()
            }
        }
    }

    private fun onSearchResult(data: AbsXml?) {
        val info = data ?: return
        if (info.searchToken != currentTokenStr()) return
        pendingSearchDone.remove(info.sourceKey)?.complete(Unit)
        val videos = info.movie?.videoList.orEmpty()
        val fresh = videos.filter {
            !it.isOperationCard && !it.id.isNullOrEmpty() && it.name?.trim() == searchTitle
                    && (it.year <= 0 || (vodInfo?.year ?: 0) <= 0 || it.year == vodInfo?.year)
                    && !usedSourceKeys.contains(it.sourceKey)
                    && it.sourceKey != sourceKey
        }.filter { candidateKeys.add(candidateKey(it)) }
        if (fresh.isNotEmpty()) {
            synchronized(fallbackCandidates) { fallbackCandidates.addAll(fresh) }
            publishSourceChips()
            if (fallbackActive && fallbackAutoSwitch && !fallbackLoadingCandidate) loadNextFallbackCandidate()
        }
    }

    private fun currentTokenStr(): String = "detail_$searchToken"

    private fun publishSourceChips() {
        val candidates = synchronized(fallbackCandidates) { fallbackCandidates.toList() }
        _sourceChips.value = candidates
            .filter { !usedSourceKeys.contains(it.sourceKey) && it.sourceKey != sourceKey }
            .map { video ->
                val key = video.sourceKey.orEmpty()
                SourceChip(key, ApiConfig.get().getSource(key)?.name ?: key)
            }
            .distinctBy { it.key }
    }

    fun candidateForKey(key: String): Movie.Video? =
        synchronized(fallbackCandidates) { fallbackCandidates.firstOrNull { it.sourceKey == key } }

    fun switchSource(video: Movie.Video) {
        cancelPendingPlaybackFallback()
        sourceHops = 0
        stopPlaybackForSwitch()
        captureFallbackEpisode()
        detailRetryTarget = null
        usedSourceKeys.add(video.sourceKey.orEmpty())
        vodName = video.name ?: vodName
        vodPicture = video.pic ?: vodPicture
        resetEngineState(keepChips = true)
        loadDetail(video.id.orEmpty(), video.sourceKey.orEmpty())
    }

    private fun stopPlaybackForSwitch() {
        val info = vodInfo ?: return
        if (switchSnapshot == null) {
            switchSnapshot = SwitchSnapshot(
                info,
                vodId,
                sourceKey,
                firstsourceKey,
                vodName,
                vodPicture,
                wasPlaying = _fullScreen.value,
            )
        }
        sendCommand(PlaybackCommand.StopForSourceSwitch(str(R.string.detail_switching_source)))
    }

    private fun rollbackManualSwitch(reason: String? = null): Boolean {
        val snapshot = switchSnapshot ?: return false
        if (snapshot.vodInfo.seriesMap?.get(snapshot.vodInfo.playFlag).isNullOrEmpty()) return false
        switchSnapshot = null
        nextDetailRequestToken()
        publishVodInfo(snapshot.vodInfo)
        vodId = snapshot.vodId
        sourceKey = snapshot.sourceKey
        firstsourceKey = snapshot.firstsourceKey
        vodName = snapshot.vodName
        vodPicture = snapshot.vodPicture
        resetEngineState(keepChips = true)
        _toastEvent.tryEmit(
            if (reason.isNullOrEmpty()) {
                str(R.string.detail_switch_failed)
            } else {
                str(R.string.detail_switch_failed_reason, reason)
            },
        )
        _pageState.value = PageState.Ready
        bumpRevision()
        applyPlaybackEntry(DetailPlaybackEntry.SwitchRollback, resumable = snapshot.wasPlaying)
        return true
    }

    private fun enterEmpty(msg: String? = null) {
        sendCommand(PlaybackCommand.ClearSourceSwitchTip)
        AppLog.i("echo-detail-empty-state msg=$msg key=$sourceKey id=$vodId")
        _pageState.value = PageState.Empty(msg)
    }

    private fun hasActivePlayer() = _fullScreen.value || _inlinePlayback.value || _audioCheck.value != null

    fun startFallbackAfterLinesExhausted(): Boolean {
        if (fallbackActive) return true
        if (!DetailPlaybackPolicy.canSwitchAfterFailure(sourceHops, hasActivePlayer())) return false
        if (!startFallbackIfNeeded(auto = true, fromLinesExhausted = true)) return false
        waitingForPlaybackFallback = true
        sendCommand(PlaybackCommand.SourceFallbackTip(str(R.string.detail_switching_source), failed = false))
        return true
    }

    private fun startFallbackIfNeeded(auto: Boolean, fromLinesExhausted: Boolean = false): Boolean {
        val currentSource = ApiConfig.get().getSource(sourceKey)
        if (currentSource != null && (currentSource.manualOnly || !currentSource.isChangeable())) return false
        if (fallbackActive) return true
        val title = (if (vodInfo?.name.isNullOrEmpty()) vodName else vodInfo?.name).orEmpty().trim()
        if (title.isEmpty() || SourceInteraction.isCommand(title)) return false
        if (fromLinesExhausted) {
            val current = vodInfo?.takeUnless { it.seriesMap.isNullOrEmpty() } ?: return false
            fallbackOrigin = SwitchSnapshot(current, vodId, sourceKey, firstsourceKey, vodName, vodPicture, true)
        }
        captureFallbackEpisode()
        searchTitle = title
        usedSourceKeys.add(sourceKey)
        fallbackActive = true
        fallbackAutoSwitch = auto
        triedKeys.add(candidateKey(sourceKey, vodId))
        loadNextFallbackCandidate()
        return fallbackActive
    }

    private fun loadNextFallbackCandidate() {
        if (fallbackOrigin != null && !DetailPlaybackPolicy.canSwitchAfterFailure(sourceHops, hasActivePlayer())) {
            finishFallbackWithoutResult()
            return
        }
        while (true) {
            val video = synchronized(fallbackCandidates) {
                val index = fallbackCandidates.indexOfFirst { isAutoSwitchable(it.sourceKey.orEmpty()) }
                if (index < 0) null else fallbackCandidates.removeAt(index)
            } ?: break
            val cKey = candidateKey(video)
            if (usedSourceKeys.contains(video.sourceKey) || !triedKeys.add(cKey)) continue
            if (fallbackOrigin != null) sourceHops++
            fallbackLoadingCandidate = true
            fallbackActive = true
            fallbackAutoSwitch = true
            usedSourceKeys.add(video.sourceKey.orEmpty())
            vodName = video.name ?: vodName
            vodPicture = video.pic ?: vodPicture
            publishSourceChips()
            scheduleDetailTimeout()
            loadDetailInternal(video.id.orEmpty(), video.sourceKey.orEmpty(), nextDetailRequestToken())
            return
        }
        publishSourceChips()
        if (!_sourcesSearching.value) finishFallbackWithoutResult()
    }

    private fun isAutoSwitchable(key: String): Boolean {
        if (key.isEmpty()) return false
        val source = ApiConfig.get().getSource(key) ?: return false
        return !source.manualOnly && source.isChangeable()
    }

    private fun loadDetailInternal(vid: String, key: String, requestToken: Int) {
        vodId = vid
        sourceKey = key
        firstsourceKey = key
        refreshCollectState(sourceKey, vodId)
        sourceViewModel.getDetail(sourceKey, vodId, true, requestToken)
    }

    private fun skipUnplayableCandidate() {
        fallbackLoadingCandidate = false
        cancelDetailTimeout()
        loadNextFallbackCandidate()
    }

    private fun cancelPendingPlaybackFallback() {
        val origin = fallbackOrigin ?: return
        nextDetailRequestToken()
        detailBuildToken++
        sourceViewModel.cancelDetail()
        vodId = origin.vodId
        sourceKey = origin.sourceKey
        firstsourceKey = origin.firstsourceKey
        vodName = origin.vodName
        vodPicture = origin.vodPicture
        refreshCollectState(sourceKey, vodId)
        resetEngineState(keepChips = true)
    }

    private fun finishFallbackWithoutResult() {
        if (fallbackOrigin != null) {
            // Synchronous exhaustion returns false to the controller, which has a more
            // specific terminal message (including HTTP status when available).
            val showFailure = waitingForPlaybackFallback && hasActivePlayer()
            cancelPendingPlaybackFallback()
            if (showFailure) {
                sendCommand(PlaybackCommand.SourceFallbackTip(str(R.string.player_error_play), failed = true))
            }
            return
        }
        resetEngineState(keepChips = true)
        if (rollbackManualSwitch()) return
        if (_pageState.value != PageState.Ready) {
            enterEmpty()
        }
    }

    private fun scheduleDetailTimeout() {
        if (detailTimeoutScheduled) return
        detailTimeoutScheduled = true
        detailTimeoutJob = viewModelScope.launch {
            delay(DETAIL_FALLBACK_DETAIL_TIMEOUT_MS)
            detailTimeoutScheduled = false
            if (fallbackLoadingCandidate) {
                fallbackLoadingCandidate = false
                sourceViewModel.cancelDetail()
                loadNextFallbackCandidate()
            }
        }
    }

    private fun cancelDetailTimeout() {
        detailTimeoutScheduled = false
        detailTimeoutJob?.cancel()
        detailTimeoutJob = null
        detailRetryJob?.cancel()
        detailRetryJob = null
    }

    private fun captureFallbackEpisode() {
        val info = vodInfo
        fallbackEpisode = null
        fallbackEpisodeIndex = -1
        if (info?.seriesMap == null || info.playFlag.isNullOrEmpty()) return
        val list = info.seriesMap?.get(info.playFlag) ?: return
        if (list.isEmpty()) return
        fallbackEpisodeIndex = info.playIndex.coerceIn(0, list.size - 1)
        fallbackEpisode = list[fallbackEpisodeIndex]
    }

    private fun restoredSelection(info: VodInfo): Pair<String?, Int> {
        val episode = fallbackEpisode
        if (episode == null || fallbackEpisodeIndex < 0 || info.seriesMap == null) {
            return info.playFlag to info.playIndex
        }
        val preferredFlag = info.playFlag
        val preferredList = info.seriesMap?.get(preferredFlag)
        var matched = EpisodeMatcher.matchingEpisodeIndex(episode, preferredList)
        if (matched >= 0) {
            return preferredFlag to matched
        }
        for (flag in info.seriesFlags.orEmpty()) {
            if (flag.name.isNullOrEmpty() || flag.name == preferredFlag) continue
            matched = EpisodeMatcher.matchingEpisodeIndex(episode, info.seriesMap?.get(flag.name))
            if (matched >= 0) {
                return flag.name to matched
            }
        }
        if (preferredList != null && preferredList.isNotEmpty()) {
            return preferredFlag to fallbackEpisodeIndex.coerceIn(0, preferredList.size - 1)
        }
        return preferredFlag to info.playIndex
    }

    private fun resetEngineState(keepChips: Boolean) {
        fallbackActive = false
        fallbackAutoSwitch = false
        fallbackOrigin = null
        waitingForPlaybackFallback = false
        fallbackLoadingCandidate = false
        detailTimeoutScheduled = false
        cancelDetailTimeout()
        triedKeys.clear()
        if (!keepChips) {
            synchronized(fallbackCandidates) { fallbackCandidates.clear() }
            candidateKeys.clear()
        }
        publishSourceChips()
    }

    fun destroyEngine() {
        cancelDetailTimeout()
        sourceViewModel.cancelDetail()
        searchCaller.cancelSearch()
        Thunder.cancelPendingParse()
    }

    private fun candidateKey(video: Movie.Video): String =
        (video.sourceKey ?: "") + "|" + (video.id ?: "")

    private fun candidateKey(key: String, id: String): String = "$key|$id"

    fun onEpisodeClick(position: Int, tablet: Boolean = false, fromMusicPage: Boolean = false) {
        val clickedAtMs = android.os.SystemClock.elapsedRealtime()
        val info = vodInfo ?: return
        val list = info.seriesMap?.get(info.playFlag) ?: return
        if (position < 0 || position >= list.size) return
        if (position != manualLineSwitchTargetIndex) manualLineSwitchPending = false
        // Selecting another track in the same artist catalogue has no movie rating to refresh.
        commitVodInfo(info.copy(playIndex = position), refreshRatings = !fromMusicPage)
        onPlayRequested(DetailPlaybackEntry.Episode, tablet, fromMusicPage, clickedAtMs)
    }

    fun onFlagClick(flagName: String) {
        val info = vodInfo ?: return
        if (info.playFlag == flagName) return
        cancelPendingPlaybackFallback()
        val oldList = info.seriesMap?.get(info.playFlag)
        val currentIndex = info.playIndex.coerceAtLeast(0)
        val currentSeries = oldList?.getOrNull(currentIndex)
        val newList = info.seriesMap?.get(flagName)
        val newIndex = if (newList != null && newList.isNotEmpty()) {
            EpisodeMatcher.sameEpisodeIndex(currentSeries, newList, currentIndex)
        } else {
            info.playIndex
        }
        manualLineSwitchPending = true
        manualLineSwitchTargetIndex = newIndex
        _qualityOptions.value = emptyList()
        _qualitySelected.value = 0
        commitVodInfo(info.copy(playFlag = flagName, playIndex = newIndex))
    }

    fun toggleReverse() {
        val info = vodInfo ?: return
        val list = info.seriesMap?.get(info.playFlag) ?: return
        if (list.size <= 1) return
        val reversed = java.util.LinkedHashMap<String?, MutableList<VodInfo.VodSeries>>()
        info.seriesMap?.forEach { (flag, entries) -> reversed[flag] = entries.asReversed().toMutableList() }
        commitVodInfo(info.copy(seriesMap = reversed, reverseSort = !info.reverseSort,
            playIndex = list.lastIndex - info.playIndex.coerceIn(list.indices)))
    }

    fun toggleCollect() {
        val info = vodInfo ?: return
        val key = sourceKey
        if (_collected.value) {
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    AppGraph.collectRepository.deleteVodCollect(key, info)
                } catch (th: Throwable) {
                    AppLog.e("DetailViewModel", "collect delete failed: " + th, th)
                }
            }
            _toastEvent.tryEmit(str(R.string.toast_removed_from_collect))
        } else {
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    AppGraph.collectRepository.insertVodCollect(key, info)
                } catch (th: Throwable) {
                    AppLog.e("DetailViewModel", "collect insert failed: " + th, th)
                }
            }
            _toastEvent.tryEmit(str(R.string.toast_added_to_collect))
        }
        _collected.value = !_collected.value
    }

    internal suspend fun suggestedUpdateDays(info: VodInfo) =
        com.github.avbox.osc.api.FollowSchedule.detect(info, info.name, info.sourceKey, info.id)

    fun saveFollow(days: Set<Int>, hour: Int) {
        val info = vodInfo ?: return
        val key = sourceKey
        val vid = vodId
        viewModelScope.launch(Dispatchers.IO) {
            try {
                AppGraph.followRepository.upsert(key, info, days, hour)
                val record = AppGraph.followRepository.find(key, vid)
                withContext(Dispatchers.Main) { _follow.value = record }
            } catch (th: Throwable) {
                AppLog.e("DetailViewModel", "follow save failed: " + th, th)
            }
        }
        _toastEvent.tryEmit(str(R.string.toast_follow_saved))
    }

    private fun updateQualityOptions(result: org.json.JSONObject?) {
        val options = ArrayList<String>()
        try {
            val value = result?.opt("url")
            val urls = when (value) {
                is org.json.JSONArray -> value
                is String -> org.json.JSONArray(value)
                else -> null
            }
            if (urls != null) {
                var i = 0
                while (i + 1 < urls.length()) {
                    options.add(urls.optString(i))
                    i += 2
                }
            }
        } catch (ignored: Throwable) {
            AppLog.d("DetailViewModel", "quality url list parse failed, keep empty options")
        }
        if (options == _qualityOptions.value) return
        _qualityOptions.value = options
        _qualitySelected.value = 0
    }

    fun switchQuality(position: Int) {
        sendCommand(PlaybackCommand.SelectQuality(position))
    }

    fun onQualitySelectionAccepted(position: Int) {
        _qualitySelected.value = position
    }

    private fun sendCommand(command: PlaybackCommand) {
        playbackCommandChannel.trySend(command)
    }

    private fun observeUiEvents() {
        viewModelScope.launch {
            UiEvents.changes.collect { change ->
                if (change is UiChange.PlaybackStarted) onPlaybackStarted()
            }
        }
    }

    private fun onPlaybackStarted() {
        val info = vodInfo ?: return
        val playing = PlaybackService.peek()?.controller()?.vod() ?: return
        if (playing.id != info.id || playing.sourceKey != info.sourceKey) return
        if (playing.playFlag != info.playFlag || playing.playIndex != info.playIndex) return
        val controller = PlaybackService.peek()?.controller() ?: return
        if (!controller.isSameStartedContent()) return
        sourceHops = 0
        AppLog.i("echo-history insert on playback-started key=" + sourceKey + "|" + vodId)
        insertVod()
    }

    fun syncEpisodeAfterMusicReturn() {
        val info = vodInfo ?: return
        val playing = PlaybackService.peek()?.controller()?.vod() ?: return
        if (playing.id != info.id) return
        if (playing.playFlag == info.playFlag && playing.playIndex == info.playIndex) return
        syncPlayingVodInfo(playing)
    }

    suspend fun isVideoCollected(video: Movie.Video): Boolean = withContext(Dispatchers.IO) {
        AppGraph.collectRepository.isVodCollect(video.sourceKey, video.id)
    }

    fun toggleVideoCollect(video: Movie.Video, toCollect: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            if (toCollect) {
                AppGraph.collectRepository.insertVodCollect(video.sourceKey, toVodInfo(video))
            } else {
                AppGraph.collectRepository.deleteVodCollect(video.sourceKey, toVodInfo(video))
            }
        }
    }

    private fun syncPlayingVodInfo(playing: VodInfo) {
        val info = vodInfo ?: return
        if (playing.id != info.id || playing.sourceKey != info.sourceKey) return
        val newFlag = playing.playFlag
        if (newFlag.isNullOrEmpty() || info.seriesMap?.containsKey(newFlag) != true) return
        val newList = info.seriesMap?.get(newFlag) ?: return
        if (newList.isEmpty()) return
        val playingList = playing.seriesMap?.get(newFlag)
        val playingSeries = playingList?.getOrNull(playing.playIndex)
        val newIndex = EpisodeMatcher.sameEpisodeIndex(playingSeries, newList, playing.playIndex)
        val cfg = playing.playerCfg ?: info.playerCfg
        commitVodInfo(
            info.copy(
                playFlag = newFlag,
                playIndex = newIndex,
                playerCfg = cfg,
                playNote = playNoteOf(info, newFlag, newIndex),
            ),
        )
        AppLog.i("echo-detail sync -> $newFlag/$newIndex")
    }

    private fun insertVod() {
        val info = vodInfo ?: return
        EpisodeTotals.putFromVod(info)
        HistoryWriter.write(firstsourceKey, info.copy(playNote = playNoteOf(info, info.playFlag, info.playIndex)))
    }

    private fun playNoteOf(info: VodInfo, flag: String?, index: Int): String {
        return try {
            info.seriesMap?.get(flag)?.get(index)?.name ?: ""
        } catch (_: Throwable) {
            ""
        }
    }

    fun preparePlaySession(): PlaybackSession? {
        val clickedAtMs = pendingPlayClickMs
        pendingPlayClickMs = -1L
        val info = vodInfo ?: return null
        val list = info.seriesMap?.get(info.playFlag) ?: return null
        if (list.isEmpty()) return null
        val preview = info.copy(
            playNote = playNoteOf(info, info.playFlag, info.playIndex),
            seriesFlags = copySeriesFlags(info.seriesFlags),
            seriesMap = copySeriesMap(info.seriesMap),
        )
        return PlaybackSession(preview, sourceKey, consumeManualLineSwitch(), remoteResume, clickedAtMs)
    }

    private fun copySeriesFlags(flags: ArrayList<VodInfo.VodSeriesFlag>?): ArrayList<VodInfo.VodSeriesFlag>? {
        if (flags == null) return null
        val copy = ArrayList<VodInfo.VodSeriesFlag>(flags.size)
        for (flag in flags) {
            copy.add(VodInfo.VodSeriesFlag(flag.name))
        }
        return copy
    }

    private fun copySeriesMap(
        map: LinkedHashMap<String?, MutableList<VodInfo.VodSeries>>?,
    ): LinkedHashMap<String?, MutableList<VodInfo.VodSeries>>? {
        if (map == null) return null
        val copy = LinkedHashMap<String?, MutableList<VodInfo.VodSeries>>()
        for ((flag, list) in map) {
            val items = ArrayList<VodInfo.VodSeries>(list.size)
            for (series in list) {
                items.add(VodInfo.VodSeries(series.name, series.url))
            }
            copy[flag] = items
        }
        return copy
    }

    override fun onCleared() {
        com.github.avbox.osc.sync.LanAuto.trigger()
        destroyEngine()
        super.onCleared()
    }

    companion object {
        private val SEARCH_SEQ = java.util.concurrent.atomic.AtomicInteger(0)

        private const val DETAIL_FALLBACK_DETAIL_TIMEOUT_MS = 6000L
        private const val DETAIL_RETRY_DELAY_MS = 700L
        private const val SOURCE_SEARCH_TIMEOUT_MS = 30_000L
        private const val SOURCE_SEARCH_CONCURRENCY = 6

        private const val SOURCE_EMPTY_MSG = "数据列表" // i18n: keep(源错误消息判据值,只比较不展示)

        internal fun isSourceErrorMsg(msg: String?): Boolean =
            !msg.isNullOrEmpty() && msg != SOURCE_EMPTY_MSG
    }
}
