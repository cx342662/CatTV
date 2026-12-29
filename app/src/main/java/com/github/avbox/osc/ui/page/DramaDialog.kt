package com.github.avbox.osc.ui.page

import android.content.pm.ActivityInfo
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.*
import com.github.avbox.osc.player.state.PlaybackSettingsState
import com.github.avbox.osc.util.DramaCoverCache
import com.github.avbox.osc.util.ShortPlayFrameStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlin.math.abs

internal fun dramaSwipe(dx: Float, dy: Float, threshold: Float) = dx > threshold && dx > abs(dy) * 1.8f

internal fun Modifier.dramaEntrySwipe(open: () -> Unit) = pointerInput(Unit) {
    awaitEachGesture {
        val start = awaitFirstDown(requireUnconsumed = false)
        val limit = 76.dp.toPx()
        while (true) {
            val event = awaitPointerEvent()
            val point = event.changes.singleOrNull() ?: break
            if (point.id != start.id || point.isConsumed) break
            val shift = point.position - start.position
            if (!point.pressed) {
                if (dramaSwipe(shift.x, shift.y, limit)) {
                    point.consume()
                    open()
                }
                break
            }
            if (abs(shift.y) > limit || shift.x < -limit / 2) break
        }
    }
}

@Composable
internal fun DramaFullscreen(view: PlayerView, onExit: () -> Unit) {
    val activity = LocalActivity.current
    val host = LocalView.current
    val window = (host.parent as? DialogWindowProvider)?.window ?: activity?.window
    val exit by rememberUpdatedState(onExit)
    DisposableEffect(activity, window, view) {
        val previous = activity?.requestedOrientation
        val bars = window?.let { WindowCompat.getInsetsController(it, host) }
        val behavior = bars?.systemBarsBehavior
        val insets = ViewCompat.getRootWindowInsets(host)
        val status = WindowInsetsCompat.Type.statusBars()
        val navigation = WindowInsetsCompat.Type.navigationBars()
        val visible = (if (insets?.isVisible(status) == false) 0 else status) or
            (if (insets?.isVisible(navigation) == false) 0 else navigation)
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars?.hide(status or navigation)
        view.useController = true
        view.setFullscreenButtonClickListener { isFullscreen -> if (!isFullscreen) exit() }
        view.setFullscreenButtonState(true)
        view.showController()
        onDispose {
            view.setFullscreenButtonClickListener(null)
            view.setFullscreenButtonState(false)
            view.hideController()
            view.useController = false
            if (behavior != null) bars.systemBarsBehavior = behavior
            if (visible != 0) bars?.show(visible)
            if (activity != null && previous != null && !activity.isFinishing && !activity.isDestroyed) {
                activity.requestedOrientation = previous
            }
        }
    }
}

@Composable
internal fun DramaDialog(home: HomeViewModel, sites: List<SourceBean>, homeKey: String, close: () -> Unit) {
    val model: DramaViewModel = viewModel()
    val cid by model.subscription.collectAsStateWithLifecycle()
    val usable = sites.filter { !it.manualOnly && !it.key.isNullOrBlank() }
    var chosen by remember(cid) { mutableStateOf(model.picked()) }
    val site = usable.find { it.key == chosen } ?: usable.find { it.key == homeKey }
    var picking by remember(cid) { mutableStateOf(!model.hasPicked() || (chosen.isNotEmpty() && site?.key != chosen)) }
    var exit by remember { mutableStateOf(close) }
    Dialog(onDismissRequest = { if (picking && site != null) picking = false else exit() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = androidx.compose.ui.graphics.Color.Black) {
            if (site != null) key(cid, site.key) {
                DramaFeed(home, model, site, picking, { picking = true }, close) { exit = it }
            } else Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                TextButton(onClick = { picking = true }) { Text(stringResource(R.string.short_switch_site)) }
            }
            if (picking) {
                var selected by remember { mutableStateOf(chosen.takeIf { key -> usable.any { it.key == key } }.orEmpty()) }
                var query by remember { mutableStateOf("") }
                val pins = remember(cid, usable) { mutableStateMapOf<String, Boolean>().apply {
                    usable.forEach { put(it.key.orEmpty(), model.pinned(it.key.orEmpty())) }
                } }
                val pinLabel = stringResource(R.string.short_pin_site)
                val matches = usable.filter { it.name.orEmpty().contains(query.trim(), true) || it.key.orEmpty().contains(query.trim(), true) }
                    .sortedByDescending { if (pins[it.key.orEmpty()] == true) 2 else if (shortSite(it.name.orEmpty())) 1 else 0 }
                AlertDialog(onDismissRequest = { if (site == null) close() else picking = false },
                    title = { Text(stringResource(R.string.short_source_pick_title)) },
                    text = {
                        Column {
                        OutlinedTextField(query, { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.common_search)) })
                        LazyColumn(Modifier.heightIn(max = 360.dp).padding(top = 8.dp)) {
                            item {
                                Text(stringResource(if (usable.isEmpty()) R.string.short_no_sites else R.string.short_source_group_current), style = MaterialTheme.typography.bodySmall)
                                if (query.isBlank() && usable.any { it.key == homeKey }) DramaSite(stringResource(R.string.short_source_pick_follow), selected.isEmpty()) { selected = "" }
                            }
                            items(matches) { source ->
                                val key = source.key.orEmpty()
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Box(Modifier.weight(1f)) {
                                        DramaSite(source.name.orEmpty().ifBlank { key }, selected == key) { selected = key }
                                    }
                                    IconToggleButton(checked = pins[key] == true, onCheckedChange = {
                                        pins[key] = it
                                        model.pin(key, it)
                                    }) {
                                        Text(if (pins[key] == true) "★" else "☆", style = MaterialTheme.typography.titleLarge,
                                            modifier = Modifier.semantics { contentDescription = pinLabel })
                                    }
                                }
                            }
                        }
                        }
                    },
                    confirmButton = {
                        TextButton(enabled = usable.any { it.key == selected.ifBlank { homeKey } }, onClick = {
                            chosen = selected
                            model.choose(selected)
                            picking = false
                        }) { Text(stringResource(R.string.short_source_pick_confirm)) }
                    },
                    dismissButton = { TextButton(onClick = { if (site == null) close() else picking = false }) {
                        Text(stringResource(R.string.short_source_pick_cancel))
                    } })
            }
        }
    }
}

@Composable
private fun DramaSite(title: String, checked: Boolean, pick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = pick).padding(vertical = 13.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        RadioButton(checked, onClick = null)
        Text(title, Modifier.padding(start = 10.dp))
    }
}

@Composable
private fun DramaFeed(home: HomeViewModel, model: DramaViewModel, site: SourceBean, picking: Boolean,
                      choose: () -> Unit, close: () -> Unit, setExit: (() -> Unit) -> Unit) {
    val context = LocalContext.current
    val source = site.key.orEmpty()
    var retry by remember { mutableIntStateOf(0) }
    var category by remember(retry) { mutableStateOf<ShortPlayCategoryItem?>(null) }
    var catalog by remember(retry) { mutableStateOf<DramaCatalog?>(null) }
    var loading by remember(retry) { mutableStateOf(true) }
    var queue by remember(category, retry) { mutableStateOf(emptyList<Movie.Video>()) }
    var position by remember(category, retry) { mutableIntStateOf(0) }
    var more by remember(category, retry) { mutableStateOf(false) }
    var page by remember(category, retry) { mutableIntStateOf(1) }
    var append by remember(category, retry) { mutableStateOf(false) }
    val choices = remember(catalog) {
        buildList {
            if (catalog?.recommendations?.isNotEmpty() == true) add(ShortPlayCategoryItem("@rec", context.getString(R.string.short_play_cat_recommend), true))
            catalog?.choices?.forEach { add(ShortPlayCategoryItem(it.id.orEmpty(), it.name.orEmpty())) }
        }
    }
    val awaitingPick by rememberUpdatedState(picking)
    LaunchedEffect(retry) {
        snapshotFlow { awaitingPick }.first { !it }
        catalog = model.catalog(source, site.name.orEmpty())
        if (catalog?.choices.isNullOrEmpty() && catalog?.recommendations.isNullOrEmpty()) loading = false
    }
    LaunchedEffect(choices, retry) {
        category = choices.firstOrNull()
        if (choices.isEmpty() && catalog != null) loading = false
    }
    LaunchedEffect(category, retry) {
        val current = category ?: return@LaunchedEffect
        loading = true
        if (current.fromQueue) queue = mergeDramas(emptyList(), catalog?.recommendations.orEmpty())
        else {
            val sort = catalog?.choices?.find { it.id == current.tid }
            val result = sort?.let { model.page(source, it, 1) }
            queue = mergeDramas(emptyList(), result?.videos.orEmpty())
            more = result?.more == true && queue.isNotEmpty()
        }
        loading = false
    }
    LaunchedEffect(category, retry, position, queue.size, more) {
        if (!more || position + 3 < queue.size) return@LaunchedEffect
        val sort = catalog?.choices?.find { it.id == category?.tid } ?: return@LaunchedEffect
        append = true
        try {
            val result = model.page(source, sort, page + 1)
            val merged = mergeDramas(queue, result?.videos.orEmpty())
            more = result?.more == true && merged.size > queue.size
            page++
            queue = merged
        } finally { append = false }
    }
    val current = queue.getOrNull(position)
    val id = current?.id.orEmpty()
    var episode by remember(id, category) { mutableIntStateOf(model.lastEpisode(source, id)) }
    var full by remember(category) { mutableStateOf(false) }
    var fullscreen by remember(category) { mutableStateOf(false) }
    var clear by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf(false) }
    var sheetClose by remember { mutableIntStateOf(0) }
    var speed by remember { mutableIntStateOf(0) }
    var attempt by remember(current) { mutableIntStateOf(0) }
    var track by remember(current, attempt) { mutableStateOf<DramaTrack?>(null) }
    var collected by remember(current) { mutableStateOf(false) }
    var route by remember(current, episode, attempt) { mutableIntStateOf(0) }
    var error by remember(current, episode, attempt) { mutableStateOf("") }
    var prepared by remember(current, episode, attempt, route) { mutableStateOf(false) }
    var ready by remember(current, episode, attempt, route) { mutableStateOf(false) }
    var ratio by remember(current, episode) { mutableFloatStateOf(0f) }
    var paused by remember(current, episode, attempt, route) { mutableStateOf(false) }
    var foreground by remember { mutableStateOf(false) }
    val player = remember { ExoPlayer.Builder(context).build() }
    val view = remember { (android.view.LayoutInflater.from(context).inflate(R.layout.drama_video, null) as PlayerView).apply {
        this.player = player
        setKeepContentOnPlayerReset(true)
        keepScreenOn = true
    } }
    val prefetch = PlaybackSettingsState.config.preloadNextEpisode
    val preload = remember { mutableMapOf<Pair<String, Int>, Pair<DramaTrack, Pair<Int, HeroPreview>>>() }
    val mediaKey = id to episode
    val next = if (full) current?.takeIf { episode + 1 < (track?.episodes?.size ?: 0) } else queue.getOrNull(position + 1)
    val prev = if (full) current?.takeIf { episode > 0 } else queue.getOrNull(position - 1)

    fun step(delta: Int) {
        if (full && episode + delta in track?.episodes.orEmpty().indices) episode += delta
        else if (!full && position + delta in queue.indices) position += delta
        else if (delta > 0 && !append) Toast.makeText(context, R.string.short_play_end, Toast.LENGTH_SHORT).show()
    }
    fun toggleCollect() {
        current ?: return
        collected = !collected
        home.toggleVideoCollect(current, collected)
    }
    val back: () -> Unit = {
        when {
            sheet -> sheetClose++
            fullscreen -> fullscreen = false
            clear -> clear = false
            full -> full = false
            else -> close()
        }
    }
    val latestBack by rememberUpdatedState(back)
    DisposableEffect(Unit) {
        setExit { latestBack() }
        onDispose { view.player = null; player.release(); setExit(close) }
    }
    LifecycleResumeEffect(Unit) {
        foreground = true
        onPauseOrDispose { foreground = false; player.pause() }
    }
    if (fullscreen) DramaFullscreen(view) { fullscreen = false }
    LaunchedEffect(prepared, foreground, paused, picking, sheet, mediaKey, attempt) {
        player.playWhenReady = prepared && foreground && !paused && !picking && !sheet
    }
    LaunchedEffect(current, attempt) {
        if (current == null) { player.clearMediaItems(); return@LaunchedEffect }
        player.pause()
        collected = home.isVideoCollected(current)
        val loaded = preload[mediaKey]?.first ?: model.track(source, id)
        if (loaded == null) error = context.getString(R.string.short_play_episode_empty)
        else {
            if (episode !in loaded.episodes.indices) episode = 0
            track = loaded
        }
    }
    var elapsed by remember(mediaKey) { mutableLongStateOf(0) }
    var length by remember(mediaKey) { mutableLongStateOf(0) }
    val end by rememberUpdatedState<() -> Unit> {
        if (next != null) step(1) else paused = true
    }
    DisposableEffect(mediaKey, ready, foreground) {
        val index = episode
        val saveProgress = ready && foreground
        onDispose {
            if (saveProgress && id.isNotEmpty()) model.save(source, id, index, elapsed, length)
        }
    }
    LaunchedEffect(current, episode, track, attempt, route) {
        val series = track ?: return@LaunchedEffect
        player.pause()
        val cached = preload.remove(mediaKey)
        val resolved = cached?.second ?: model.preview(series, episode, route)
        if (resolved == null) {
            fullscreen = false
            error = context.getString(R.string.short_play_no_play_url)
            return@LaunchedEffect
        }
        val (activeRoute, stream) = resolved
        val routeCount = series.routes(episode).size
        val resume = if (route > 0 && elapsed > 0) elapsed else model.progress(source, id, episode)
        val listener = object : Player.Listener {
            private var finished = false
            private fun finishOnce() { if (!finished) { finished = true; end() } }
            override fun onRenderedFirstFrame() {
                ready = true
                model.rememberEpisode(source, id, episode)
            }
            override fun onPlayerError(errorEvent: PlaybackException) {
                prepared = false
                if (activeRoute + 1 < routeCount) route = activeRoute + 1
                else {
                    fullscreen = false
                    error = context.getString(R.string.short_play_play_failed)
                }
            }
            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.height > 0) ratio = size.width.toFloat() / size.height
            }
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED && player.playWhenReady) finishOnce() }
            override fun onPlayWhenReadyChanged(play: Boolean, reason: Int) {
                if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) finishOnce()
                else if (view.useController && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST && foreground && !picking && !sheet) paused = !play
            }
        }
        player.addListener(listener)
        try {
            player.setPauseAtEndOfMediaItems(true)
            if (cached != null && player.mediaItemCount == 2 && player.getMediaItemAt(1).localConfiguration?.uri.toString() == stream.url) {
                player.seekToDefaultPosition(1)
                player.removeMediaItem(0)
            } else player.setMediaSource(model.mediaSource(stream))
            if (resume > 0) player.seekTo(resume)
            player.setPlaybackSpeed(SPEED_OPTIONS[speed])
            player.prepare()
            prepared = true
            player.playWhenReady = foreground && !paused && !picking && !sheet
            while (true) {
                elapsed = player.currentPosition.coerceAtLeast(0)
                length = player.duration.coerceAtLeast(0)
                delay(250)
            }
        } finally { player.removeListener(listener) }
    }
    LaunchedEffect(next, ready, full, episode, prefetch, foreground, picking, sheet) {
        if (!ready || !foreground || picking || sheet) return@LaunchedEffect
        val upcoming = if (full) listOfNotNull(next, current?.takeIf { episode + 2 < (track?.episodes?.size ?: 0) }) else queue.drop(position + 1).take(2)
        preload.keys.removeAll { key -> !prefetch || upcoming.none { it.id == key.first } || (full && key.second !in (episode+1)..(episode+2)) }
        if (player.mediaItemCount > 1) player.removeMediaItems(1, player.mediaItemCount)
        val video = next ?: return@LaunchedEffect
        DramaCoverCache.prefetch(context, listOf(video.pic, prev?.pic))
        if (!prefetch) return@LaunchedEffect
        for ((offset, item) in upcoming.withIndex()) {
            val targetId = item.id ?: continue
            val requested = if (full) episode + offset + 1 else model.lastEpisode(source, targetId)
            val saved = preload[targetId to requested]
            val target = saved?.first ?: (if (full) track else model.track(source, targetId)) ?: continue
            val index = requested.takeIf { it in target.episodes.indices } ?: 0
            val resolved = saved?.second ?: model.preview(target, index) ?: continue
            val stream = resolved.second
            preload[targetId to index] = target to resolved
            if (offset == 0) {
                player.setPreloadConfiguration(ExoPlayer.PreloadConfiguration(8_000_000L))
                player.addMediaSource(model.mediaSource(stream))
            }
            if (!full && saved == null) launch {
                ShortPlayFrameStore.ensure(context.applicationContext, stream.url, stream.headers, source, targetId)
            }
        }
    }
    val move by rememberUpdatedState<(Int) -> Unit> { step(it) }
    val warm by rememberUpdatedState<(Movie.Video?) -> Unit> { video ->
        DramaCoverCache.prefetch(context, listOf(video?.pic))
    }
    ShortPlayScreen(
        container = view,
        state = ShortPlayUiState(title = current?.name.orEmpty(), episode = episode + 1,
            episodeCount = track?.episodes?.size ?: 0, desc = track?.info?.des ?: current?.des.orEmpty(),
            playing = !paused && ready, buffering = !ready && error.isEmpty() && (loading || current != null),
            positionMs = elapsed, durationMs = length, collected = collected, ready = ready,
            coverUrl = current?.pic.orEmpty(), error = if (current == null && !loading) site.name.orEmpty() + " · " + stringResource(R.string.short_play_empty) else error),
        categories = choices, category = category, categoryLoading = loading, onClose = back,
        onTogglePlay = { if (player.playbackState == Player.STATE_ENDED) player.seekTo(0); paused = !paused },
        onCategoryChange = { category = it }, onNext = { move(1) }, onPrevious = { move(-1) },
        onRetry = { if (current == null) retry++ else attempt++ }, onWarm = { warm(it) },
        onWatchFull = { full = true }, onOpenEpisodes = { sheet = true }, onExitFullMode = { full = false },
        playSpeed = SPEED_OPTIONS[speed], onSpeedClick = {
            speed = (speed + 1) % SPEED_OPTIONS.size
            player.setPlaybackSpeed(SPEED_OPTIONS[speed])
        }, clearScreen = clear, onToggleClear = { clear = !clear },
        onOpenDetail = { current?.let { context.jumpToDetail(it.id, source, it.name, it.pic) } },
        fullMode = full, picking = picking, onOpenSourcePanel = choose, onCollect = { toggleCollect() },
        currentVideo = current, nextVideo = next, previousVideo = prev, sourceKey = source,
        storageMissing = false, onGrantStorage = {}, fullPlayer = fullscreen, landscapeVideo = ratio > 1f,
        videoAspect = ratio, onEnterLandscape = { fullscreen = true },
        onSeek = { player.seekTo(it) }, onCategoryBarHeight = {}
    )
    if (sheet) ShortPlayEpisodeSheet(
        titles = track?.episodes.orEmpty().mapIndexed { i, e -> e.name.orEmpty().ifBlank { (i + 1).toString() } },
        current = episode, vodName = current?.name.orEmpty(), cover = current?.pic.orEmpty(),
        desc = track?.info?.des.orEmpty(), collected = collected, onToggleCollect = { toggleCollect() },
        closeRequest = sheetClose, onPick = { episode = it; paused = false }, onDismiss = { sheet = false }
    )
}
