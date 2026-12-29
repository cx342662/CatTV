package com.github.avbox.osc.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.data.AppGraph
import com.github.avbox.osc.data.EpisodeTotals
import com.github.avbox.osc.data.HistoryWriter
import com.github.avbox.osc.data.WatchProgressStore
import com.github.avbox.osc.player.core.PlayState
import com.github.avbox.osc.ui.music.LyricLine
import com.github.avbox.osc.ui.music.LyricTrack
import com.github.avbox.osc.ui.music.MusicLrc
import com.github.avbox.osc.ui.music.MusicLyricFiles
import com.github.avbox.osc.ui.music.MusicPlayMode
import com.github.avbox.osc.ui.music.MusicPlayerState
import com.github.avbox.osc.ui.player.PlayerTipState
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.MusicSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed interface SongAction {
    object None : SongAction
    object Replay : SongAction
    class Play(val index: Int, val removeProgress: Boolean) : SongAction
}

internal class MusicPlayerViewModel : ViewModel() {

    val ui = MusicPlayerState()

    fun initPlayMode() {
        ui.updatePlayMode(MusicPlayMode.of(MusicSettings.playMode))
        ui.updateImmersive(MusicSettings.immersive)
    }

    fun toggleCoverStyle() {
        ui.updateImmersive(!ui.immersive)
        MusicSettings.immersive = ui.immersive
    }

    fun cyclePlayMode() {
        val mode = ui.playMode.toggled()
        ui.updatePlayMode(mode)
        MusicSettings.playMode = mode.name
    }

    fun songCompletedAction(playIndex: Int, queueSize: Int): SongAction = when (ui.playMode) {
        MusicPlayMode.SINGLE -> SongAction.Replay
        MusicPlayMode.LIST -> {
            if (queueSize <= 0) {
                SongAction.None
            } else {
                val next = (playIndex + 1) % queueSize
                if (next == playIndex) SongAction.Replay else SongAction.Play(next, true)
            }
        }
        MusicPlayMode.ORDER -> SongAction.Play(playIndex + 1, true)
    }

    fun applyTick(positionMs: Long, durationMs: Long, buffering: Boolean, playing: Boolean) {
        ui.applyTick(positionMs, durationMs, buffering, playing)
    }

    fun applyPlayState(playState: PlayState, durationMs: Long) {
        ui.applyPlayState(playState, durationMs)
    }

    fun setPlaying(playing: Boolean) {
        ui.updatePlaying(playing)
    }

    fun setPosition(positionMs: Long) {
        ui.updatePosition(positionMs)
    }

    fun setQueueIndex(index: Int) {
        ui.updateQueueIndex(index)
    }

    fun applyMeta(
        title: String,
        subtitle: String,
        sourceName: String,
        artwork: String,
        queue: List<String>,
        queueIndex: Int,
        seedKey: String,
        albumArtwork: String = "",
        artist: String = "",
    ) {
        ui.applyMeta(title, subtitle, sourceName, artwork, queue, queueIndex, seedKey, albumArtwork, artist)
    }

    private var lyricJob: Job? = null
    private var currentTrack: LyricTrack? = null
    private var pickingTrack: LyricTrack? = null
    private var embeddedLyric: String? = null

    fun startLyricPicker() {
        pickingTrack = currentTrack
    }

    fun finishLyricPicker(): LyricTrack? = pickingTrack.also { pickingTrack = null }

    fun syncLyrics(files: MusicLyricFiles, track: LyricTrack, source: String?, embedded: String? = null) {
        if (currentTrack != track) clearLyric()
        currentTrack = track
        val key = source.orEmpty()
        // Audio metadata can arrive after the station lyrics, or be absent on a later tick.
        if (embedded != null && embedded != embeddedLyric && embedded.length <= MusicLrc.MAX_BYTES && embedded.isNotBlank()) {
            embeddedLyric = embedded
            if (ui.lyricSource == key) {
                if (ui.localLyrics) return
                ui.clearLyric()
            }
        }
        if (!ui.beginLyric(key)) return
        val audio = embeddedLyric
        lyricJob?.cancel()
        lyricJob = viewModelScope.launch {
            val local = try {
                withContext(Dispatchers.IO) { files.read(track) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList<LyricLine>()
            }
            val lines = local.ifEmpty {
                try {
                    val timed = if (audio == null) emptyList() else withContext(Dispatchers.Default) { MusicLrc.parse(audio) }
                    timed.ifEmpty { MusicLrc.load(source) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
            }
            if (track == currentTrack) ui.applyLyric(key, lines, local.isNotEmpty())
        }
    }

    fun updateLocalLyrics(
        files: MusicLyricFiles, track: LyricTrack, change: () -> Boolean, onResult: (Boolean) -> Unit,
    ) {
        viewModelScope.launch {
            val success = try {
                withContext(Dispatchers.IO) { change() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (success && currentTrack == track) {
                val source = ui.lyricSource
                val audio = embeddedLyric
                clearLyric()
                syncLyrics(files, track, source, audio)
            }
            onResult(success)
        }
    }

    fun clearLyric() {
        lyricJob?.cancel()
        lyricJob = null
        currentTrack = null
        embeddedLyric = null
        ui.clearLyric()
    }

    fun setTip(tip: PlayerTipState) {
        ui.applyTip(tip)
    }

    fun setTip(msg: String, loading: Boolean, error: Boolean) {
        ui.applyTip(msg, loading, error)
    }

    fun clearTip() {
        ui.clearTip()
    }

    fun setArtwork(url: String?) {
        ui.updateArtwork(url)
    }

    fun refreshCollected(sourceKey: String?, vodId: String?) {
        viewModelScope.launch {
            ui.updateCollected(
                try {
                    isCollected(sourceKey, vodId)
                } catch (th: Throwable) {
                    AppLog.e("MusicPlayerViewModel", "collect state read failed: " + th, th)
                    false
                },
            )
        }
    }

    suspend fun isCollected(sourceKey: String?, vodId: String?): Boolean = withContext(Dispatchers.IO) {
        AppGraph.collectRepository.isVodCollect(sourceKey, vodId)
    }

    fun toggleCollect(sourceKey: String?, info: VodInfo) {
        val collected = ui.collected
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (collected) {
                    AppGraph.collectRepository.deleteVodCollect(sourceKey, info)
                } else {
                    AppGraph.collectRepository.insertVodCollect(sourceKey, info)
                }
            } catch (th: Throwable) {
                AppLog.e("MusicPlayerViewModel", "collect toggle failed: " + th, th)
            }
        }
        ui.updateCollected(!collected)
    }

    fun clearWatchProgress(owner: String?, key: String?) {
        WatchProgressStore.clear(owner, key, discard = true)
    }

    fun syncHistory(sourceKey: String, info: VodInfo) {
        EpisodeTotals.putFromVod(info)
        HistoryWriter.write(sourceKey, info)
    }
}
