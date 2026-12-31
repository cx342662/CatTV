package com.github.avbox.osc.ui.page

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.github.avbox.osc.R
import com.github.avbox.osc.api.AppBootstrap
import com.github.avbox.osc.api.ApiConfig
import com.github.avbox.osc.api.ConfigRepository
import com.github.avbox.osc.io.LocalInput
import com.github.avbox.osc.io.importLocalDocuments
import com.github.avbox.osc.io.removeLocalCopy
import com.github.avbox.osc.runtime.node.LocalCatPackage
import com.github.avbox.osc.runtime.node.NodeScriptStore
import com.github.avbox.osc.util.SourceProbe
import com.github.avbox.osc.util.ApiLineSignal
import com.github.avbox.osc.boot.BootGuard
import com.github.avbox.osc.util.AppContextHolder
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.osc.util.TmdbImages
import com.github.avbox.osc.util.HistoryHelper
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.LanguageManager
import com.github.avbox.osc.api.TmdbApi
import com.github.avbox.osc.api.TmdbPoster
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive

data class SubscribeSource(val name: String, val url: String)

data class PendingSwitch(val item: SubscribeSource, val vod: Boolean)

enum class ConfigMode { Vod, Tmdb, Live }

enum class SubscribeMode { Vod, Live }

enum class TmdbPosterStyle {
    Fixed, Random, Roll;

    @StringRes
    fun labelRes(): Int = when (this) {
        Fixed -> R.string.tmdb_poster_style_fixed
        Random -> R.string.tmdb_poster_style_random
        Roll -> R.string.tmdb_poster_style_roll
    }

    companion object {
        fun of(value: Int): TmdbPosterStyle = entries.getOrElse(value) { Fixed }
    }
}

@Immutable
data class ConfigTmdbState(
    val enabled: Boolean,
    val posterStyle: TmdbPosterStyle,
    val apiKey: String,
    val apiBase: String,
    val imageBase: String,
    val apiBaseError: Boolean = false,
    val imageBaseError: Boolean = false,
    val mdbListApiKey: String = "",
)

@Immutable
data class ConfigTmdbActions(
    val setEnabled: (Boolean) -> Unit,
    val setPosterStyle: (TmdbPosterStyle) -> Unit,
    val setApiKey: (String) -> Unit,
    val setApiBase: (String) -> Unit,
    val setImageBase: (String) -> Unit,
    val commitApiBase: () -> Unit,
    val commitImageBase: () -> Unit,
    val testApi: () -> Unit,
    val testImage: () -> Unit,
    val setMdbListApiKey: (String) -> Unit = {},
)

enum class TmdbTest { None, Api, Image }

internal fun sanitizeConfigText(value: String): String =
    value.filterNot { it.isISOControl() }.trim()

internal fun parseSubscribe(value: String): SubscribeSource {
    val index = value.indexOf(SUBSCRIBE_SPLIT)
    return if (index < 0) {
        val cleaned = sanitizeConfigText(value)
        SubscribeSource(cleaned, cleaned)
    } else {
        SubscribeSource(
            sanitizeConfigText(value.substring(0, index)),
            sanitizeConfigText(value.substring(index + SUBSCRIBE_SPLIT.length)),
        )
    }
}

internal fun mergePythonSources(current: List<String>, imported: List<Pair<String,String>>): ArrayList<String> {
    val urls = current.mapTo(hashSetOf()) { parseSubscribe(it).url }
    return ArrayList(current).apply {
        for ((name, url) in imported) {
            if (urls.add(url)) add(name.replace(SUBSCRIBE_SPLIT, "_") + SUBSCRIBE_SPLIT + url)
        }
    }
}

internal data class LocalSubscription(val kind: String, val icon: String)

internal fun orderedSubscriptions(current: List<String>, requested: List<String>): List<String> {
    val wanted = requested.toSet()
    if (wanted.size != requested.size || !current.toSet().containsAll(wanted)) return current
    if (current.count { it in wanted } != requested.size) return current
    val next = requested.iterator()
    return current.map { if (it in wanted) next.next() else it }
}

internal const val SUBSCRIBE_SPLIT = "\t"

internal fun vodSubscribes(): List<SubscribeSource> =
    KV.get(KVKeys.SUBSCRIBE_LIST, ArrayList<String>()).map { parseSubscribe(it) }

class ConfigManageViewModel(
    private val tmdbClientFactory: () -> TmdbApi.TmdbClient,
) : ViewModel() {

    val searchSourceState = com.github.avbox.osc.api.SearchSourcesState.state
    fun applySearchSelection(keys: Set<String>) = com.github.avbox.osc.api.SearchSourcesState.applySelection(keys)

    private val _sourceStats = MutableStateFlow(SourceProbe.load())
    val sourceStats = _sourceStats.asStateFlow()
    private val _probingUrls = MutableStateFlow(emptySet<String>())
    val probingUrls = _probingUrls.asStateFlow()
    private val probeGate = kotlinx.coroutines.sync.Semaphore(3)

    internal suspend fun localSubscriptions(urls: List<String>) = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val storage = android.os.Environment.getExternalStorageDirectory()
        val root = java.io.File(com.github.avbox.osc.io.FileUtils.externalFilesPath(), "config").absoluteFile
        val cacheDir = com.github.avbox.osc.base.App.getInstance()?.filesDir
        urls.distinct().associateWith { url ->
            val kind = subscriptionKindHint(url)
            val hint = kind.takeUnless { it == SubscriptionKind.UNKNOWN }?.name
            runCatching {
                val local = url.startsWith("clan://localhost/")
                val file = if (local) {
                    java.io.File(storage, url.removePrefix("clan://localhost/").substringBefore(";md5;")).canonicalFile
                        .takeIf { it.path.startsWith(root.canonicalPath + java.io.File.separator) }
                } else {
                    val key = com.github.avbox.osc.util.MD5.encode(url)
                    if (cacheDir != null && !key.isNullOrBlank()) java.io.File(cacheDir, key) else null
                }
                val body = if (file != null && file.isFile && file.length() in 1..4194304L) file.readText() else ""
                LocalSubscription(
                    hint ?: if (body.isBlank()) "" else subscriptionKind(url, body).name,
                    com.github.avbox.osc.util.SourceIcon.cached(url, body),
                )
            }.getOrDefault(LocalSubscription(hint.orEmpty(), ""))
        }
    }

    fun ensureSourceStats(urls: List<String>, force: Boolean = false) {
        val remote = urls.distinct().filter { it.startsWith("http://") || it.startsWith("https://") }
        remote.sortedByDescending(NodeScriptStore::isChecksumUrl).forEach { url ->
            if (url in _probingUrls.value) return@forEach
            val previous = _sourceStats.value[url]
            if (!force) {
                val now = System.currentTimeMillis()
                val checksum = NodeScriptStore.isChecksumUrl(url)
                if (checksum) SourceProbe.recentChecksum(url, previous, now)?.let { measured ->
                    _sourceStats.value = _sourceStats.value + (url to measured)
                    return@forEach
                }
                if (previous != null && previous.isFresh(now, checksum) &&
                    (!previous.success || previous.kind.isNotEmpty())) return@forEach
            }
            _probingUrls.value = _probingUrls.value + url
            viewModelScope.launch {
                probeGate.acquire()
                try {
                    val result = SourceProbe.probe(url, classify = { subscriptionKind(url, it).name }) { raw ->
                        val key = url.substringAfter(";pk;", "").takeIf { it.isNotEmpty() }
                        val decoded = ApiConfig.FindResult(raw, key) ?: raw
                        if (decoded.trimStart().startsWith("#EXTM3U")) decoded
                        else com.github.avbox.osc.api.ConfigParser.trimJsonObject(decoded)
                    }
                    val updated = if (result.success || previous == null) result else result.copy(icon = previous.icon)
                    _sourceStats.value = _sourceStats.value + (url to updated)
                    SourceProbe.save(_sourceStats.value)
                } finally {
                    probeGate.release()
                    _probingUrls.value = _probingUrls.value - url
                }
            }
        }
    }

    private val _vodItems = MutableStateFlow(loadSubscribes(SubscribeMode.Vod))
    val vodItems = _vodItems.asStateFlow()
    private val _liveItems = MutableStateFlow(loadSubscribes(SubscribeMode.Live))
    val liveItems = _liveItems.asStateFlow()
    private val _openingLocal = MutableStateFlow<SubscribeSource?>(null)
    internal val openingLocal = _openingLocal.asStateFlow()
    private val _activeUrl = MutableStateFlow(KV.get(KVKeys.API_URL, ""))
    val activeUrl = _activeUrl.asStateFlow()
    private val _liveActiveUrl = MutableStateFlow(KV.get(KVKeys.LIVE_API_URL, ""))
    val liveActiveUrl = _liveActiveUrl.asStateFlow()
    private val _liveFollow = MutableStateFlow(ApiConfig.isLiveFollowVod())
    val liveFollow = _liveFollow.asStateFlow()
    private val _disabledUrls = MutableStateFlow(BootGuard.disabledSources().toSet())
    val disabledUrls = _disabledUrls.asStateFlow()
    private val _selected = MutableStateFlow(emptySet<String>())
    val selected = _selected.asStateFlow()
    private val _manageMode = MutableStateFlow(false)
    val manageMode = _manageMode.asStateFlow()
    private val _editTarget = MutableStateFlow<SubscribeSource?>(null)
    val editTarget: StateFlow<SubscribeSource?> = _editTarget.asStateFlow()
    private val _pendingSwitch = MutableStateFlow<PendingSwitch?>(null)
    val pendingSwitch = _pendingSwitch.asStateFlow()
    private val _toastEvent = MutableStateFlow<String?>(null)
    val toastEvent = _toastEvent.asStateFlow()
    private val tmdbState = MutableStateFlow(
        ConfigTmdbState(
            enabled = TmdbImages.enabled(),
            posterStyle = TmdbPosterStyle.of(KV.get(KVKeys.TMDB_POSTER_STYLE, 0)),
            apiKey = KV.get(KVKeys.TMDB_API_KEY, ""),
            apiBase = KV.get(KVKeys.TMDB_API_BASE, ""),
            imageBase = KV.get(KVKeys.TMDB_IMAGE_BASE, ""),
            mdbListApiKey = KV.get(KVKeys.MDBLIST_API_KEY, ""),
        ),
    )
    private val tmdbTesting = MutableStateFlow(TmdbTest.None)
    private val copyCleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        viewModelScope.launch {
            ApiLineSignal.version.collect { refreshActiveSnapshot() }
        }
        viewModelScope.launch {
            AppBootstrap.state.collect { boot ->
                if (boot is AppBootstrap.Boot.Ready) refreshActiveSnapshot()
                val target = _openingLocal.value
                if (target != null && boot !is AppBootstrap.Boot.Loading) {
                    _openingLocal.value = null
                    _toastEvent.value = when {
                        boot is AppBootstrap.Boot.Error -> boot.msg
                        _activeUrl.value != target.url -> str(R.string.local_import_not_active)
                        else -> str(R.string.local_import_active, target.name)
                    }
                }
            }
        }
    }

    fun tmdbState(): StateFlow<ConfigTmdbState> = tmdbState.asStateFlow()

    fun tmdbTesting(): StateFlow<TmdbTest> = tmdbTesting.asStateFlow()

    fun tmdbActions(): ConfigTmdbActions = ConfigTmdbActions(
        setEnabled = { value -> updateTmdbEnabled(value) },
        setPosterStyle = { style -> updateTmdbPosterStyle(style) },
        setApiKey = { value -> updateTmdbApiKey(value) },
        setApiBase = { value -> updateTmdbApiBase(value) },
        setImageBase = { value -> updateTmdbImageBase(value) },
        commitApiBase = { commitTmdbApiBase() },
        commitImageBase = { commitTmdbImageBase() },
        testApi = { testTmdbApi() },
        testImage = { testTmdbImage() },
        setMdbListApiKey = { value ->
            val key = sanitizeConfigText(value)
            if (key != tmdbState.value.mdbListApiKey) {
                if (KV.put(KVKeys.MDBLIST_API_KEY, key)) {
                    tmdbState.value = tmdbState.value.copy(mdbListApiKey = key)
                    TmdbImages.notifyConfigChanged()
                } else {
                    _toastEvent.value = str(R.string.mdblist_save_failed)
                }
            }
        },
    )

    private fun updateTmdbEnabled(enabled: Boolean) {
        KV.put(KVKeys.TMDB_ENABLE, enabled)
        tmdbState.value = tmdbState.value.copy(enabled = enabled)
        TmdbPoster.notifyConfigChanged()
    }

    private fun updateTmdbPosterStyle(style: TmdbPosterStyle) {
        KV.put(KVKeys.TMDB_POSTER_STYLE, style.ordinal)
        tmdbState.value = tmdbState.value.copy(posterStyle = style)
        TmdbPoster.notifyConfigChanged()
    }

    private fun updateTmdbApiKey(value: String) {
        KV.put(KVKeys.TMDB_API_KEY, value)
        tmdbState.value = tmdbState.value.copy(apiKey = value)
        TmdbPoster.notifyConfigChanged()
    }

    private fun updateTmdbApiBase(value: String) {
        tmdbState.value = tmdbState.value.copy(apiBase = value, apiBaseError = false)
    }

    private fun updateTmdbImageBase(value: String) {
        tmdbState.value = tmdbState.value.copy(imageBase = value, imageBaseError = false)
    }

    private fun commitTmdbApiBase() {
        val normalized = TmdbApi.normalizeBaseUrl(tmdbState.value.apiBase)
        KV.put(KVKeys.TMDB_API_BASE, normalized)
        tmdbState.value = tmdbState.value.copy(
            apiBase = normalized,
            apiBaseError = normalized.isNotEmpty() && !TmdbApi.isValidBaseUrl(normalized),
        )
        TmdbPoster.notifyConfigChanged()
    }

    private fun commitTmdbImageBase() {
        val normalized = TmdbApi.normalizeBaseUrl(tmdbState.value.imageBase)
        KV.put(KVKeys.TMDB_IMAGE_BASE, normalized)
        tmdbState.value = tmdbState.value.copy(
            imageBase = normalized,
            imageBaseError = normalized.isNotEmpty() && !TmdbApi.isValidBaseUrl(normalized),
        )
        TmdbPoster.notifyConfigChanged()
    }

    private fun testTmdbApi() {
        if (!beginTmdbTest(TmdbTest.Api)) return
        tmdbState.value = tmdbState.value.copy(apiBaseError = false)
        val apiKey = TmdbImages.apiKey(tmdbState.value.apiKey, tmdbState.value.apiBase)
        if (apiKey.isEmpty()) {
            _toastEvent.value = str(R.string.tmdb_key_required)
            endTmdbTest(TmdbTest.Api)
            return
        }
        viewModelScope.launch {
            val result = try {
                tmdbClientFactory().testApi(apiKey, tmdbState.value.apiBase)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.e("TmdbApi", e)
                false
            }
            _toastEvent.value = str(
                if (result) R.string.tmdb_test_api_ok else R.string.tmdb_test_api_fail,
            )
            endTmdbTest(TmdbTest.Api)
        }
    }

    private fun testTmdbImage() {
        if (!beginTmdbTest(TmdbTest.Image)) return
        tmdbState.value = tmdbState.value.copy(imageBaseError = false)
        val apiKey = TmdbImages.apiKey(tmdbState.value.apiKey, tmdbState.value.apiBase)
        if (apiKey.isEmpty()) {
            _toastEvent.value = str(R.string.tmdb_key_required)
            endTmdbTest(TmdbTest.Image)
            return
        }
        viewModelScope.launch {
            val result = try {
                tmdbClientFactory().testImage(tmdbState.value.imageBase)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.e("TmdbApi", e)
                false
            }
            _toastEvent.value = str(
                if (result) R.string.tmdb_test_image_ok else R.string.tmdb_test_image_fail,
            )
            endTmdbTest(TmdbTest.Image)
        }
    }

    private fun beginTmdbTest(test: TmdbTest): Boolean {
        if (tmdbTesting.value != TmdbTest.None) return false
        tmdbTesting.value = test
        return true
    }

    private fun endTmdbTest(test: TmdbTest) {
        if (tmdbTesting.value == test) tmdbTesting.value = TmdbTest.None
    }

    private fun str(resId: Int, vararg args: Any): String {
        val context = AppContextHolder.context() ?: return ""
        return LanguageManager.localized(context).getString(resId, *args)
    }

    fun clearToast() {
        _toastEvent.value = null
    }

    fun cancelPendingSwitch() {
        _pendingSwitch.value = null
    }

    private fun refreshActiveSnapshot() {
        _activeUrl.value = KV.get(KVKeys.API_URL, "")
        _liveActiveUrl.value = KV.get(KVKeys.LIVE_API_URL, "")
        _liveFollow.value = ApiConfig.isLiveFollowVod()
    }

    fun openEdit(target: SubscribeSource?) {
        _editTarget.value = target
    }

    fun closeEdit() {
        _editTarget.value = null
    }

    fun onModeChanged() {
        _manageMode.value = false
        _selected.value = emptySet()
        closeEdit()
    }

    fun exitManageMode() {
        onModeChanged()
    }

    fun toggleSelected(value: String) {
        val cur = _selected.value
        setSelected(if (value in cur) cur - value else cur + value)
    }

    fun enterManageMode() {
        _selected.value = emptySet()
        _manageMode.value = true
    }

    fun longPressSelect(value: String) {
        _selected.value = setOf(value)
        _manageMode.value = true
    }

    private fun setSelected(next: Set<String>) {
        _selected.value = next
        if (next.isEmpty()) _manageMode.value = false
    }

    private fun isInUse(url: String, vod: Boolean): Boolean =
        if (vod) {
            url == _activeUrl.value || HistoryHelper.isApiLineSourceOf(url, _activeUrl.value)
        } else {
            (!_liveFollow.value && url == _liveActiveUrl.value) ||
                (!_liveFollow.value && HistoryHelper.isLiveApiLineSourceOf(url, _liveActiveUrl.value))
        }

    private fun activeInEitherMode(url: String): Boolean {
        val vodApi = KV.get(KVKeys.API_URL, "")
        val liveApi = KV.get(KVKeys.LIVE_API_URL, "")
        return url == vodApi || url == liveApi ||
            HistoryHelper.isApiLineSourceOf(url, vodApi) ||
            HistoryHelper.isLiveApiLineSourceOf(url, liveApi)
    }

    private fun referencedBySubscribes(url: String): Boolean =
        loadSubscribes(SubscribeMode.Vod).any { parseSubscribe(it).url == url } ||
            loadSubscribes(SubscribeMode.Live).any { parseSubscribe(it).url == url }

    private fun referencedByRepo(url: String): Boolean =
        (HistoryHelper.getApiLines().orEmpty() + HistoryHelper.liveApiLines().orEmpty())
            .any { HistoryHelper.apiLineUrl(it) == url }

    private fun switchToVod(item: SubscribeSource) {
        if (_activeUrl.value == item.url) return
        val followLive = applyVodSource(item)
        _activeUrl.value = item.url
        if (followLive) {
            _liveActiveUrl.value = ""
            _liveFollow.value = true
        }
    }

    private fun switchToLive(item: SubscribeSource) {
        if (!_liveFollow.value && _liveActiveUrl.value == item.url) return
        applyLiveSource(item)
        _liveActiveUrl.value = item.url
        _liveFollow.value = false
    }

    fun requestSwitch(item: SubscribeSource, vod: Boolean) {
        if (item.url in _disabledUrls.value) {
            _pendingSwitch.value = PendingSwitch(item, vod)
        } else if (vod) {
            switchToVod(item)
        } else {
            switchToLive(item)
        }
    }

    fun enableAndSwitch() {
        val pending = _pendingSwitch.value ?: return
        _pendingSwitch.value = null
        BootGuard.enableSource(pending.item.url)
        _disabledUrls.value = _disabledUrls.value - pending.item.url
        if (pending.vod) switchToVod(pending.item) else switchToLive(pending.item)
    }

    fun followLiveNow() {
        applyLiveFollowVod()
        _liveActiveUrl.value = ""
        _liveFollow.value = true
        _toastEvent.value = str(R.string.toast_live_follow_vod)
    }

    fun deleteEdited(mode: SubscribeMode, source: SubscribeSource) {
        val items = if (mode == SubscribeMode.Vod) _vodItems.value else _liveItems.value
        val entry = items.firstOrNull { parseSubscribe(it) == source } ?: return
        setSelected(setOf(entry))
        deleteSelected(mode)
        closeEdit()
    }

    fun deleteSelected(mode: SubscribeMode) {
        val vod = mode == SubscribeMode.Vod
        val items = if (vod) _vodItems.value else _liveItems.value
        val target = _selected.value.filterNot { isInUse(parseSubscribe(it).url, vod) }
        if (target.size != _selected.value.size) {
            _toastEvent.value = str(R.string.toast_source_in_use)
        }
        val remaining = items.filterNot { it in target }
        KV.put(subscribeKeyOf(mode), ArrayList(remaining))
        val removedUrls = target.map { parseSubscribe(it).url }
        removedUrls.forEach { SubscriptionIcons.save(it, "") }
        BootGuard.forgetSources(removedUrls)
        _disabledUrls.value = _disabledUrls.value - removedUrls
        val copyUrls = removedUrls.filterNot {
            activeInEitherMode(it) || referencedBySubscribes(it) || referencedByRepo(it)
        }
        if (copyUrls.isNotEmpty()) {
            copyCleanupScope.launch { copyUrls.forEach { removeLocalCopy(it) } }
        }
        if (vod) {
            _vodItems.value = remaining
            if (remaining.isEmpty()) {
                ApiConfig.get().clearVodConfig()
                _activeUrl.value = ""
                AppBootstrap.retry()
            }
        } else {
            _liveItems.value = remaining
            if (remaining.isEmpty()) {
                applyLiveFollowVod()
                _liveActiveUrl.value = ""
                _liveFollow.value = true
            }
        }
        setSelected(emptySet())
    }

    internal fun vodOrderSnapshot(visible: List<SubscribeSource>): List<String> {
        val selected = visible.toSet()
        return loadSubscribes(SubscribeMode.Vod).filter { parseSubscribe(it) in selected }
    }

    internal fun saveOrder(mode: SubscribeMode, requested: List<String>): Boolean {
        val current = loadSubscribes(mode)
        val ordered = orderedSubscriptions(current, requested)
        val items = if (mode == SubscribeMode.Vod) _vodItems else _liveItems
        if (ordered == current && current.filter { it in requested } != requested) {
            items.value = current
            _toastEvent.value = str(R.string.subscription_order_changed)
            return false
        }
        if (current != ordered && !KV.put(subscribeKeyOf(mode), ArrayList(ordered))) {
            _toastEvent.value = str(R.string.local_import_save_failed)
            return false
        }
        items.value = ordered
        return true
    }

    fun commitAdd(vod: Boolean, name: String, url: String) {
        if (vod && NodeScriptStore.localDigest(url) != null) {
            activateLocal(LocalInput.Ready(name, url))
            return
        }
        val mode = if (vod) SubscribeMode.Vod else SubscribeMode.Live
        val newItems = saveSubscribe(mode, name, url)
        if (vod) _vodItems.value = newItems else _liveItems.value = newItems
        if (newItems.size == 1) {
            val item = parseSubscribe(newItems.first())
            if (vod) switchToVod(item) else switchToLive(item)
        }
    }

    internal val mixed = androidx.compose.runtime.mutableStateListOf<com.github.avbox.osc.io.MixedSite>()
    internal val mixedBusy = androidx.compose.runtime.mutableStateOf(false)
    internal val mixedOpen = androidx.compose.runtime.mutableStateOf(false)
    internal val mixedRevision = androidx.compose.runtime.mutableIntStateOf(0)
    internal val importedMixedKey = androidx.compose.runtime.mutableStateOf<String?>(null)

    internal fun openMixed() {
        if (mixedBusy.value) return
        mixedBusy.value = true
        viewModelScope.launch {
            try {
                val rows = kotlinx.coroutines.withContext(Dispatchers.IO) { com.github.avbox.osc.io.MixedSources.load() }
                importedMixedKey.value = null
                mixed.clear()
                mixed.addAll(rows)
                mixedOpen.value = true
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { _toastEvent.value = "读取本地站源失败" }
            finally { mixedBusy.value = false }
        }
    }
    internal fun addMixed(context: android.content.Context, files: List<android.net.Uri>) {
        if (mixedBusy.value) return
        val restore = !mixedOpen.value
        mixedBusy.value = true
        viewModelScope.launch {
            try {
                if (restore) {
                    val saved = kotlinx.coroutines.withContext(Dispatchers.IO) { com.github.avbox.osc.io.MixedSources.load() }
                    mixed.clear()
                    mixed.addAll(saved)
                    mixedOpen.value = true
                }
                importedMixedKey.value = null
                val imported = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    files.distinct().mapNotNull {
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        try { com.github.avbox.osc.io.MixedSources.add(context,it) }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { null }
                    }
                }
                val before = mixed.size
                imported.forEach { site -> if (mixed.none { it.key == site.key }) mixed.add(site) }
                val added = mixed.size-before
                importedMixedKey.value = (mixed.getOrNull(before) ?: imported.firstOrNull())?.key
                android.widget.Toast.makeText(context,"新增 $added，更新 ${imported.size-added}，跳过 ${files.size-imported.size}",android.widget.Toast.LENGTH_SHORT).show()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { _toastEvent.value = str(R.string.toast_local_config_read_failed) }
            finally { mixedBusy.value = false }
        }
    }
    internal fun useMixed() {
        if (mixedBusy.value || mixed.none { it.enabled }) return
        val snapshot = mixed.toList()
        mixedBusy.value = true
        viewModelScope.launch {
            try {
                val url = kotlinx.coroutines.withContext(Dispatchers.IO) { com.github.avbox.osc.io.MixedSources.save(snapshot) }
                mixedRevision.intValue++
                refreshActiveSnapshot()
                activateLocal(LocalInput.Ready("自定义站源", url))
                mixedOpen.value = false
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { _toastEvent.value = "保存站源失败" }
            finally { mixedBusy.value = false }
        }
    }

    private var batchRunning = false

    fun importPython(context: android.content.Context, files: List<android.net.Uri>) {
        if (files.isEmpty() || batchRunning) return
        val app = context.applicationContext
        batchRunning = true
        viewModelScope.launch {
            try {
                val imported = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    files.distinct().mapNotNull { uri ->
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        try {
                            com.github.avbox.osc.io.importPyDocument(app, uri)
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { null }
                    }
                }
                val current = loadSubscribes(SubscribeMode.Vod)
                val list = mergePythonSources(current, imported)
                val added = list.size - current.size
                val failed = files.distinct().size - imported.size
                if (added > 0 && !KV.put(subscribeKeyOf(SubscribeMode.Vod), list)) {
                    _toastEvent.value = "接口保存失败，请重试"
                } else {
                    _vodItems.value = list
                    if (imported.any { it.second == _activeUrl.value }) AppBootstrap.onApiUrlChanged()
                    _toastEvent.value = str(R.string.python_import_report, added, imported.size - added, failed)
                }
            } finally {
                batchRunning = false
            }
        }
    }

    internal suspend fun readLocalFiles(
        context: android.content.Context,
        files: List<android.net.Uri>,
        cat: Boolean,
        expected: String?,
    ): LocalInput = kotlinx.coroutines.withContext(Dispatchers.IO) {
        try {
            importLocalDocuments(context, files, cat, expected)
        } catch (e: CancellationException) {
            throw e
        } catch (_: LocalCatPackage.InvalidChecksum) {
            LocalInput.Error(R.string.cat_checksum_invalid)
        } catch (_: NodeScriptStore.ChecksumMismatch) {
            LocalInput.Error(R.string.cat_import_mismatch)
        } catch (_: NodeScriptStore.SizeLimitExceeded) {
            LocalInput.Error(R.string.cat_import_too_large)
        } catch (_: LocalCatPackage.InvalidPackage) {
            LocalInput.Error(R.string.cat_package_invalid)
        } catch (_: java.util.zip.ZipException) {
            LocalInput.Error(R.string.cat_package_invalid)
        } catch (_: Exception) {
            LocalInput.Error(R.string.toast_local_config_read_failed)
        }
    }

    internal fun activateLocal(source: LocalInput.Ready) {
        val url = source.api
        val name = sanitizeConfigText(source.name).ifBlank { str(R.string.node_config_title) }
        val list = mergePythonSources(loadSubscribes(SubscribeMode.Vod), listOf(name to url))
        if (!KV.put(subscribeKeyOf(SubscribeMode.Vod), list)) {
            _toastEvent.value = str(R.string.local_import_save_failed)
            return
        }
        _vodItems.value = list
        if (url in _disabledUrls.value) {
            _toastEvent.value = str(R.string.local_import_disabled)
            return
        }
        val item = SubscribeSource(name, url)
        _openingLocal.value = item
        if (ConfigRepository.vodUrl() == url) {
            com.github.avbox.osc.sourcedata.SourceRuntimeState.clearRuntimeCache()
            AppBootstrap.onApiUrlChanged()
        } else switchToVod(item)
        if (ConfigRepository.vodUrl() != url) {
            _openingLocal.value = null
            refreshActiveSnapshot()
            _toastEvent.value = str(R.string.local_import_not_active)
        }
    }

    fun addLocalSource(name: String, url: String): Boolean {
        val existed = loadSubscribes(SubscribeMode.Vod).any { parseSubscribe(it).url == url }
        _vodItems.value = saveSubscribe(SubscribeMode.Vod, name, url)
        return existed
    }

    fun commitEdit(vod: Boolean, target: SubscribeSource, name: String, url: String) {
        if (url.isEmpty()) return
        val mode = if (vod) SubscribeMode.Vod else SubscribeMode.Live
        val newValue = (name.ifEmpty { url }) + SUBSCRIBE_SPLIT + url
        val oldValue = _selected.value.firstOrNull { parseSubscribe(it).url == target.url }
        val updated = updateSubscribe(mode, target, name, url)
        if (vod) _vodItems.value = updated else _liveItems.value = updated
        if (oldValue != null) _selected.value = _selected.value - oldValue + newValue
        closeEdit()
        val item = parseSubscribe(newValue)
        if (vod) {
            if (target.url == _activeUrl.value && url != _activeUrl.value) switchToVod(item)
        } else if (!_liveFollow.value && target.url == _liveActiveUrl.value && url != _liveActiveUrl.value) {
            switchToLive(item)
        }
    }

    private fun applyVodSource(item: SubscribeSource): Boolean =
        AppBootstrap.switchVodSubscription(item.url)

    private fun applyLiveSource(item: SubscribeSource) {
        ConfigRepository.switchLiveSource(item.url)
    }

    private fun applyLiveFollowVod() {
        ConfigRepository.switchLiveSource("")
    }

    private fun subscribeKeyOf(mode: SubscribeMode): String = when (mode) {
        SubscribeMode.Vod -> KVKeys.SUBSCRIBE_LIST
        SubscribeMode.Live -> KVKeys.LIVE_SUBSCRIBE_LIST
    }

    private fun loadSubscribes(mode: SubscribeMode): List<String> =
        KV.get(subscribeKeyOf(mode), ArrayList<String>()).toList()

    private fun saveSubscribe(mode: SubscribeMode, name: String, url: String): List<String> {
        val value = (name.ifEmpty { url }) + SUBSCRIBE_SPLIT + url
        val list = ArrayList(loadSubscribes(mode))
        val existIndex = list.indexOfFirst { parseSubscribe(it).url == url }
        if (existIndex >= 0) list[existIndex] = value else list.add(value)
        KV.put(subscribeKeyOf(mode), list)
        return list
    }

    private fun updateSubscribe(mode: SubscribeMode, original: SubscribeSource, name: String, url: String): List<String> {
        val value = (name.ifEmpty { url }) + SUBSCRIBE_SPLIT + url
        val list = ArrayList(loadSubscribes(mode))
        val index = list.indexOfFirst { parseSubscribe(it).url == original.url }
        if (index < 0) return list
        list[index] = value
        val dupIndex = list.indexOfFirst { it != value && parseSubscribe(it).url == url }
        if (dupIndex >= 0) list.removeAt(dupIndex)
        KV.put(subscribeKeyOf(mode), list)
        return list
    }

    companion object {
        fun defaultFactory(): ViewModelProvider.Factory = viewModelFactory {
            initializer { ConfigManageViewModel { TmdbApi.DefaultTmdbClient() } }
        }
    }
}
