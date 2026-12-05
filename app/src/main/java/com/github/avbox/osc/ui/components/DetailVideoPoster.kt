package com.github.avbox.osc.ui.components

import android.view.LayoutInflater
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.github.avbox.osc.R
import com.github.avbox.osc.ui.DetailViewModel
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.HeroPosterSettings
import kotlinx.coroutines.*

@Composable
internal fun DetailVideoPoster(vm: DetailViewModel, modifier: Modifier, onReady: (Boolean) -> Unit) {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val identity by vm.vodUi.collectAsState()
    val key = identity?.info?.let { listOf(it.sourceKey, it.id, it.playFlag, it.playIndex) }
    val readyCallback by rememberUpdatedState(onReady)
    val muted by HeroPosterSettings.muted.collectAsState()
    val latestMuted by rememberUpdatedState(muted)
    var player by remember(key) { mutableStateOf<ExoPlayer?>(null) }
    LaunchedEffect(player, muted) { player?.volume = if (muted) 0f else 1f }
    LaunchedEffect(vm, key, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay(300)
            repeat(4) {
                val preview = vm.resolveHeroPreview() ?: return@repeatOnLifecycle
                val exo = ExoPlayer.Builder(context)
                    .setMediaSourceFactory(DefaultMediaSourceFactory(context).setDataSourceFactory(vm.heroPreviewDataSource(preview.headers)))
                    .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(2000, 8000, 500, 1000).build())
                    .build()
                var failed = false
                var firstFrame = false
                var start = 0L
                var positioned = false
                exo.addListener(object : Player.Listener {
                    override fun onRenderedFirstFrame() {
                        firstFrame = true
                        readyCallback(true)
                    }
                    override fun onPlayerError(error: PlaybackException) {
                        failed = true
                        readyCallback(false)
                        AppLog.e("HeroPreview", error)
                    }
                    override fun onPlaybackStateChanged(state: Int) {
                        if (state == Player.STATE_READY && !positioned) {
                            positioned = true
                            start = if (exo.duration > 30000 && exo.isCurrentMediaItemSeekable) exo.duration / 2 else 0L
                            if (start > 0) exo.seekTo(start)
                        }
                        if (state == Player.STATE_ENDED && exo.isCurrentMediaItemSeekable) exo.seekTo(start)
                    }
                })
                try {
                    player = exo
                    exo.volume = if (latestMuted) 0f else 1f
                    val mimes = if (preview.url.contains(".m3u8", true)) listOf(MimeTypes.APPLICATION_M3U8)
                        else listOf(null, MimeTypes.APPLICATION_M3U8)
                    for (mime in mimes) {
                        failed = false
                        firstFrame = false
                        positioned = false
                        exo.setMediaItem(MediaItem.Builder().setUri(preview.url).setMimeType(mime).build())
                        exo.prepare()
                        exo.playWhenReady = true
                        withTimeoutOrNull(8000) { while (!firstFrame && !failed) delay(100) }
                        if (!firstFrame || failed) continue
                        while (isActive && !failed) {
                            if (exo.isCurrentMediaItemSeekable && exo.currentPosition >= start + 15000) exo.seekTo(start)
                            delay(300)
                        }
                    }
                    vm.rejectHeroPreview(preview)
                } finally {
                    readyCallback(false)
                    player = null
                    exo.release()
                }
            }
        }
    }
    val current = player
    if (current != null) AndroidView(
        factory = { viewContext ->
            (LayoutInflater.from(viewContext).inflate(R.layout.detail_video_poster, null) as PlayerView).apply { this.player = current }
        },
        update = { it.player = current },
        onRelease = { it.player = null },
        modifier = modifier,
    )
}
