package com.github.avbox.osc.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.avbox.osc.bean.DriveShare
import com.github.avbox.osc.bean.ShareEntry
import com.github.avbox.osc.bean.ShareRow
import com.github.avbox.osc.bean.ShareStatus
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.net.SharePageProbe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal object ShareCandidates {
    const val LIMIT = 20

    private fun entries(values: Sequence<Pair<String, String?>>): List<ShareEntry> =
        values.flatMap { (title, value) ->
            DriveShare.find(value).map { ShareEntry(it, title) }
        }.distinctBy { it.link.url }.take(LIMIT + 1).toList()

    fun manual(text: String) = entries(sequenceOf("" to text))

    suspend fun search(hits: List<SearchViewModel.SourceResult>, selected: String?) = withContext(Dispatchers.Default) {
        hits.asSequence().filter { selected == null || selected == it.sourceKey }
            .flatMap { it.shares.asSequence() }.distinctBy { it.link.url }.take(LIMIT + 1).toList()
    }

    fun fromSource(source: SearchViewModel.SourceResult) = entries(sequence {
        for (video in source.videos) {
            val title = listOfNotNull(video.name, source.sourceName).filter(String::isNotBlank).joinToString(" · ")
            yield(title to video.id)
            for (line in video.urlBean?.infoList.orEmpty()) {
                yield(title to line.urls)
                for (item in line.beanList.orEmpty()) yield(title to item.url)
            }
        }
    })

    fun detail(info: VodInfo): List<ShareEntry> = sequence {
        for (link in DriveShare.find(info.id)) yield(ShareEntry(link, info.name.orEmpty()))
        for ((flag, episodes) in info.seriesMap.orEmpty()) {
            for (episode in episodes) {
                for (link in DriveShare.find(episode.url)) {
                    yield(ShareEntry(link, listOfNotNull(flag, episode.name).joinToString(" · ")))
                }
            }
        }
    }.distinctBy { it.link.url }.take(LIMIT + 1).toList()
}

internal class ShareCheckViewModel : ViewModel() {
    private val probe by lazy { SharePageProbe() }
    private val _rows = MutableStateFlow<List<ShareRow>>(emptyList())
    val rows = _rows.asStateFlow()
    private var task: Job? = null

    fun start(entries: List<ShareEntry>) {
        task?.cancel()
        _rows.value = entries.take(ShareCandidates.LIMIT).map { ShareRow(it) }
        runChecks()
    }

    fun retry(entry: ShareEntry) {
        if (task?.isActive == true) return
        _rows.update { items -> items.map { if (it.entry == entry) ShareRow(entry) else it } }
        runChecks()
    }

    private fun runChecks() {
        val pending = _rows.value.filter { it.status == ShareStatus.WAITING }
        task = viewModelScope.launch {
            withTimeoutOrNull(20_000L) {
                checkShares(pending) { entry, result ->
                    _rows.update { items ->
                        items.map { if (it.entry == entry) it.copy(status = result) else it }
                    }
                }
            }
            _rows.update { items ->
                items.map { if (it.status == ShareStatus.WAITING) it.copy(status = ShareStatus.TIMEOUT) else it }
            }
        }
    }

    private suspend fun checkShares(pending: List<ShareRow>, onResult: (ShareEntry, ShareStatus) -> Unit) =
        coroutineScope {
            val permits = Semaphore(3)
            for ((entry) in pending) {
                launch {
                    permits.withPermit {
                        val status = withContext(Dispatchers.IO) { probe.check(entry.link) }
                        onResult(entry, status)
                    }
                }
            }
        }

    fun close() {
        task?.cancel()
        task = null
        _rows.value = emptyList()
    }
}
