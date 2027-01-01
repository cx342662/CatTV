package com.github.avbox.osc.ui.page

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.R
import com.github.avbox.osc.player.BasePlayerView
import com.github.avbox.osc.player.PlaybackService
import com.github.avbox.osc.player.controller.PlayerTextFormat
import com.github.avbox.osc.player.effect.anime4k.Anime4kTier
import com.github.avbox.osc.player.state.PlaybackSettingsState
import com.github.avbox.osc.player.state.PlayerLogoPosition
import com.github.avbox.osc.player.state.openingDurations
import com.github.avbox.osc.player.state.OpeningStyle
import com.github.avbox.osc.player.thirdparty.PlayerCatalog
import com.github.avbox.osc.ui.WindowSize
import com.github.avbox.osc.ui.components.AVBoxAlertDialog
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.LocalSheetDismiss
import com.github.avbox.osc.ui.components.LocalSheetDismissThen
import com.github.avbox.osc.ui.components.SettingsCard
import com.github.avbox.osc.ui.components.SettingsCardPosition
import com.github.avbox.osc.ui.components.SettingsGroup
import com.github.avbox.osc.ui.components.SettingsOptionMenuRow
import com.github.avbox.osc.ui.components.SettingsRow
import com.github.avbox.osc.ui.components.SettingsSliderRow
import com.github.avbox.osc.ui.components.SettingsSwitchRow
import com.github.avbox.osc.ui.components.TopBarActionBox
import com.github.avbox.osc.ui.settings.UiSettingsState
import kotlin.math.roundToInt

private const val DecodeHard = "硬解码" // i18n: keep
private const val DecodeSoft = "软解码" // i18n: keep

@Composable
fun PlaySettingsScreen(onNavigateBack: () -> Unit) {
    val listState = rememberScrollState()
    AppTopBarScaffold(
        titleContent = {
            Text(
                text = stringResource(R.string.settings_play),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        navigationIcon = {
            TopBarActionBox(R.drawable.ic_arrow_left, stringResource(R.string.common_back), onClick = onNavigateBack)
        },
    ) { topPad, _ ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(listState)
                .padding(horizontal = 16.dp)
                .padding(bottom = 8.dp),
        ) {
            Spacer(Modifier.height(topPad + 8.dp))

            PlayControls(-1)
            Spacer(Modifier.height(64.dp))
        }
    }


}

@Composable
internal fun PlayControls(section: Int) {
    val config = PlaybackSettingsState.config
    val context = LocalContext.current
    var showPrewarmWarning by remember { mutableStateOf(false) }
    var sliderPreloadDuration by remember(config.preloadDuration) { mutableStateOf(config.preloadDuration) }
    var sliderCacheSize by remember(config.exoCacheSizeMb) { mutableStateOf(config.exoCacheSizeMb) }

    if (section == 3 || section == -1) {
            val playerTypes = PlayerCatalog.all().sortedDescending()
            val currentPlayType = if (playerTypes.contains(config.playType)) config.playType else 2
            if (currentPlayType == 3) SettingsGroup(title = stringResource(R.string.player_mpv)) {
                val decode by com.github.avbox.osc.util.MpvSettings.decode.collectAsState()
                val cache by com.github.avbox.osc.util.MpvSettings.cache.collectAsState()
                val automatic = stringResource(R.string.player_direction_auto)
                val decoderLabels = listOf(stringResource(R.string.mpv_decode_compatible), stringResource(R.string.mpv_decode_direct), stringResource(R.string.mpv_decode_software), automatic)
                val decoderIndex = com.github.avbox.osc.util.MpvSettings.decoders.indexOf(decode).coerceAtLeast(0)
                SettingsCard(SettingsCardPosition.FIRST) {
                    SettingsOptionMenuRow(
                        title = stringResource(R.string.mpv_decode),
                        options = decoderLabels,
                        valueText = decoderLabels[decoderIndex],
                        selectedIndex = decoderIndex,
                        onSelect = com.github.avbox.osc.util.MpvSettings::selectDecoder,
                    )
                }
                SettingsCard(SettingsCardPosition.LAST) {
                    SettingsOptionMenuRow(
                        title = stringResource(R.string.mpv_cache),
                        valueText = if (cache == 0) automatic else "$cache MB",
                        options = com.github.avbox.osc.util.MpvSettings.caches.map { if (it == 0) automatic else "$it MB" },
                        selectedIndex = com.github.avbox.osc.util.MpvSettings.caches.indexOf(cache).coerceAtLeast(0),
                        onSelect = com.github.avbox.osc.util.MpvSettings::selectCache,
                    )
                }
                Text(stringResource(R.string.mpv_settings_next_play), style = MaterialTheme.typography.bodySmall)
            }
            SettingsGroup(title = stringResource(R.string.settings_group_play_picture)) {
                SettingsCard(SettingsCardPosition.FIRST) {
                    SettingsOptionMenuRow(
                        title = stringResource(R.string.settings_play_kernel),
                        leadingIconRes = R.drawable.ic_play_kernel,
                        valueText = PlayerCatalog.name(currentPlayType),
                        options = playerTypes.map { PlayerCatalog.name(it) },
                        selectedIndex = playerTypes.indexOf(currentPlayType).coerceAtLeast(0),
                        onSelect = { idx -> PlaybackSettingsState.playType = playerTypes[idx] },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsOptionMenuRow(
                        title = stringResource(R.string.settings_play_render),
                        leadingIconRes = R.drawable.ic_play_render,
                        valueText = PlayerTextFormat.renderName(config.playRender),
                        options = listOf("SurfaceView", "TextureView"),
                        selectedIndex = 1 - config.playRender,
                        onSelect = { idx ->
                            val render = 1 - idx
                            if (render == 0 && config.playTunnel) PlaybackSettingsState.playTunnel = false
                            PlaybackSettingsState.playRender = render
                        },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    val scales = listOf(
                        com.github.avbox.osc.player.host.RenderMeasure.SCALE_AUTO to stringResource(R.string.player_scale_auto),
                        BasePlayerView.SCREEN_SCALE_DEFAULT to stringResource(R.string.common_default),
                        BasePlayerView.SCREEN_SCALE_16_9 to "16:9",
                        BasePlayerView.SCREEN_SCALE_4_3 to "4:3",
                        BasePlayerView.SCREEN_SCALE_MATCH_PARENT to stringResource(R.string.player_scale_fill),
                        BasePlayerView.SCREEN_SCALE_ORIGINAL to stringResource(R.string.player_scale_origin),
                        BasePlayerView.SCREEN_SCALE_CENTER_CROP to stringResource(R.string.player_scale_crop),
                        BasePlayerView.SCREEN_SCALE_FIT_HEIGHT to stringResource(R.string.player_scale_height),
                        BasePlayerView.SCREEN_SCALE_FIT_WIDTH to stringResource(R.string.player_scale_width),
                        BasePlayerView.SCREEN_SCALE_1_1 to "1:1",
                        BasePlayerView.SCREEN_SCALE_9_16 to "9:16",
                    )
                    SettingsOptionMenuRow(
                        title = stringResource(R.string.settings_play_scale),
                        leadingIconRes = R.drawable.ic_play_scale,
                        valueText = PlayerTextFormat.scaleName(config.playScale),
                        options = scales.map { it.second },
                        selectedIndex = scales.indexOfFirst { it.first == config.playScale },
                        onSelect = { idx -> PlaybackSettingsState.playScale = scales[idx].first },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    val codec = config.exoDecode
                    val decodeLabels = listOf(
                        stringResource(R.string.player_decode_hard),
                        stringResource(R.string.player_decode_soft),
                    )
                    SettingsOptionMenuRow(
                        title = stringResource(R.string.settings_play_decode),
                        leadingIconRes = R.drawable.ic_play_decode,
                        valueText = when (codec) {
                            DecodeSoft -> decodeLabels[1]
                            DecodeHard -> decodeLabels[0]
                            else -> codec
                        },
                        enabled = currentPlayType == 2,
                        options = decodeLabels,
                        selectedIndex = if (codec == DecodeSoft) 1 else 0,
                        onSelect = { idx -> PlaybackSettingsState.exoDecode = if (idx == 1) DecodeSoft else DecodeHard },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_auto_deinterlace),
                        subtitle = stringResource(R.string.settings_auto_deinterlace_hint),
                        leadingIconRes = R.drawable.ic_play_decode,
                        enabled = currentPlayType == 2 && !config.playTunnel,
                        checked = config.autoDeinterlace,
                        onCheckedChange = { PlaybackSettingsState.autoDeinterlace = it },
                    )
                }
                SettingsCard(SettingsCardPosition.LAST) {
                    val tiers = Anime4kTier.entries
                    val labels = tiers.map { stringResource(it.labelRes) }
                    val selected = tiers.indexOfFirst { it.name == config.anime4kTier }.coerceAtLeast(0)
                    SettingsOptionMenuRow(
                        title = stringResource(R.string.settings_play_anime4k),
                        leadingIconRes = R.drawable.ic_play_anime4k,
                        valueText = labels[selected],
                        enabled = currentPlayType == 2,
                        options = labels,
                        selectedIndex = selected,
                        onSelect = { idx -> PlaybackSettingsState.anime4kTier = tiers[idx].name },
                    )
                }
            }
        SettingsGroup(title = "解码与输出") {
                SettingsCard(SettingsCardPosition.FIRST) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_play_kernel_prewarm),
                        leadingIconRes = R.drawable.ic_play_prewarm,
                        subtitle = stringResource(R.string.settings_play_kernel_prewarm_subtitle),
                        checked = config.kernelPrewarm,
                        onCheckedChange = { checked ->
                            if (checked) {
                                showPrewarmWarning = true
                            } else {
                                PlaybackSettingsState.kernelPrewarm = false
                                PlaybackService.onPrewarmPreferenceChanged(context, false)
                            }
                        },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_play_tunnel),
                        leadingIconRes = R.drawable.ic_play_tunnel,
                        checked = config.playTunnel,
                        onCheckedChange = { checked ->
                            if (checked && config.playRender != 1) PlaybackSettingsState.playRender = 1
                            PlaybackSettingsState.playTunnel = checked
                        },
                    )
                }
        }
            SettingsGroup(title = stringResource(R.string.settings_group_preload_cache)) {
                SettingsCard(SettingsCardPosition.FIRST) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.preload_next_episode),
                        leadingIconRes = R.drawable.ic_preload_next,
                        subtitle = stringResource(R.string.preload_next_episode_subtitle),
                        checked = config.preloadNextEpisode,
                        onCheckedChange = { PlaybackSettingsState.preloadNextEpisode = it },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.seamless_next),
                        leadingIconRes = R.drawable.ic_preload_next,
                        subtitle = stringResource(R.string.seamless_next_hint),
                        checked = config.seamlessNext,
                        onCheckedChange = { PlaybackSettingsState.seamlessNext = it },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSliderRow(
                        title = stringResource(R.string.preload_duration),
                        leadingIconRes = R.drawable.ic_preload_duration,
                        value = sliderPreloadDuration.toFloat(),
                        valueText = "${sliderPreloadDuration}s",
                        valueRange = 20f..120f,
                        steps = 9,
                        onValueChange = { sliderPreloadDuration = ((it - 20) / 10).roundToInt() * 10 + 20 },
                        onValueChangeFinished = {
                            if (sliderPreloadDuration != config.preloadDuration) {
                                PlaybackSettingsState.preloadDuration = sliderPreloadDuration
                            }
                        },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.preload_play_cache),
                        leadingIconRes = R.drawable.ic_play_cache,
                        subtitle = stringResource(R.string.preload_play_cache_subtitle),
                        checked = config.playCache,
                        onCheckedChange = { PlaybackSettingsState.playCache = it },
                    )
                }
                SettingsCard(SettingsCardPosition.LAST) {
                    SettingsSliderRow(
                        title = stringResource(R.string.preload_cache_size),
                        leadingIconRes = R.drawable.ic_cache_size,
                        value = sliderCacheSize.toFloat(),
                        valueText = if (sliderCacheSize >= 1024) "%.1fGB".format(sliderCacheSize / 1024f) else "${sliderCacheSize}MB",
                        valueRange = 128f..4096f,
                        steps = 30,
                        onValueChange = { sliderCacheSize = ((it - 128) / 128).roundToInt() * 128 + 128 },
                        onValueChangeFinished = {
                            if (sliderCacheSize != config.exoCacheSizeMb) {
                                PlaybackSettingsState.exoCacheSizeMb = sliderCacheSize
                            }
                        },
                    )
                }
            }
    }
    if (section == 3 || section == -1) SettingsGroup(title = "ExoPlayer · 下次播放生效") {
        SettingsCard(SettingsCardPosition.FIRST) {
            SettingsSwitchRow(title = "ASS 特效字幕", checked = config.nativeAss,
                onCheckedChange = { PlaybackSettingsState.nativeAss = it })
            if (config.nativeAss) SettingsSwitchRow(title = "libass 兼容模式 · 720p",
                checked = config.assCompat, onCheckedChange = { PlaybackSettingsState.assCompat = it })
        }
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            SettingsCard(SettingsCardPosition.MIDDLE) {
                val modes = listOf("自动适配", "系统默认", "兼容 SDR")
                SettingsOptionMenuRow(title = "HDR 色调映射", options = modes,
                    selectedIndex = config.hdrMode.coerceIn(0, 2), valueText = modes[config.hdrMode.coerceIn(0, 2)],
                    onSelect = { PlaybackSettingsState.hdrMode = it })
            }
        }
        SettingsCard(SettingsCardPosition.LAST) {
            SettingsSwitchRow(title = "智能缓冲", subtitle = "使用默认缓冲倍数时，根据网络和视频码率调整预加载",
                checked = config.smartBuffer, onCheckedChange = { PlaybackSettingsState.smartBuffer = it })
        }
    }
    if (section == 3 || section == -1) {
        AdvancedPlaybackSettings()
        PlaybackDiagnosticsExport()
    }
    if (section == 5 || section == -1) SettingsGroup(title = "音轨") {
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_play_prefer_aac),
                        leadingIconRes = R.drawable.ic_play_aac,
                        checked = config.preferAac,
                        onCheckedChange = { PlaybackSettingsState.preferAac = it },
                    )
                }
    }
    if (section == 4 || section == -1) {
        SettingsGroup(title = "播放行为") {
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    var buttons by rememberSaveable { mutableStateOf(false) }
                    SettingsRow(title = stringResource(R.string.cinema_layout), valueText = "", onClick = { buttons = true })
                    if (buttons) CinemaLayoutPicker(config.cinemaLayout) { buttons = false }
                    var editOpening by rememberSaveable { mutableStateOf(false) }
                    val opening = OpeningStyle.stored(config.posterTransition)
                    SettingsRow(
                        title = stringResource(R.string.film_transition),
                        valueText = stringResource(opening.labelRes()),
                        onClick = { editOpening = true },
                    )
                    if (editOpening) {
                        OpeningPicker(opening, config.posterTransitionMs, dismiss = { editOpening = false }) { style, ms ->
                            PlaybackSettingsState.posterTransition = style.id
                            PlaybackSettingsState.posterTransitionMs = ms
                            editOpening = false
                        }
                    }
                    if (config.posterTransition != 0) {
                        val labels = openingDurations.map { it.toString() + " ms" }
                        val index = openingDurations.indexOf(config.posterTransitionMs).coerceAtLeast(0)
                        SettingsOptionMenuRow(
                            stringResource(R.string.film_duration), labels, index,
                            { PlaybackSettingsState.posterTransitionMs = openingDurations[it] }, valueText = labels[index],
                        )
                    }
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_player_clock),
                        subtitle = stringResource(R.string.settings_player_clock_hint),
                        checked = config.corner.clock,
                        onCheckedChange = { PlaybackSettingsState.updateCorner(config.corner.copy(clock = it)) },
                    )
                    SettingsSwitchRow(
                        title = stringResource(R.string.film_logo_pin),
                        subtitle = stringResource(R.string.film_logo_hint),
                        checked = config.corner.persistentLogo,
                        onCheckedChange = { PlaybackSettingsState.updateCorner(config.corner.copy(persistentLogo = it)) },
                    )
                    if (config.corner.persistentLogo) {
                        val positions = stringArrayResource(R.array.film_logo_positions).toList()
                        SettingsOptionMenuRow(
                            title = stringResource(R.string.film_logo_position),
                            options = positions,
                            selectedIndex = config.corner.logoPosition.id,
                            onSelect = { PlaybackSettingsState.updateCorner(config.corner.copy(logoPosition = PlayerLogoPosition.stored(it))) },
                            valueText = positions[config.corner.logoPosition.id],
                        )
                    }
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_detail_play_fullscreen),
                        leadingIconRes = R.drawable.ic_detail_fullscreen,
                        subtitle = stringResource(R.string.settings_detail_play_fullscreen_hint),
                        checked = config.detailPlayFullscreen,
                        onCheckedChange = { PlaybackSettingsState.detailPlayFullscreen = it },
                    )
                    if (WindowSize.shouldLockPortrait(LocalConfiguration.current.smallestScreenWidthDp)) {
                        SettingsSwitchRow(
                            title = stringResource(R.string.settings_follow_device_fullscreen),
                            leadingIconRes = R.drawable.ic_player_rotate,
                            subtitle = stringResource(R.string.settings_follow_device_fullscreen_hint),
                            checked = config.followDeviceFullscreen,
                            onCheckedChange = { PlaybackSettingsState.followDeviceFullscreen = it },
                        )
                    }
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_swipe_fullscreen),
                        leadingIconRes = R.drawable.ic_detail_fullscreen,
                        subtitle = stringResource(R.string.settings_swipe_fullscreen_hint),
                        checked = config.swipeDownFullscreen,
                        onCheckedChange = { PlaybackSettingsState.swipeDownFullscreen = it },
                    )
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_rotate_fullscreen),
                        leadingIconRes = R.drawable.ic_player_rotate,
                        subtitle = stringResource(R.string.settings_rotate_fullscreen_hint),
                        checked = config.rotateAutoFullscreen,
                        onCheckedChange = { PlaybackSettingsState.rotateAutoFullscreen = it },
                    )
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_short_drama),
                        leadingIconRes = R.drawable.ic_layout_vertical,
                        subtitle = stringResource(R.string.settings_short_drama_hint),
                        checked = config.shortDramaMode,
                        onCheckedChange = { PlaybackSettingsState.shortDramaMode = it },
                    )
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_background_playback),
                        leadingIconRes = R.drawable.ic_background_music_cute,
                        checked = PlaybackSettingsState.config.backgroundPlayback,
                        onCheckedChange = { PlaybackSettingsState.backgroundPlayback = it },
                    )
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_auto_exit_pip),
                        leadingIconRes = R.drawable.ic_auto_pip_cute,
                        checked = config.autoExitPip,
                        onCheckedChange = { PlaybackSettingsState.autoExitPip = it },
                    )
                }
                SettingsCard(SettingsCardPosition.LAST) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_music_page),
                        leadingIconRes = R.drawable.ic_music_page,
                        subtitle = stringResource(R.string.settings_music_page_subtitle),
                        checked = UiSettingsState.config.musicAutoOpenPage,
                        onCheckedChange = { UiSettingsState.musicAutoOpenPage = it },
                    )
                }
            }

            Spacer(Modifier.height(28.dp))

            val smartSkip by com.github.avbox.osc.util.SmartSkipSettings.config.collectAsState()
            SettingsGroup(title = stringResource(R.string.settings_smart_skip)) {
                val rows = listOf(
                    Triple("smart_skip_intro", R.string.settings_smart_skip_intro, smartSkip.intro),
                    Triple("smart_skip_outro", R.string.settings_smart_skip_outro, smartSkip.outro),
                    Triple("smart_skip_auto_intro", R.string.settings_smart_skip_auto_intro, smartSkip.autoIntro),
                    Triple("smart_skip_auto_outro", R.string.settings_smart_skip_auto_outro, smartSkip.autoOutro),
                    Triple("smart_skip_prompts", R.string.settings_smart_skip_prompts, smartSkip.prompts),
                    Triple("smart_skip_tvmaze", R.string.settings_smart_skip_tvmaze, smartSkip.tvmaze),
                )
                rows.forEachIndexed { index, row ->
                    SettingsCard(when (index) { 0 -> SettingsCardPosition.FIRST; rows.lastIndex -> SettingsCardPosition.LAST; else -> SettingsCardPosition.MIDDLE }) {
                        SettingsSwitchRow(
                            title = stringResource(row.second),
                            subtitle = if (row.first == "smart_skip_tvmaze") stringResource(R.string.skip_maze_privacy) else null,
                            leadingIconRes = R.drawable.player_ic_params_time,
                            checked = row.third,
                            onCheckedChange = { com.github.avbox.osc.util.SmartSkipSettings.update(row.first, it) },
                        )
                        if (row.first == "smart_skip_tvmaze") {
                            val uriHandler = LocalUriHandler.current
                            TextButton(onClick = {
                                try {
                                    uriHandler.openUri("https://www.tvmaze.com/api")
                                } catch (_: IllegalArgumentException) {
                                    android.widget.Toast.makeText(context, R.string.skip_browser_missing, android.widget.Toast.LENGTH_SHORT).show()
                                }
                            }) { Text(stringResource(R.string.skip_maze_attribution)) }
                        }
                    }
                }
            }
    }
    if (showPrewarmWarning) {
        AVBoxAlertDialog(
            onDismissRequest = { showPrewarmWarning = false },
            title = { Text(stringResource(R.string.dialog_kernel_prewarm_title)) },
            text = { Text(stringResource(R.string.dialog_kernel_prewarm_message)) },
            dismissButton = {
                val dismiss = LocalSheetDismiss.current
                TextButton(onClick = { dismiss() }) {
                    Text(stringResource(R.string.dialog_kernel_prewarm_cancel))
                }
            },
            confirmButton = {
                val dismissThen = LocalSheetDismissThen.current
                TextButton(onClick = {
                    dismissThen {
                        PlaybackSettingsState.kernelPrewarm = true
                        PlaybackService.onPrewarmPreferenceChanged(context, true)
                        showPrewarmWarning = false
                    }
                }) {
                    Text(stringResource(R.string.dialog_kernel_prewarm_confirm))
                }
            },
        )
    }
}

@Composable
private fun PlaybackDiagnosticsExport() {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    fun save(uri: android.net.Uri?) {
        if (saving) return
        saving = true
        scope.launch {
            try {
                val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        val config = PlaybackSettingsState.config
                        val report = buildString {
                            appendLine("CatTV ${com.github.avbox.osc.BuildConfig.VERSION_NAME} / Android API ${android.os.Build.VERSION.SDK_INT}")
                            appendLine("内核设置 ${config.playType}  智能缓冲 ${config.smartBuffer}  自动换线 ${config.autoSwitchLine}")
                            appendLine("最近 12 条播放事件（本次运行）")
                            appendLine(com.github.avbox.osc.player.PlaybackReport.text().ifBlank { "暂无记录" })
                        }
                        savePlaybackReport(context.contentResolver, uri, report)
                    }.isSuccess
                }
                val message = if (!ok) "保存失败，请检查可用空间" else if (uri == null) "已保存至下载目录" else "诊断已保存"
                android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_LONG).show()
            } finally {
                saving = false
            }
        }
    }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/plain")
    ) { uri -> if (uri != null) save(uri) }
    SettingsGroup(title = "播放故障诊断") {
        SettingsCard(SettingsCardPosition.SINGLE) {
            SettingsRow(title = "导出脱敏诊断", valueText = if (saving) "保存中" else "保存 TXT", onClick = {
                if (android.os.Build.VERSION.SDK_INT >= 29) save(null) else launcher.launch("CatTV-playback.txt")
            })
        }
    }
}

private fun savePlaybackReport(resolver: android.content.ContentResolver, chosen: android.net.Uri?, report: String) {
    if (chosen != null) {
        requireNotNull(resolver.openOutputStream(chosen, "wt")).bufferedWriter().use { it.write(report) }
        return
    }
    check(android.os.Build.VERSION.SDK_INT >= 29)
    val values = android.content.ContentValues().apply {
        put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, "CatTV-playback-${System.currentTimeMillis()}.txt")
        put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/plain")
        put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = requireNotNull(resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
    try {
        requireNotNull(resolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(report) }
        values.clear()
        values.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0)
        check(resolver.update(uri,values,null,null) == 1)
    } catch (error: Exception) {
        resolver.delete(uri,null,null)
        throw error
    }
}
