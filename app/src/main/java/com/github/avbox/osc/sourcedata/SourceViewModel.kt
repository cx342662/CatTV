package com.github.avbox.osc.sourcedata

import android.text.TextUtils
import androidx.lifecycle.ViewModel
import com.github.catvod.crawler.SpiderReaper
import com.github.avbox.osc.api.ApiConfig
import com.github.avbox.osc.bean.AbsSortXml
import com.github.avbox.osc.bean.AbsXml
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.MovieSort
import com.github.avbox.osc.util.AppLog
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONObject

class SourceViewModel : ViewModel() {

    @JvmField
    val sortResult = SourceChannel<AbsSortXml?>()

    @JvmField
    val listResult = SourceChannel<AbsXml?>()

    @JvmField
    val searchResult = SourceChannel<AbsXml?>()

    @JvmField
    val detailResult = SourceChannel<AbsXml?>()

    @JvmField
    val actionResult = SourceChannel<JSONObject?>()

    @JvmField
    val playResult = SourceChannel<JSONObject?>()

    @JvmField
    val preloadResult = SourceChannel<JSONObject?>()

    private val gson = Gson()
    private val pushDetailResolver = PushDetailResolver(gson, detailResult)
    private val resultParser = SourceResultParser(gson, searchResult, detailResult, pushDetailResolver)
    private val listLoader = ListLoader(gson, SourceRuntimeState.extendCache, listResult, resultParser)
    private val sortLoader = SortLoader(gson, SourceRuntimeState.extendCache, SourceRuntimeState.sortCache, sortResult, listLoader, resultParser)
    private val detailLoader = DetailLoader(gson, SourceRuntimeState.extendCache, detailResult, resultParser)
    private val searchLoader = SearchLoader(gson, SourceRuntimeState.extendCache, searchResult, resultParser)
    private val playLoader = PlayLoader(gson, SourceRuntimeState.extendCache, playResult, preloadResult)

    private val rootJob = SupervisorJob()

    private val requestScope: CoroutineScope by lazy { CoroutineScope(rootJob + Dispatchers.Main.immediate) }

    @Volatile
    private var detailChain = SupervisorJob(rootJob)

    @Volatile
    private var searchChain = SupervisorJob(rootJob)

    fun getSort(sourceKey: String?) {
        getSort(sourceKey, true)
    }

    fun getSort(sourceKey: String?, withRec: Boolean) {
        requestScope.launch { sortLoader.getSort(sourceKey, withRec) }
    }

    internal suspend fun loadHomeSort(sourceKey: String?, withRec: Boolean, onRecommendations: () -> Unit): AbsSortXml? {
        return homeResult<AbsSortXml> { result ->
            SortLoader(gson, SourceRuntimeState.extendCache, SourceRuntimeState.sortCache, result, listLoader,
                resultParser, onRecommendations).getSort(sourceKey, withRec)
        } ?: AbsSortXml().apply { this.sourceKey = sourceKey; loadFailed = true }
    }

    internal suspend fun loadHomeList(key: String?, sort: MovieSort.SortData, page: Int): AbsXml? {
        return homeResult { result ->
            ListLoader(gson, SourceRuntimeState.extendCache, result, resultParser).getList(key, sort, page)
        }
    }

    private suspend fun <T> homeResult(load: suspend (SourceChannel<T?>) -> Unit): T? {
        val result = SourceChannel<T?>()
        return try {
            load(result)
            result.flow.first()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            AppLog.i("home request failed: " + failure.javaClass.simpleName)
            null
        }
    }

    fun getList(sourceKey: String?, sortData: MovieSort.SortData?, page: Int) {
        requestScope.launch { listLoader.getList(sourceKey, sortData, page) }
    }

    internal suspend fun lookupSearch(sourceKey: String, title: String): List<Movie.Video> {
        if (ApiConfig.get().getSource(sourceKey)?.manualOnly == true) return emptyList()
        val result = SourceChannel<AbsXml?>()
        val detail = SourceChannel<AbsXml?>()
        val parser = SourceResultParser(gson, result, detail, PushDetailResolver(gson, detail))
        SearchLoader(gson, SourceRuntimeState.extendCache, result, parser).getSearch(sourceKey, title)
        return kotlinx.coroutines.withTimeoutOrNull(1000) {
            result.flow.first()?.movie?.videoList.orEmpty()
        }.orEmpty()
    }

    internal suspend fun lookupDetail(sourceKey: String, id: String): Movie.Video? {
        if (ApiConfig.get().getSource(sourceKey)?.manualOnly == true) return null
        val result = SourceChannel<AbsXml?>()
        val parser = SourceResultParser(gson, SourceChannel(), result, PushDetailResolver(gson, result))
        DetailLoader(gson, SourceRuntimeState.extendCache, result, parser).getDetail(sourceKey, id, fallback = true)
        return kotlinx.coroutines.withTimeoutOrNull(1000) {
            result.flow.first()?.movie?.videoList?.firstOrNull { it.id == id }
        }
    }

    fun getDetail(sourceKey: String?, urlid: String) {
        getDetail(sourceKey, urlid, false)
    }

    fun getDetail(sourceKey: String?, urlid: String, fallback: Boolean) {
        getDetail(sourceKey, urlid, fallback, null)
    }

    fun getDetail(sourceKey: String?, urlid: String, fallback: Boolean, requestToken: Int?) {
        requestScope.launch(detailChain) { detailLoader.getDetail(sourceKey, urlid, fallback, requestToken) }
    }

    fun cancelDetail() {
        detailChain.cancel()
        detailChain = SupervisorJob(rootJob)
    }

    fun action(sourceKey: String?, action: String?) {
        val sourceBean = ApiConfig.get().getSource(sourceKey)
        if (sourceBean == null || action == null) {
            actionResult.postValue(null)
            return
        }
        if (sourceBean.type == 3) {
            SourceHelper.SPIDER_POOL.execute {
                try {
                    val sp = ApiConfig.get().getCSP(sourceBean)
                    val json = SpiderReaper.track(sp) { sp.action(action) }
                    actionResult.postValue(if (TextUtils.isEmpty(json)) null else JSONObject(json))
                } catch (th: Throwable) {
                    AppLog.e("SourceViewModel", th)
                    actionResult.postValue(null)
                }
            }
        } else {
            actionResult.postValue(null)
        }
    }

    fun getSearch(sourceKey: String?, wd: String?) {
        getSearch(sourceKey, wd, "")
    }

    fun getSearch(sourceKey: String?, wd: String?, searchToken: String?) {
        requestScope.launch(searchChain) { searchLoader.getSearch(sourceKey, wd, searchToken) }
    }

    fun cancelSearch() {
        searchChain.cancel()
        searchChain = SupervisorJob(rootJob)
    }

    fun getPlay(
        sourceKey: String?, playFlag: String?, progressKey: String?, url: String?, subtitleKey: String?,
        coldStart: Boolean = false, vodId: String? = null, episodeName: String? = null,
    ) {
        playLoader.getPlay(sourceKey, playFlag, progressKey, url, subtitleKey, coldStart, vodId, episodeName)
    }

    fun getPlayForPreload(sourceKey: String?, playFlag: String?, progressKey: String?, url: String?, subtitleKey: String?) {
        playLoader.getPlayForPreload(sourceKey, playFlag, progressKey, url, subtitleKey)
    }

    fun cancelPreload() = playLoader.cancelPreload()

    fun cancelPlayRequest() {
        playLoader.cancelPlayRequest()
    }

    fun checkThunder(data: AbsXml, index: Int) {
        pushDetailResolver.checkThunder(data, index)
    }

    override fun onCleared() {
        super.onCleared()
    }
}
