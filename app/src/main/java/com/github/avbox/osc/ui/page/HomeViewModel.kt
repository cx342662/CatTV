package com.github.avbox.osc.ui.page

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.avbox.osc.R
import com.github.avbox.osc.api.AppBootstrap
import com.github.avbox.osc.api.ApiConfig
import com.github.avbox.osc.api.SortAdjuster
import com.github.avbox.osc.api.TmdbPoster
import com.github.avbox.osc.bean.AbsSortXml
import com.github.avbox.osc.bean.AbsXml
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.MovieSort
import com.github.avbox.osc.bean.SourceInteraction
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.bean.TmdbPosterCache
import com.github.avbox.osc.runtime.node.NodeScriptStore
import com.github.avbox.osc.sourcedata.SourceRuntimeState
import com.github.avbox.osc.sourcedata.SourceViewModel
import com.github.avbox.osc.boot.BootGuard
import com.github.avbox.osc.util.AppContextHolder
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.osc.util.HistoryHelper
import com.github.avbox.osc.util.HomeSettings
import com.github.avbox.osc.util.isMusicSite
import com.github.avbox.osc.util.resolveMusicSite
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.LanguageManager
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import com.github.avbox.osc.util.HomeShelf
import com.github.avbox.osc.util.HomeRow
import com.github.avbox.osc.util.homeShelves
import com.github.avbox.osc.util.ShelfPlacement
import com.github.avbox.osc.sourcedata.placeAnimeFilter
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import com.github.avbox.osc.api.TmdbCharts
import com.github.avbox.osc.bean.ChartFeed
import com.github.avbox.osc.sourcedata.doubanPage
import com.github.avbox.osc.util.TmdbImages
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import com.github.avbox.osc.data.AppGraph
import com.github.avbox.osc.ui.components.toVodInfo
import kotlinx.coroutines.withContext

internal fun homeWatchdogMillis(site: SourceBean?): Long =
    if (site?.isPythonSpider() == true) maxOf(20_000L, site.metadataTimeoutSeconds() * 1000L + 5_000L)
    else 20_000L

internal fun homeCategories(sorts: List<MovieSort.SortData>) =
    sorts.filter { it.id != "my0" }.distinctBy { it.id.orEmpty() }.map { category ->
        val id = category.id.orEmpty()
        val shelf = HomeShelf.ANIME.takeIf { id == com.github.avbox.osc.sourcedata.ANIME_ID }
        HomeRow("category:$id", id, category.name, shelf)
    }

internal const val HERO_DOUBAN = "@cattv:hero-douban"
internal const val HERO_TMDB = "@cattv:hero-tmdb"

internal fun recommendationHints(recs: List<Movie.Video>, categories: List<Movie.Video>): Map<Movie.Video, String> {
    if (recs.isEmpty() || categories.isEmpty()) return emptyMap()
    val byId = categories.filterNot { it.id.isNullOrBlank() }.groupBy { it.sourceKey to it.id }
    val byTitle = categories.groupBy { it.sourceKey to it.name?.trim() }
    return buildMap {
        recs.forEach { card ->
            val exact = byId[card.sourceKey to card.id].orEmpty()
            val candidates = exact.ifEmpty {
                if (card.name.isNullOrBlank()) emptyList() else
                    byTitle[card.sourceKey to card.name?.trim()].orEmpty().filter {
                        (it.year == 0 || card.year == 0 || it.year == card.year) &&
                            ((!card.note.isNullOrBlank() && card.note == it.note) ||
                                (card.year > 0 && card.year == it.year))
                    }
            }
            val type = candidates.mapNotNull { it.type?.takeIf(String::isNotBlank) }.distinct().singleOrNull()
            if (type != null && (card.type.isNullOrBlank() || exact.isNotEmpty())) put(card, type)
        }
    }
}

internal fun mergeHeroPicks(pages: List<List<Movie.Video>>): List<Movie.Video> =
    (0 until (pages.maxOfOrNull { it.size } ?: 0)).flatMap { index ->
        pages.mapNotNull { it.getOrNull(index) }
    }.filterNot { it.pic.isNullOrBlank() }.distinctBy { it.id }

class HomeViewModel : ViewModel(), TmdbPosterCache {
    private val heroCharts = TmdbCharts()

    internal suspend fun heroRecommendations(id: String, wide: Boolean, epoch: Int, refresh: Boolean): List<Movie.Video> =
        withContext(Dispatchers.IO) {
            when {
                id == HERO_TMDB && TmdbImages.isActive() ->
                    heroCharts.load(ChartFeed.WEEK, 1, epoch, refresh)?.page?.items.orEmpty().mapNotNull { row ->
                        val image = when {
                            (wide || row.poster.isEmpty()) && row.still.isNotEmpty() -> TmdbImages.backdropUrl(row.still)
                            row.poster.isNotEmpty() -> TmdbImages.imageUrl(row.poster, true)
                            else -> return@mapNotNull null
                        }
                        Movie.Video().apply {
                            this.id = "msearch:tmdb:" + row.type + ":" + row.id
                            name = row.name
                            year = row.year
                            pic = image
                        }
                    }
                id == HERO_DOUBAN -> {
                    val params = mapOf("start" to "0", "count" to "20", "sort" to "U", "tags" to "")
                    val pages = listOf("movie", "tv").map { type ->
                        async {
                            try {
                                doubanPage(type, params, 1, refresh).movie?.videoList.orEmpty()
                            } catch (cancel: kotlinx.coroutines.CancellationException) {
                                throw cancel
                            } catch (_: Exception) {
                                emptyList()
                            }
                        }
                    }.awaitAll()
                    mergeHeroPicks(pages)
                }
                else -> emptyList()
            }
        }

    val cardLayoutConfig = com.github.avbox.osc.util.HomeCardSettings.config
    fun cardLayout(section: String, config: String): Int = com.github.avbox.osc.util.homeCardLayout(config, currentSource.value?.key.orEmpty(), section)
    internal fun cardPresentation(section: String, config: String) = com.github.avbox.osc.util.cardPresentation(config, currentSource.value?.key.orEmpty(), section)
    fun applyCardLayout(section: String, layout: Int) = com.github.avbox.osc.util.HomeCardSettings.apply(currentSource.value?.key.orEmpty(), section, layout)
    val cardPlayedPercents = com.github.avbox.osc.data.PlaybackProgress.percents
    fun cardPlayedPercent(video: Movie.Video, percents: Map<String, Int>): Int? =
        if (HistoryHelper.isIncognito()) null else percents[com.github.avbox.osc.data.PlaybackProgress.key(video.sourceKey, video.id)]


    private val brandLimit=kotlinx.coroutines.sync.Semaphore(2)
    private val brandHits=android.util.LruCache<String,Movie.Video>(100)
    internal suspend fun brandMatch(f:Film):Movie.Video? {
        val cacheKey=sources.value.joinToString { it.key.orEmpty()+it.api.orEmpty()+it.ext.orEmpty() } + "/" + f.type + f.id
        brandHits.get(cacheKey)?.let{return it}
        brandLimit.acquire()
        try {
            brandHits.get(cacheKey)?.let{return it}
            return findBrandFilm(f)?.also{brandHits.put(cacheKey,it)}
        } finally {brandLimit.release()}
    }

    private suspend fun findBrandFilm(f:Film):Movie.Video? {
        val candidates=ApiConfig.get().getSourceBeanList().filter(com.github.avbox.osc.sourcedata.SourceHelper::isDoubanSource)
        for (source in candidates) {
            val key=source.key ?: continue
            for(title in listOf(f.title,f.original).filter{it.isNotBlank()}.distinct()){
                try {
                    val hit=BrandStore.match(f,recViewModel.lookupSearch(key,title)) ?: continue
                    if (hit.isOperationCard) continue
                    val full=recViewModel.lookupDetail(key,hit.id ?: continue) ?: hit
                    if(full.year>0 && full.year!=f.year)continue
                    full.sourceKey=key
                    full.name=full.name?:hit.name
                    full.pic=full.pic?:hit.pic
                    full.doubanScore=full.doubanScore?:hit.doubanScore
                    full.doubanId=full.doubanId?:hit.doubanId
                    return full
                }catch(e:kotlinx.coroutines.CancellationException){throw e}catch(_:Exception){}
            }
        }
        return null
    }

    fun heroOverview(video: Movie.Video): String =
        TmdbPoster.cachedDetail(video.name, video.year, video.en)?.overview.orEmpty().replace('\n', ' ').trim()

    suspend fun heroArtwork(video: Movie.Video, wide: Boolean = false): String = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val cached = TmdbPoster.cachedDetail(video.name, video.year, video.en)
        cached?.let { item ->
            val saved = KV.get("custom_hero_" + item.mediaType + "_" + item.tmdbId + "_" + wide, "")
            if (saved.isNotBlank()) return@withContext saved
        }
        if (wide) {
            val backdrops = TmdbPoster.cachedBackdrops(video.name, video.year, video.en)
                ?: TmdbPoster.resolveBackdrops(video.name, video.year, video.en)
            backdrops.firstOrNull { it.isNotBlank() }?.let { return@withContext it }
        } else {
            val posters = TmdbPoster.cachedImages(video.name, video.year, video.en)
                ?: TmdbPoster.resolveImages(video.name, video.year, video.en)
            posters.firstOrNull { it.isNotBlank() }?.let { return@withContext it }
        }
        val detail = cached
            ?: TmdbPoster.resolveDetail(video.name, video.year, video.en)
            ?: return@withContext ""
        val choices = TmdbPoster.posterChoices(detail.mediaType ?: return@withContext "", detail.tmdbId, null)
        choices.firstOrNull { it.backdrop == wide && it.language == null }?.path
            ?: choices.firstOrNull { it.backdrop == wide }?.path
            ?: choices.firstOrNull { it.language == null }?.path.orEmpty()
    }

    suspend fun heroLogo(video: Movie.Video): String = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        TmdbPoster.resolveLogo(video.name, video.year, video.en)
    }

    suspend fun heroRatings(video: Movie.Video, onRatings: (Map<String, Double>, com.github.avbox.osc.bean.TmdbDetail) -> Unit) {
        val source = ApiConfig.get().getSource(video.sourceKey)
        val isDouban = com.github.avbox.osc.sourcedata.SourceHelper.isDoubanSource(source)
        com.github.avbox.osc.api.DoubanRatings.rememberScore(video.name, video.year,
            com.github.avbox.osc.api.DoubanRatings.sourceScore(video, isDouban))
        val detail = TmdbPoster.cachedDetail(video.name, video.year, video.en)
            ?: TmdbPoster.resolveDetail(video.name, video.year, video.en)
            ?: return
        val tmdb = detail.rating.takeIf { it > 0 && it <= 10 }?.let { mapOf("tmdb" to it) }.orEmpty()
        onRatings(tmdb, detail)
        val key = KV.get(KVKeys.MDBLIST_API_KEY, "")
        val external = com.github.avbox.osc.api.MdbListRatings.ratings(detail.tmdbId, detail.mediaType, key)
        onRatings(external.orEmpty() + tmdb, detail)
    }

    fun rememberCardDouban(video: Movie.Video) {
        val source = ApiConfig.get().getSource(video.sourceKey)
        val score = com.github.avbox.osc.api.DoubanRatings.sourceScore(video,
            com.github.avbox.osc.sourcedata.SourceHelper.isDoubanSource(source))
        if (score != null) {
            video.doubanScore = score
            com.github.avbox.osc.api.DoubanRatings.rememberScore(video.name, video.year, score)
        }
    }

    private fun skipPanelPrefetch(video: Movie.Video): Boolean =
        video.isOperationCard || currentSource.value?.manualOnly == true ||
            ApiConfig.get().getSource(video.sourceKey)?.manualOnly == true

    suspend fun heroDoubanRating(video: Movie.Video): Double? {
        if (skipPanelPrefetch(video)) return null
        val ratings = com.github.avbox.osc.api.DoubanRatings
        val title = video.name.orEmpty().trim()
        val found = ratings.sourceScore(video, ApiConfig.get().getSource(video.sourceKey)?.let {
            com.github.avbox.osc.sourcedata.SourceHelper.isDoubanSource(it)
        } == true) ?: ratings.rememberedScore(title, video.year)
            ?: ratings.parseBinding(video.doubanId.orEmpty())?.let { ratings.score(it) }
            ?: title.takeIf { it.isNotBlank() }?.let {
                com.github.avbox.osc.api.DoubanPublicRatings().lookup(
                    com.github.avbox.osc.api.DoubanRatingQuery(it, video.year, video.sourceKey, video.id,
                        video.doubanId, null, null, false, video.en))
            } ?: resolveHeroDoubanRating(video)
        val score = ratings.rememberScore(video.name, video.year, found)
        if (score != null) video.doubanScore = score
        return score
    }

    private suspend fun resolveHeroDoubanRating(video: Movie.Video): Double? {
        val ratings = com.github.avbox.osc.api.DoubanRatings
        val source = ApiConfig.get().getSource(video.sourceKey)
        val isDouban = com.github.avbox.osc.sourcedata.SourceHelper.isDoubanSource(source)
        ratings.sourceScore(video, isDouban)?.let { return it }
        val id = video.id
        val subject = ratings.parseBinding(video.doubanId.orEmpty())
            ?: ratings.parseBinding(id.orEmpty()).takeIf { isDouban || id.orEmpty().startsWith("https://movie.douban.com/") }
        if (subject != null) return ratings.score(subject)
        if (id.orEmpty().startsWith("f:") || id.orEmpty().startsWith("h:")) return null
        val key = video.sourceKey ?: return null
        if (source == null || id.isNullOrBlank() || skipPanelPrefetch(video)) return null
        // A plugin detail ID may be an account command. Never execute it just to fill a rating.
        if (source.type == 3 || currentSource.value?.key != key) return null
        val result = kotlinx.coroutines.withTimeoutOrNull(6500) {
            recViewModel.lookupDetail(key, id)
        } ?: return null
        return ratings.sourceScore(result, isDouban)
            ?: ratings.parseBinding(result.doubanId.orEmpty())?.let { ratings.score(it) }
    }

    override fun tmdbCachedRating(name: String?, year: Int, altName: String?): Double? =
        TmdbPoster.cachedDetail(name, year, altName)?.rating

    override fun tmdbCachedPoster(name: String?, year: Int, altName: String?): String? =
        TmdbPoster.cachedPoster(name, year, altName)

    private fun str(resId: Int, vararg args: Any): String {
        val context = AppContextHolder.context() ?: return ""
        return LanguageManager.localized(context).getString(resId, *args)
    }

    sealed interface PartitionState {
        data object Idle : PartitionState
        data object Loading : PartitionState
        data object Empty : PartitionState
        data object Ready : PartitionState
        data object Error : PartitionState
    }

    data class Partition(
        val sort: MovieSort.SortData,
        val state: PartitionState,
        val videos: List<Movie.Video>,
        val nextPage: Int,
        val maxPage: Int,
    ) {
        companion object {
            const val FIRST_PAGE = 1
        }

        val hasMore: Boolean get() = !(maxPage > 0 && nextPage > maxPage)
    }

    data class Rec(val state: PartitionState, val videos: List<Movie.Video>)


    private val _currentSource = MutableStateFlow<SourceBean?>(null)
    private val manualHome: Boolean get() = _currentSource.value?.manualOnly == true
    private val _musicHome = MutableStateFlow(false)
    val musicHome = _musicHome.asStateFlow()
    private val includeHomeCards: Boolean get() = manualHome || _musicHome.value ||
        HomeSettings.layout == HomeSettings.HomeLayout.Horizontal
    private var requestedHomeCards = false
    val currentSource = _currentSource.asStateFlow()
    private val _sources = MutableStateFlow<List<SourceBean>>(emptyList())
    val sources = _sources.asStateFlow()
    private val _subscriptionIcon = MutableStateFlow("")
    val subscriptionIcon = _subscriptionIcon.asStateFlow()
    private val _subscribeItems = MutableStateFlow<List<SubscribeSource>>(emptyList())
    val subscribeItems = _subscribeItems.asStateFlow()
    private val _activeSubscribeIndex = MutableStateFlow(-1)
    val activeSubscribeIndex = _activeSubscribeIndex.asStateFlow()
    private val _allSorts = MutableStateFlow<List<MovieSort.SortData>>(emptyList())
    val allSorts = _allSorts.asStateFlow()
    private val _sorts = MutableStateFlow<List<MovieSort.SortData>>(emptyList())
    val sorts = _sorts.asStateFlow()
    private val _rec = MutableStateFlow(Rec(PartitionState.Loading, emptyList()))
    val rec = _rec.asStateFlow()
    private val _partitions = MutableStateFlow<List<Partition>>(emptyList())
    val partitions = _partitions.asStateFlow()

    private val _pageLoading = MutableStateFlow(true)
    val pageLoading = _pageLoading.asStateFlow()
    private val sortsLoaded = MutableStateFlow(false)
    private val bootReady = MutableStateFlow(false)
    private val _pageErrorEvents = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val pageErrorEvents: SharedFlow<String> = _pageErrorEvents.asSharedFlow()

    private val _sortLoadFailed = MutableStateFlow(false)
    val sortLoadFailed = _sortLoadFailed.asStateFlow()
    private var sortRetried = false
    private val listRetried = HashSet<String>()

    private val scope = viewModelScope
    private val sortViewModel = SourceViewModel()
    private val actionViewModel = SourceViewModel()
    private val recViewModel = SourceViewModel()
    private val loaders = HashMap<String, PartitionLoader>()
    private val loadSemaphore = Semaphore(2)
    private val animeSemaphore = Semaphore(1)
    private var loadGeneration = 0
    private var loadingSourceKey: String? = null
    private var configReloading = false
    private var watchdogJob: Job? = null

    private val _activeSortId = MutableStateFlow<String?>(null)
    val activeSortId: StateFlow<String?> = _activeSortId.asStateFlow()

    private val _dramaOpen = MutableStateFlow(false)
    val dramaOpen = _dramaOpen.asStateFlow()
    fun showDrama(open: Boolean) { _dramaOpen.value = open }

    var defaultLiveLaunched = false
        private set

    var lastBackTime = 0L
        private set

    fun markDefaultLiveLaunched() {
        defaultLiveLaunched = true
    }

    fun onBackPressedOnce(): Boolean {
        val now = System.currentTimeMillis()
        if (now - lastBackTime < 2000) return true
        lastBackTime = now
        return false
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

    private val _actionMessages = MutableSharedFlow<String>(
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val actionMessages: SharedFlow<String> = _actionMessages.asSharedFlow()

    init {
        scope.launch {
            cardLayoutConfig.map { homeShelves(it).getValue(HomeShelf.ANIME) }.distinctUntilChanged()
                .collect { updateAnimePlacement(it) }
        }
        scope.launch { sortViewModel.sortResult.flow.collect { onSortResult(it) } }
        scope.launch { recViewModel.sortResult.flow.collect { onRecResult(it) } }
        scope.launch {
            actionViewModel.actionResult.flow.collect { json ->
                val msg = json?.optString("msg").orEmpty()
                if (msg.isNotEmpty()) _actionMessages.tryEmit(msg)
            }
        }
        scope.launch {
            AppBootstrap.subscriptionCid.drop(1).collect {
                configReloading = AppBootstrap.state.value !is AppBootstrap.Boot.Ready
                SourceRuntimeState.clearRuntimeCache()
            }
        }
        _sources.value = homeSites()
        _currentSource.value = ApiConfig.get().homeSourceBean()
        _musicHome.value = isMusicSite(_currentSource.value)
        refreshSubscribes()
        scope.launch {
            AppBootstrap.state.collect {
                bootReady.value = it is AppBootstrap.Boot.Ready
                if (it is AppBootstrap.Boot.Ready) {
                    configReloading = false
                    val config = ApiConfig.get()
                    // A new screen can reuse the same process after a previously opened login panel.
                    if (loadGeneration == 0 && config.homeSourceBean().manualOnly) config.restoreAutomaticHome()
                    val home = config.homeSourceBean()
                    if (it.background && !_sortLoadFailed.value && sameHomeSource(_currentSource.value, home) && loadGeneration > 0) {
                        _sources.value = homeSites()
                        home.resolvedMusicSite = _currentSource.value?.resolvedMusicSite
                        _currentSource.value = home
                        _musicHome.value = isMusicSite(home)
                        refreshSubscribes()
                    } else {
                        loadHome()
                    }
                }
            }
        }
        scope.launch {
            combine(bootReady, rec, sortsLoaded, musicHome, partitions) { ready, r, loaded, music, sections ->
                ready && loaded && (r.state != PartitionState.Loading || (music && sections.isNotEmpty()))
            }.collect { ready ->
                if (ready && _pageLoading.value) {
                    _pageLoading.value = false
                }
            }
        }
    }

    override fun onCleared() {
        val staleLoaders = ArrayList(loaders.values)
        loaders.clear()
        staleLoaders.forEach { it.release() }
    }

    fun reload() {
        AppLog.i("echo--sort-reload")
        SourceRuntimeState.clearRuntimeCache()
        loadHome()
    }

    val siteRevision = androidx.compose.runtime.mutableIntStateOf(0)

    fun editSite(site: SourceBean, label: String?): Boolean {
        if (!ApiConfig.get().editSite(site, label)) return false
        site.resolvedMusicSite = null
        siteRevision.intValue++
        com.github.avbox.osc.api.SearchSourcesState.refresh()
        if (manualHome && ApiConfig.get().homeSourceBean() === _currentSource.value) {
            _sources.value = homeSites()
        } else loadHome()
        return true
    }

    internal fun switchLibrary(account: com.github.avbox.osc.util.LibraryAccount, root: List<com.github.avbox.osc.util.LibraryItem>) {
        switchSource(com.github.avbox.osc.util.LibrarySources.register(account,root))
    }

    internal fun forgetLibrary(account: com.github.avbox.osc.util.LibraryAccount) {
        val registry = com.github.avbox.osc.util.LibrarySources
        registry.remove(account)
        val config = ApiConfig.get()
        if (config.homeSourceBean().key == registry.key(account)) {
            config.disconnectLibrary(registry.key(account))
            val normal = com.github.avbox.osc.api.automaticHome(config.switchSourceBeanList(), null)
            if (normal != null) switchSource(normal) else {
                _currentSource.value = config.homeSourceBean()
                loadHome()
            }
        }
    }

    fun switchSource(bean: SourceBean) {
        AppLog.i("echo--sort-switch: key=${bean.key}")
        ApiConfig.get().setSourceBean(bean)
        _currentSource.value = bean
        loadHome()
    }

    fun filterResourceSites(sites: List<SourceBean>, query: String): List<SourceBean> =
        com.github.avbox.osc.net.SiteSearch.filter(sites, query)

    internal suspend fun subscriptionKinds(items: List<SubscribeSource>, active: SubscribeSource?, sites: List<SourceBean>) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val dir = com.github.avbox.osc.base.App.getInstance()?.filesDir
            items.associateWith { item ->
                if (NodeScriptStore.isChecksumUrl(item.url)) {
                    return@associateWith SubscriptionKind.CAT
                }
                val body = runCatching {
                    val key = com.github.avbox.osc.util.MD5.encode(item.url)
                    if (dir == null || key.isNullOrBlank()) "" else java.io.File(dir, key)
                        .takeIf { it.isFile && it.length() in 1L..4_194_304L }?.readText().orEmpty()
                }.getOrDefault("")
                subscriptionKind(item.url, body, if (item == active) sites.map { it.api.orEmpty() } else emptyList())
            }
        }

    fun isCatSubscription(sites: List<SourceBean>): Boolean =
        sites.any { it.api?.startsWith("cattv-node://") == true }

    fun isSubscribeDisabled(item: SubscribeSource): Boolean = BootGuard.isDisabledSource(item.url)

    fun switchSubscribe(item: SubscribeSource) {
        AppBootstrap.switchVodSubscription(item.url)
    }

    private val siteSlots = kotlinx.coroutines.sync.Semaphore(3)
    private val pingClient by lazy {
        okhttp3.OkHttpClient.Builder().callTimeout(6, java.util.concurrent.TimeUnit.SECONDS)
            .followRedirects(false).build()
    }

    internal suspend fun siteLatency(url: String): String = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        siteSlots.acquire()
        try {
            val start = System.nanoTime()
            val request = com.github.avbox.osc.net.sourceRequest(url).newBuilder().head().build()
            pingClient.newCall(request).execute().close()
            "${((System.nanoTime() - start) / 1_000_000).coerceAtLeast(1)} ms"
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: java.net.SocketTimeoutException) {
            "超时"
        } catch (_: Exception) {
            "未测通"
        } finally {
            siteSlots.release()
        }
    }

    fun refreshSubscribes() {
        val items = vodSubscribes()
        val active = KV.get(KVKeys.API_URL, "")
        _subscriptionIcon.value = ApiConfig.get().getConfigLogo()
        _subscribeItems.value = items
        _activeSubscribeIndex.value = items.indexOfFirst {
            it.url == active || HistoryHelper.isApiLineSourceOf(it.url, active)
        }
    }

    private fun homeSites(): List<SourceBean> {
        val config = ApiConfig.get()
        val active = config.homeSourceBean()
        return config.switchSourceBeanList().ifEmpty {
            if (com.github.avbox.osc.util.LibrarySources.privateKey(active.key)) listOf(active) else emptyList()
        }
    }

    fun loadHome() {
        _sources.value = homeSites()
        refreshSubscribes()
        val home = ApiConfig.get().homeSourceBean()
        loadingSourceKey = if (home.key.isNullOrEmpty()) null else home.key
        AppLog.i("echo--sort-loadHome: key=${loadingSourceKey} name=${home.name} srcCount=${_sources.value.size}")
        home.resolvedMusicSite = null
        _currentSource.value = home
        _musicHome.value = isMusicSite(home)
        _pageLoading.value = true
        sortsLoaded.value = false
        _sortLoadFailed.value = false
        sortRetried = false
        listRetried.clear()
        _rec.value = Rec(PartitionState.Loading, emptyList())
        _partitions.value = emptyList()
        _sorts.value = emptyList()
        _allSorts.value = emptyList()
        val staleLoaders = ArrayList(loaders.values)
        loaders.clear()
        staleLoaders.forEach { it.release() }
        loadGeneration++
        requestHomeSort()
    }

    private fun requestHomeSort() {
        armWatchdog(homeWatchdogMillis(_currentSource.value))
        requestedHomeCards = includeHomeCards
        sortViewModel.getSort(loadingSourceKey, requestedHomeCards)
    }

    private fun onHomeLoadTimeout() {
        val recLoading = _rec.value.state == PartitionState.Loading
        val partitionLoading = _partitions.value.any { it.state == PartitionState.Loading }
        if (!recLoading && !partitionLoading) return
        if (recLoading) {
            _rec.value = Rec(PartitionState.Error, emptyList())
        }
        if (partitionLoading) {
            _partitions.value = _partitions.value.map { p ->
                if (p.state == PartitionState.Loading) p.copy(state = PartitionState.Error) else p
            }
        }
        _pageErrorEvents.tryEmit(
            if (recLoading) str(R.string.home_load_failed)
            else str(R.string.home_load_partial_timeout)
        )
        _pageLoading.value = false
    }

    fun retryPartition(partition: Partition) {
        if (partition.state != PartitionState.Error) return
        listRetried.remove(partition.sort.id)
        _partitions.value = _partitions.value.map {
            if (it.sort.id == partition.sort.id) it.copy(state = PartitionState.Loading) else it
        }
        requestPartition(partition, Partition.FIRST_PAGE)
    }

    fun parseNames() = ApiConfig.get().parseBeanList.map { it.name.orEmpty() }
    fun defaultParseName() = ApiConfig.get().defaultParseBean?.name.orEmpty()
    fun chooseParse(name: String) {
        val api = ApiConfig.get()
        api.parseBeanList.firstOrNull { it.name == name }?.let { api.setDefaultParse(it) }
    }

    fun reloadSubscription() = AppBootstrap.onApiUrlChanged()

    fun retrySort() {
        val key = loadingSourceKey ?: return
        AppLog.i("echo--sort-manual-retry: key=$key")
        _sortLoadFailed.value = false
        sortRetried = true
        _rec.value = Rec(PartitionState.Loading, emptyList())
        sortsLoaded.value = false
        _pageLoading.value = true
        requestHomeSort()
    }

    fun ensureLoaded(sortId: String) {
        _activeSortId.value = sortId
        ensureHeroLoaded(sortId)
    }

    fun ensureHeroLoaded(sortId: String) {
        if (manualHome) return
        val current = _partitions.value.firstOrNull { it.sort.id == sortId } ?: return
        if (current.state != PartitionState.Idle) return
        _partitions.value = _partitions.value.map {
            if (it.sort.id == sortId) it.copy(state = PartitionState.Loading) else it
        }
        requestPartition(current, Partition.FIRST_PAGE)
    }

    fun onLayoutChanged() {
        if (manualHome || _musicHome.value || HomeSettings.layout != HomeSettings.HomeLayout.Horizontal) return
        val idle = _partitions.value.filter { it.state == PartitionState.Idle }
        if (idle.isNotEmpty()) {
            _partitions.value = _partitions.value.map {
                if (it.state == PartitionState.Idle) it.copy(state = PartitionState.Loading) else it
            }
            idle.forEach { p -> requestPartition(p, Partition.FIRST_PAGE) }
        }
        val key = loadingSourceKey
        val hasRecSort = _allSorts.value.any { it.id == "my0" }
        if (key != null && hasRecSort && _rec.value.videos.isEmpty() &&
            _rec.value.state != PartitionState.Loading
        ) {
            _rec.value = Rec(PartitionState.Loading, emptyList())
            recViewModel.getSort(key, true)
        }
    }

    private fun visibleSorts(placement: ShelfPlacement) = placeAnimeFilter(
        _allSorts.value.filter { it.id != "my0" }.distinctBy { it.id.orEmpty() }, placement,
    )

    private fun updateAnimePlacement(placement: ShelfPlacement) {
        if (manualHome || _musicHome.value) return
        val original = _partitions.value
        if (original.isEmpty()) return
        val visible = visibleSorts(placement)
        if (visible == _sorts.value) return
        val existing = original.associateBy { it.sort.id }
        _sorts.value = visible
        _partitions.value = visible.map { sort ->
            existing[sort.id] ?: Partition(sort, PartitionState.Idle, emptyList(), Partition.FIRST_PAGE, 0)
        }
        if (visible.none { it.id == _activeSortId.value }) {
            _activeSortId.value = visible.firstOrNull()?.id
            _activeSortId.value?.let(::ensureHeroLoaded)
        }
        if (placement.visible) ensureHeroLoaded(com.github.avbox.osc.sourcedata.ANIME_ID)
    }

    private fun onSortResult(absXml: AbsSortXml?) {
        val key = loadingSourceKey
        if (key == null) {
            AppLog.i("echo--sort-null-key: srcName=${_currentSource.value?.name} srcCount=${_sources.value.size} absXml=${absXml != null} reloading=$configReloading")
            if (configReloading) return
            _rec.value = Rec(PartitionState.Empty, emptyList())
            _partitions.value = emptyList()
            _sorts.value = emptyList()
            _allSorts.value = emptyList()
            sortsLoaded.value = true
            return
        }
        if (absXml?.sourceKey != null && absXml.sourceKey != key) {
            AppLog.i("echo--sort-stale-drop: key=$key absKey=${absXml.sourceKey}")
            return
        }

        if (absXml != null && absXml.loadFailed) {
            // Native Python I/O can outlive the cancelled Future. Do not launch a duplicate.
            val pythonTimeout = absXml.loadTimedOut && _currentSource.value?.isPythonSpider() == true
            if (!manualHome && !sortRetried && !pythonTimeout) {
                sortRetried = true
                AppLog.i("echo--sort-retry: src=$key")
                requestHomeSort()
                return
            }
            AppLog.i("echo--sort-failed: src=$key")
            _sortLoadFailed.value = true
            _rec.value = Rec(PartitionState.Empty, emptyList())
            _partitions.value = emptyList()
            _sorts.value = emptyList()
            _allSorts.value = emptyList()
            sortsLoaded.value = true
            return
        }

        AppLog.i("echo--sort-result: src=$key hasClasses=${absXml?.classes?.sortList != null} sortSize=${absXml?.classes?.sortList?.size}")
        val sortList = absXml?.classes?.sortList
        val music = _currentSource.value?.resolveMusicSite(sortList.orEmpty().mapNotNull { it.name }) == true
        _musicHome.value = music
        val sourceSorts = if (sortList != null) {
            SortAdjuster.adjustSort(key, sortList, true)
        } else {
            SortAdjuster.adjustSort(key, ArrayList(), true)
        }
        val adjusted = if (manualHome || music) sourceSorts else com.github.avbox.osc.sourcedata.animeSorts(sourceSorts)
        _allSorts.value = adjusted

        val recSort = adjusted.firstOrNull { it.id == "my0" }
        if (music && !requestedHomeCards && absXml?.videoList.isNullOrEmpty()) {
            // A previously unlabelled site may first be recognised by the grid's category-only request.
            _rec.value = Rec(PartitionState.Loading, emptyList())
            recViewModel.getSort(key, true)
        } else if (recSort != null) {
            loadRec(absXml)
        } else {
            _rec.value = Rec(PartitionState.Empty, emptyList())
        }

        val visible = visibleSorts(homeShelves(cardLayoutConfig.value).getValue(HomeShelf.ANIME))
        if (visible.isEmpty() && absXml != null && absXml.videoList.isNullOrEmpty()) {
            if (!manualHome && !sortRetried) {
                sortRetried = true
                AppLog.i("echo--sort-empty-retry: src=$key sortSize=${absXml.classes?.sortList?.size}")
                val gen = loadGeneration
                scope.launch {
                    delay(2000)
                    if (loadingSourceKey == key && loadGeneration == gen) {
                        requestHomeSort()
                    }
                }
                return
            }
            AppLog.i("echo--sort-empty-final: src=$key sortSize=${absXml.classes?.sortList?.size}")
            _sortLoadFailed.value = true
            _rec.value = Rec(PartitionState.Empty, emptyList())
            _partitions.value = emptyList()
            _sorts.value = emptyList()
            _allSorts.value = emptyList()
            sortsLoaded.value = true
            return
        }
        CardPreviewCatalog.record(key, adjusted.filter { it.id != "my0" }.distinctBy { it.id.orEmpty() })
        _sorts.value = visible
        val vertical = HomeSettings.layout == HomeSettings.HomeLayout.Vertical
        val active = _activeSortId.value?.takeIf { id -> visible.any { it.id == id } } ?: visible.firstOrNull()?.id
        _activeSortId.value = active
        val newPartitions = visible.map { sort ->
            val waitForTap = when {
                manualHome -> !SourceInteraction.canListMenu(_currentSource.value, sort)
                music -> true
                else -> vertical && sort.id != active && sort.id != com.github.avbox.osc.sourcedata.ANIME_ID
            }
            if (waitForTap) {
                Partition(sort, PartitionState.Idle, emptyList(), Partition.FIRST_PAGE, 0)
            } else {
                Partition(sort, PartitionState.Loading, emptyList(), Partition.FIRST_PAGE, 0)
            }
        }
        _partitions.value = newPartitions
        AppLog.i("echo--sort-partitions: n=${newPartitions.size}")
        sortsLoaded.value = true
        newPartitions
            .filter { it.state == PartitionState.Loading }
            .forEach { p -> requestPartition(p, Partition.FIRST_PAGE) }
    }

    private fun loadRec(absXml: AbsSortXml?) {
        val videos = absXml?.videoList ?: emptyList()
        videos.forEach { if (it.sourceKey.isNullOrBlank()) it.sourceKey = loadingSourceKey }
        _rec.value = if (videos.isEmpty()) Rec(PartitionState.Empty, videos) else Rec(PartitionState.Ready, videos)
    }

    private fun onRecResult(absXml: AbsSortXml?) {
        val key = loadingSourceKey ?: return
        if (absXml?.sourceKey != null && absXml.sourceKey != key) return
        loadRec(absXml)
    }

    private class LoaderResult(val stale: Boolean, val absXml: AbsXml?)

    private fun armWatchdog(timeoutMillis: Long = 20_000L) {
        watchdogJob?.cancel()
        watchdogJob = scope.launch {
            delay(timeoutMillis)
            onHomeLoadTimeout()
        }
    }

    private fun requestPartition(current: Partition, page: Int) {
        val generation = loadGeneration
        val sourceKey = loadingSourceKey
        val loader = loaders.getOrPut(current.sort.id.orEmpty()) { PartitionLoader(sourceKey, current.sort) }
        scope.launch {
            val queue = if (current.sort.id == com.github.avbox.osc.sourcedata.ANIME_ID) animeSemaphore else loadSemaphore
            queue.withPermit {
                if (generation != loadGeneration || loader.released || loader.sourceKey != loadingSourceKey) return@withPermit
                armWatchdog()
                val result = suspendCancellableCoroutine<LoaderResult> { cont ->
                    loader.request(page) { r -> if (cont.isActive) cont.resume(r) }
                }
                if (!result.stale) {
                    applyPartitionResult(current.sort.id.orEmpty(), page, result.absXml)
                }
            }
        }
    }

    private fun applyPartitionResult(sortId: String, page: Int, absXml: AbsXml?) {
        if (absXml == null && page == Partition.FIRST_PAGE) {
            if (!manualHome && listRetried.add(sortId)) {
                AppLog.i("echo--list-retry: sort=$sortId pg=$page")
                val current = _partitions.value.firstOrNull { it.sort.id == sortId } ?: return
                requestPartition(current, Partition.FIRST_PAGE)
            } else {
                AppLog.i("echo--list-failed: sort=$sortId pg=$page")
                _partitions.value = _partitions.value.map { p ->
                    if (p.sort.id == sortId) p.copy(state = PartitionState.Error) else p
                }
            }
            return
        }
        val videos = absXml?.movie?.videoList ?: emptyList()
        AppLog.i("echo--list-result: src=${loadingSourceKey} sort=$sortId pg=$page n=${videos.size}")
        val category = _partitions.value.firstOrNull { it.sort.id == sortId }?.sort?.name
        videos.forEach {
            if (it.sourceKey.isNullOrBlank()) it.sourceKey = loadingSourceKey
            if (it.type.isNullOrBlank()) it.type = category
        }
        val maxPage = absXml?.movie?.pagecount ?: 0
        _partitions.value = _partitions.value.map { p ->
            if (p.sort.id != sortId) {
                p
            } else if (videos.isEmpty() && page == Partition.FIRST_PAGE) {
                Partition(p.sort, PartitionState.Empty, emptyList(), Partition.FIRST_PAGE, maxPage)
            } else {
                val merged = if (page == 0) videos else p.videos + videos
                Partition(p.sort, PartitionState.Ready, merged, page + 1, maxPage)
            }
        }
        fillRecFromPartition()
    }

    private fun fillRecFromPartition() {
        if (_musicHome.value || _rec.value.videos.isNotEmpty()) return
        val first = _partitions.value.firstOrNull {
            it.state == PartitionState.Ready && it.videos.isNotEmpty()
        } ?: return
        _rec.value = Rec(PartitionState.Ready, first.videos.take(HomeSettings.heroCounts.last()))
    }

    fun loadMorePartition(partition: Partition) {
        if (manualHome || partition.state != PartitionState.Ready || !partition.hasMore) return
        val loader = loaders[partition.sort.id] ?: return
        if (loader.busy) return
        requestPartition(partition, partition.nextPage)
    }

    fun applyFilter(partition: Partition, filterSelect: Map<String, String>) {
        partition.sort.filterSelect = HashMap(filterSelect)
        _partitions.value = _partitions.value.map {
            if (it.sort.id == partition.sort.id) {
                Partition(it.sort, PartitionState.Loading, emptyList(), Partition.FIRST_PAGE, 0)
            } else {
                it
            }
        }
        requestPartition(partition.copy(sort = partition.sort), Partition.FIRST_PAGE)
    }

    fun handleAction(video: Movie.Video) {
        actionViewModel.action(video.sourceKey, video.action)
    }

    fun refreshPartitions() {
        if (manualHome) return
        val vertical = !_musicHome.value && HomeSettings.layout == HomeSettings.HomeLayout.Vertical
        val active = _activeSortId.value
        val targets = if (vertical) {
            _partitions.value.filter { it.sort.id == active }
        } else {
            _partitions.value
        }
        _partitions.value = _partitions.value.map { p ->
            if (targets.any { it.sort.id == p.sort.id }) {
                Partition(p.sort, PartitionState.Loading, emptyList(), Partition.FIRST_PAGE, 0)
            } else {
                p
            }
        }
        targets.forEach { p -> requestPartition(p, Partition.FIRST_PAGE) }
    }

    private inner class PartitionLoader(val sourceKey: String?, val sort: MovieSort.SortData) {
        private val svm = SourceViewModel()
        @Volatile
        private var pending: ((LoaderResult) -> Unit)? = null

        @Volatile
        var busy: Boolean = false
            private set

        @Volatile
        var released: Boolean = false
            private set

        private val observeScope = CoroutineScope(
            SupervisorJob(viewModelScope.coroutineContext[Job]) + Dispatchers.Main.immediate
        )

        init {
            observeScope.launch {
                svm.listResult.flow.collect { abs ->
                    val current = pending
                    pending = null
                    busy = false
                    current?.invoke(LoaderResult(stale = false, absXml = abs))
                }
            }
        }

        fun request(page: Int, onDone: (LoaderResult) -> Unit) {
            pending?.invoke(LoaderResult(stale = true, absXml = null))
            pending = onDone
            busy = true
            svm.getList(sourceKey, sort, page)
        }

        fun release() {
            released = true
            pending?.invoke(LoaderResult(stale = true, absXml = null))
            pending = null
            busy = false
            observeScope.cancel()
        }
    }
}

internal fun sameHomeSource(old: SourceBean?, next: SourceBean): Boolean =
    old != null && !old.key.isNullOrEmpty() && old.key == next.key &&
        old.manualOnly == next.manualOnly && old.configurationCenter == next.configurationCenter &&
        old.type == next.type && old.api == next.api && old.categories == next.categories
