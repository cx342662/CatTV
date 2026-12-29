package com.github.avbox.osc.ui

import android.content.Context
import androidx.lifecycle.lifecycleScope
import android.content.Intent
import com.github.avbox.osc.ui.WindowSize
import android.app.PictureInPictureParams
import android.os.Build
import android.util.Rational
import android.graphics.Rect
import android.content.res.Configuration
import android.net.Uri
import android.os.Looper
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.compose.setContent
import com.github.avbox.osc.ui.theme.enableTransparentEdgeToEdge
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModelProvider
import com.github.avbox.osc.R
import com.github.avbox.osc.ui.base.BaseActivity
import com.github.avbox.osc.ui.components.SheetHostScaffold
import com.github.avbox.osc.player.PageHost
import com.github.avbox.osc.player.PhonePlaybackRotation
import com.github.avbox.osc.player.PlaybackController
import com.github.avbox.osc.player.PlaybackService
import com.github.avbox.osc.player.VideoOrientation
import com.github.avbox.osc.player.engine.MediaSources
import com.github.avbox.osc.player.core.PlayState
import com.github.avbox.osc.ui.player.PlayContainer
import com.github.avbox.osc.ui.settings.UiSettingsState
import com.github.avbox.osc.ui.theme.AVBoxTheme
import com.github.avbox.osc.ui.theme.AppThemeState
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.PermissionHelper
import com.github.avbox.osc.util.SpiderStorageNotice
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.launch

private const val SYSBAR_APPEARANCE_REASSERT_DELAY_MS = 400L

class DetailActivity : BaseActivity(), PageHost {

    internal val playbackMetadata get() = vm.tmdbDetail

    private val vm: DetailViewModel by lazy {
        ViewModelProvider(this)[DetailViewModel::class.java]
    }

    var playContainer: PlayContainer? by mutableStateOf<PlayContainer?>(null)
        private set
    private var appliedFullscreen = false
    private var pendingEpisodeSync = false
    private var enteringPictureInPicture = false
    private var wasInPictureInPicture = false
    var isPictureInPictureUi by mutableStateOf(false)
        private set

    private val localSubtitlePicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) playContainer?.onLocalSubtitlePicked(uri)
    }

    override fun launchLocalSubtitlePicker() {
        try {
            SpiderStorageNotice.suppress()
            localSubtitlePicker.launch(arrayOf("*/*"))
        } catch (e: Exception) {
            Toast.makeText(this, getString(R.string.toast_file_picker_unavailable), Toast.LENGTH_SHORT).show()
        }
    }

    override fun shouldRefreshAutoSize(): Boolean = true

    override fun hideSysBar() {
        if (vm.fullScreen.value) super.hideSysBar()
    }

    override fun keepStatusBarHidden(): Boolean = vm.fullScreen.value

    private var statusBarIconsLight = false

    fun setStatusBarIconsLight(light: Boolean) {
        if (statusBarIconsLight == light) return
        statusBarIconsLight = light
        applyStatusBarAppearance()
    }

    private fun applyStatusBarAppearance() {
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = statusBarIconsLight
            isAppearanceLightNavigationBars = !AppThemeState.isDark(systemDark)
        }
    }

    override fun init() {
        enableTransparentEdgeToEdge()
        applyStatusBarAppearance()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val container = playContainer
                vm.audioCheck.value?.let {
                    vm.finishAudioCheck(it, showVideo = false)
                    container?.stopForExitFullscreen()
                    return
                }
                if (vm.enteringFullscreen.value) {
                    vm.cancelEntrySlide()
                    if (!vm.inlinePlayback.value) container?.stopForExitFullscreen()
                    return
                }
                if (vm.exitingFullscreen.value) return
                if (vm.fullScreen.value) {
                    val keepPlaying = container?.hasClaimedPlayback() == true &&
                        WindowSize.shouldLockPortrait(resources.configuration.smallestScreenWidthDp)
                    if (keepPlaying) {
                        container?.uiState()?.clearOverlays()
                    } else {
                        if (container?.onBackPressed() == true) return
                        container?.stopForExitFullscreen()
                    }
                    vm.onFullScreenToggleRequested(false, playbackFacts(), keepPlaying = keepPlaying)
                    if (!keepPlaying) container?.hideTipOnUiThread()
                } else {
                    if (vm.inlinePlayback.value) {
                        if (container?.onBackPressed() == true) return
                        container?.stopForExitFullscreen()
                        rotation.reset()
                        vm.closeInlinePlayback()
                        return
                    }
                    if (tryAutomaticPictureInPicture(moveToHome = true)) return
                    if (vm.backToPreviousTarget()) {
                        pendingEpisodeSync = false
                        return
                    }
                    container?.setPlayTitle(false)
                    container?.setExitingPreview(true)
                    finish()
                }
            }
        })
        vm.initFromIntent(intent)
        if (vm.backgroundPlaybackRestored) ensurePlayContainer().adoptBackgroundSession()
        findViewById<androidx.compose.ui.platform.ComposeView>(R.id.compose_view).setContent {
            AVBoxTheme(manageStatusBarIcons = false) {
                SheetHostScaffold {
                    DetailScreen(activity = this, vm = vm)
                    if (timerSheetOpen.value) {
                        PlaybackStopTimerSheet(
                            onDismiss = { timerSheetOpen.value = false },
                            onApply = { minutes ->
                                PlaybackService.engine(this).setStopTimer(minutes)
                                timerSheetOpen.value = false
                            },
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        rotation.reset()
        setIntent(intent)
        pendingEpisodeSync = false
        vm.onFullScreenToggleRequested(false, playbackFacts())
        vm.dismissEpisodeSheet()
        playContainer?.cancelCastWait()
        playContainer?.endCastPrepare()
        playContainer?.uiState()?.clearOverlays()
        playContainer?.hideTipOnUiThread()
        vm.pushTargetFromIntent(intent)
    }

    fun ensurePlayContainer(): PlayContainer {
        if (playContainer == null) {
            playContainer = PlayContainer(this, ::enterVodPictureInPicture).also {
                it.pageHostRef = this
                it.setPreviewMode(true)
                it.qualitySelectedListener = PlayContainer.OnQualitySelectedListener { position -> vm.onQualitySelectionAccepted(position) }
            }
        }
        if (appliedFullscreen && playContainer?.videoSizeReadyListener == null) configureFullscreenOrientation()
        return requireNotNull(playContainer) { "play container not created" }
    }

    fun preheatWebView() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            runOnUiThread { preheatWebView() }
            return
        }
        if (!webViewPreheated.compareAndSet(false, true)) return
        val startedAt = System.nanoTime()
        try {
            WebView(this).destroy()
            AppLog.i("echo-webview-prewarm: " + (System.nanoTime() - startedAt) / 1_000_000L + "ms")
        } catch (th: Throwable) {
            AppLog.e("DetailActivity", th)
        }
    }

    fun playbackFacts(): DetailPlaybackFacts = DetailPlaybackFacts(
        landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE,
    )

    private fun releasePlayContainer() {
        playContainer?.hostDestroy()
        playContainer = null
    }

    override fun context(): Context = this

    override fun isPageAlive(): Boolean = !isFinishing && !isDestroyed

    override fun runOnUi(action: Runnable) {
        if (isPageAlive()) runOnUiThread(action)
    }

    override fun toast(text: CharSequence) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    override fun requestNotificationPermission() {
        PermissionHelper.requestNotificationIfNeeded(this)
    }

    override fun onPlaybackLinesExhausted(): Boolean = startDetailFallbackAfterLinesExhausted()

    override fun showEpisodeSheet() {
        if (vm.vodInfo != null) vm.showEpisodeSheet()
    }

    fun playCurrent() {
        val container = ensurePlayContainer()
        container.cancelCastWait()
        container.endCastPrepare()
        container.clearCastAbort()
        val session = vm.preparePlaySession()
        if (session == null) {
            container.clearSourceSwitchTip()
            return
        }
        container.setData(session)
    }

    fun ensurePlaying(): PlayContainer {
        val container = ensurePlayContainer()
        if (!engineOwnsDetailContent()) {
            playCurrent()
        } else {
            container.ensurePlaybackActive()
        }
        return container
    }

    private fun engineOwnsDetailContent(): Boolean {
        val engine = PlaybackService.peek() ?: return false
        if (engine.isReleased() || engine.isLiveMode()) return false
        val info = vm.vodInfo ?: return false
        val session = engine.controller().currentSession() ?: return false
        return session.matchesVideo(vm.sourceKey.ifBlank { info.sourceKey.orEmpty() }, info.id)
    }

    fun openCast() {
        val container = ensurePlayContainer()
        container.cancelCastWait()
        container.beginCastPrepare()
        val session = vm.preparePlaySession()
        if (session == null) {
            container.endCastPrepare()
            Toast.makeText(this, getString(R.string.toast_no_cast_url), Toast.LENGTH_SHORT).show()
            return
        }
        container.setData(session)
        container.beginCastWait()
    }

    fun musicPlaybackDetected(): Boolean {
        if (!UiSettingsState.config.musicAutoOpenPage) return false
        val container = playContainer ?: return false
        val engine = PlaybackService.peek() ?: return false
        if (engine.isReleased() || engine.attachedPage() !== container) return false
        val state = engine.player().playState
        val accepted = state == PlayState.PREPARING ||
            state == PlayState.PREPARED ||
            state == PlayState.BUFFERING ||
            state == PlayState.BUFFERED ||
            state == PlayState.PLAYING
        return accepted && engineOwnsDetailContent() && isAudioContent()
    }

    fun isAudioContent(): Boolean {
        val controller = PlaybackService.peek()?.controller() ?: return false
        val url = controller.webPlayUrl()
        if (url == null && playContainer?.ownsEngineContent() != true) return false
        return PlaybackController.looksLikeAudioUrl(url) || controller.isAudioOnlyContent()
    }

    fun openMusicPlayer() {
        if (vm.vodInfo == null) {
            Toast.makeText(this, getString(R.string.detail_content_not_ready), Toast.LENGTH_SHORT).show()
            return
        }
        if (isIsoPlayback()) {
            Toast.makeText(this, getString(R.string.player_iso_music_unsupported), Toast.LENGTH_SHORT).show()
            return
        }
        // 先按纯音频启动，避免详情页这一帧就把视频解码器建起来（交接后无法回收）。
        prepareAudioOnlyForMusicPage()
        ensurePlaying()
        if (!handOffToMusicPlayer()) {
            Toast.makeText(this, getString(R.string.detail_no_playable_content), Toast.LENGTH_SHORT).show()
        }
    }

    private fun isIsoPlayback(): Boolean {
        val controller = PlaybackService.peek()?.controller() ?: return false
        if (!engineOwnsDetailContent()) return false
        return MediaSources.isoHeaders(controller.webHeaderMap()) || controller.isIsoEscalated()
    }

    private fun prepareAudioOnlyForMusicPage() {
        PlaybackService.peek()?.controller()?.setMusicAudioOnly(true)
    }

    private fun restoreVideoAfterMusicPage() {
        PlaybackService.peek()?.controller()?.setMusicAudioOnly(false)
    }

    fun handOffToMusicPlayer(): Boolean {
        val container = playContainer ?: run {
            restoreVideoAfterMusicPage()
            return false
        }
        if (!engineOwnsDetailContent()) {
            restoreVideoAfterMusicPage()
            return false
        }
        prepareAudioOnlyForMusicPage()
        val keepDetailPage = !isAudioContent()
        container.setExitingPreview(true)
        container.handOverToNextPage()
        MusicPlayerActivity.start(this, vm.firstsourceKey)
        if (keepDetailPage) pendingEpisodeSync = true else finish()
        return true
    }

    private fun syncEpisodeAfterMusicPage() {
        if (!pendingEpisodeSync) return
        pendingEpisodeSync = false
        vm.syncEpisodeAfterMusicReturn()
    }

    fun shareCurrentFeature() {
        val info = vm.vodInfo ?: return
        val text = listOfNotNull(info.name, info.year.takeIf { it > 0 }?.toString()).joinToString(" · ")
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text), null))
    }

    private val timerSheetOpen = androidx.compose.runtime.mutableStateOf(false)

    fun showPlaybackStopTimer() {
        timerSheetOpen.value = true
    }

    fun requestDetailPip() {
        ensurePlaying()
        if (engineOwnsDetailContent()) enterVodPictureInPicture()
        else toast(getString(R.string.detail_no_playable_content))
    }

    fun expandInlinePlayer() {
        vm.onFullScreenToggleRequested(true, playbackFacts())
        if (vm.fullScreen.value) applyFullscreen(true)
    }

    fun applyFullscreen(full: Boolean) {
        if (appliedFullscreen == full) return
        appliedFullscreen = full
        if (full) {
            configureFullscreenOrientation()
            hideSysBar()
        } else {
            rotation.leaveFullscreen(playbackFacts().landscape)
            playContainer?.videoSizeReadyListener = null
            requestedOrientation = orientationPolicyValue()
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.show(WindowInsetsCompat.Type.navigationBars())
            applyHideStatusBarPref()
            applyStatusBarAppearance()
            window.decorView.postDelayed({
                if (!isFinishing && !isDestroyed) applyStatusBarAppearance()
            }, SYSBAR_APPEARANCE_REASSERT_DELAY_MS)
        }
        syncFullBoxSideEffects()
    }

    private fun configureFullscreenOrientation() {
        val settings = com.github.avbox.osc.player.state.PlaybackSettingsState.config
        val mode = VideoOrientation.entryMode(
            phone = WindowSize.shouldLockPortrait(resources.configuration.smallestScreenWidthDp),
            followDevice = settings.followDeviceFullscreen || rotation.shouldResumeFollowing(),
            shortDrama = settings.shortDramaMode,
        )
        rotation.enterFullscreen(mode == VideoOrientation.Mode.Device)
        val container = playContainer
        val portrait = container?.takeIf { it.hasVideoSize() }?.isPortraitVideo()
        fun requestDirection(target: Int) {
            if (appliedFullscreen && playContainer === container && !isInPictureInPictureMode &&
                !enteringPictureInPicture && requestedOrientation != target
            ) requestedOrientation = target
        }
        container?.watchVideoOrientation(mode, ::requestDirection)
        requestDirection(VideoOrientation.initialFullscreen(mode, portrait))
    }

    override fun applyOrientationPolicy() {
        if (!appliedFullscreen && !isInPictureInPictureMode && !enteringPictureInPicture) {
            super.applyOrientationPolicy()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        settleRotationAfterExit()
    }

    fun settleRotationAfterExit() {
        if (!vm.rotating.value) return
        vm.settleRotation()
        syncFullBoxSideEffects()
    }

    fun setPlayerTouchBlocked(blocked: Boolean) {
        playContainer?.touchBlocked = blocked
    }

    fun isFullBox(): Boolean {
        val landNow = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        return DetailFullScreenFrame.playerFullScreen(vm.rotating.value, vm.fullScreen.value, landNow)
    }

    private fun syncFullBoxSideEffects() {
        playContainer?.setPreviewMode(!isFullBox())
    }

    fun startDetailFallbackAfterLinesExhausted(): Boolean = vm.startFallbackAfterLinesExhausted()

    private var swipeFullscreenStartX = 0f
    private var swipeFullscreenStartY = 0f
    private var swipeFullscreenTracking = false
    private var swipeFullscreenConsumed = false

    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        when (event.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                swipeFullscreenConsumed = false
                swipeFullscreenTracking = vm.inlinePlayback.value && !isFullBox() && !isInPictureInPictureMode && com.github.avbox.osc.player.state.PlaybackSettingsState.config.swipeDownFullscreen
                swipeFullscreenStartX = event.x
                swipeFullscreenStartY = event.y
            }
            android.view.MotionEvent.ACTION_POINTER_DOWN -> swipeFullscreenTracking = false
            android.view.MotionEvent.ACTION_MOVE -> if (swipeFullscreenTracking) {
                val dx = kotlin.math.abs(event.x - swipeFullscreenStartX)
                val dy = event.y - swipeFullscreenStartY
                val threshold = 72f * resources.displayMetrics.density
                if (dx > threshold || dy < -threshold) swipeFullscreenTracking = false
                else if (dy > threshold && dy > dx * 1.5f) {
                    swipeFullscreenTracking = false
                    swipeFullscreenConsumed = true
                    val cancel = android.view.MotionEvent.obtain(event)
                    cancel.action = android.view.MotionEvent.ACTION_CANCEL
                    try { super.dispatchTouchEvent(cancel) } finally { cancel.recycle() }
                    expandInlinePlayer()
                    return true
                }
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                swipeFullscreenTracking = false
                if (swipeFullscreenConsumed) {
                    swipeFullscreenConsumed = false
                    return true
                }
            }
        }
        if (swipeFullscreenConsumed) return true
        return super.dispatchTouchEvent(event)
    }

    private val rotation = PhonePlaybackRotation()
    internal val phoneFullscreenRotation: PhonePlaybackRotation?
        get() = rotation.takeIf { appliedFullscreen && WindowSize.shouldLockPortrait(resources.configuration.smallestScreenWidthDp) }

    internal var phoneTilt by mutableStateOf<PhonePlaybackRotation.Tilt?>(null)
        private set

    internal fun applyPhoneTilt(tilt: PhonePlaybackRotation.Tilt) {
        if (phoneTilt != tilt || isFinishing || isDestroyed || isInPictureInPictureMode ||
            isPictureInPictureUi || enteringPictureInPicture || vm.rotating.value ||
            vm.enteringFullscreen.value || vm.exitingFullscreen.value ||
            !WindowSize.shouldLockPortrait(resources.configuration.smallestScreenWidthDp)) return
        val container = playContainer ?: return
        if (container.uiState().locked || appliedFullscreen != vm.fullScreen.value) return
        val action = rotation.onTilt(tilt, appliedFullscreen, vm.inlinePlayback.value,
            com.github.avbox.osc.player.state.PlaybackSettingsState.config.rotateAutoFullscreen)
        when (action) {
            PhonePlaybackRotation.Action.Collapse -> {
                container.uiState().clearOverlays()
                vm.onFullScreenToggleRequested(false, playbackFacts(), keepPlaying = true)
            }
            PhonePlaybackRotation.Action.Expand -> expandInlinePlayer()
            null -> Unit
        }
    }

    private val fullscreenOrientationListener by lazy {
        object : android.view.OrientationEventListener(this) {
            override fun onOrientationChanged(orientation: Int) {
                phoneTilt = PhonePlaybackRotation.tilt(orientation)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (fullscreenOrientationListener.canDetectOrientation()) fullscreenOrientationListener.enable()
        applyStatusBarAppearance()
        if (isInPictureInPictureMode) return
        wasInPictureInPicture = false
        playContainer?.hostResume()
        vm.refreshDoubanRating()
        syncEpisodeAfterMusicPage()
        val container = playContainer ?: return
        vm.applyPlaybackEntry(
            DetailPlaybackEntry.MusicReturn,
            resumable = container.hasClaimedPlayback() && !container.ownsEngineContent() && container.isPlaybackActive(),
        )
    }

    override fun onPause() {
        fullscreenOrientationListener.disable()
        phoneTilt = null
        if (!isInPictureInPictureMode && !enteringPictureInPicture) {
            playContainer?.hostPause()
        }
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        if (wasInPictureInPicture || isInPictureInPictureMode) {
            wasInPictureInPicture = false
            playContainer?.cancelCastWait()
            releasePlayContainer()
            finish()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        applyPictureInPictureUi(isInPictureInPictureMode)
        enteringPictureInPicture = false
        if (isInPictureInPictureMode) wasInPictureInPicture = true
        else applyStatusBarAppearance()
    }

    private fun applyPictureInPictureUi(enabled: Boolean) {
        isPictureInPictureUi = enabled
        playContainer?.setPictureInPictureMode(enabled)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        tryAutomaticPictureInPicture(moveToHome = false)
    }

    private fun tryAutomaticPictureInPicture(moveToHome: Boolean): Boolean {
        if (!com.github.avbox.osc.player.state.PlaybackSettingsState.config.autoExitPip) return false
        if (vm.audioCheck.value != null) return false
        val playing = playContainer?.let { !it.previewExiting && it.ownsEngineContent() && it.isPlaybackActive() } == true
        return playing && requestPictureInPicture(moveToHome, automatic = true)
    }

    fun enterVodPictureInPicture() {
        requestPictureInPicture(moveToHome = true, automatic = false)
    }

    private fun requestPictureInPicture(moveToHome: Boolean, automatic: Boolean): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            if (!automatic) Toast.makeText(this, "当前 Android 版本不支持画中画", Toast.LENGTH_SHORT).show()
            return false
        }
        if (!packageManager.hasSystemFeature("android.software.picture_in_picture")) {
            if (!automatic) Toast.makeText(this, "当前设备不支持画中画", Toast.LENGTH_SHORT).show()
            return false
        }
        if (isInPictureInPictureMode || enteringPictureInPicture) return false
        // Standard video PiP uses a conventional 16:9 video window, not the app page ratio.
        val sourceRect = Rect()
        val sourceView = playContainer
        val hasSourceRect = sourceView?.getGlobalVisibleRect(sourceRect) == true && !sourceRect.isEmpty
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(16, 9))
        if (hasSourceRect) builder.setSourceRectHint(sourceRect)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) builder.setSeamlessResizeEnabled(true)
        val params = builder.build()
        enteringPictureInPicture = true
        applyPictureInPictureUi(true)
        val entered = try {
            enterPictureInPictureMode(params)
        } catch (error: IllegalStateException) {
            AppLog.e("DetailActivity", error)
            false
        }
        if (entered) {
            if (moveToHome) showHomeBehindPictureInPicture()
        } else {
            enteringPictureInPicture = false
            applyPictureInPictureUi(false)
            if (!automatic) Toast.makeText(this, "无法进入画中画模式", Toast.LENGTH_SHORT).show()
        }
        return entered
    }

    override fun onDestroy() {
        playContainer?.cancelCastWait()
        releasePlayContainer()
        vm.destroyEngine()
        super.onDestroy()
    }

    companion object {
        private val webViewPreheated = AtomicBoolean(false)
    }
    internal fun detailParseChoices(): List<String> =
        com.github.avbox.osc.api.ApiConfig.get().parseBeanList.map { it.name.orEmpty() }

    internal fun selectDetailParse(position: Int) {
        val controller = playContainer?.playerController as? com.github.avbox.osc.player.controller.VideoPlayerController ?: return
        controller.actions.onParseSelected(position)
    }
}
