package com.github.avbox.osc.ui.page

import android.content.Intent
import com.github.avbox.osc.BuildConfig
import com.github.avbox.osc.player.motion.MotionProbe
import kotlinx.coroutines.launch
import android.os.Build
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.github.avbox.osc.R
import com.github.avbox.osc.player.engine.iso.IsoSettings
import com.github.avbox.osc.player.state.PlaybackSettingsState
import com.github.avbox.osc.ui.RuntimeActivity
import com.github.avbox.osc.ui.components.SettingsCard
import com.github.avbox.osc.ui.components.SettingsCardPosition
import com.github.avbox.osc.ui.components.SettingsGroup
import com.github.avbox.osc.ui.components.SettingsOptionMenuRow
import com.github.avbox.osc.ui.components.SettingsRow
import com.github.avbox.osc.ui.components.SettingsSwitchRow

@Composable
internal fun AdvancedPlaybackSettings() {
    val context = LocalContext.current
    val config = PlaybackSettingsState.config
    var expanded by rememberSaveable { mutableStateOf(false) }
    SettingsGroup(title = "高级播放") {
        SettingsCard(if (expanded) SettingsCardPosition.FIRST else SettingsCardPosition.SINGLE) {
            SettingsRow("画面、音频与组件", subtitle = "ExoPlayer 设置在重建内核后生效",
                valueText = if (expanded) "收起" else "展开", onClick = { expanded = !expanded })
        }
        if (expanded) {
            if (BuildConfig.MOTION_EXPERIMENT && config.playType == 3 &&
                MotionProbe.eligible(context) && com.github.avbox.osc.util.MpvSettings.decode.collectAsState().value != "mediacodec") {
                MotionOptions()
            }
            SettingsCard(SettingsCardPosition.MIDDLE) {
                SettingsSwitchRow("4K 播放保护", checked = config.uhdRecovery,
                    subtitle = stringResource(if (Build.VERSION.SDK_INT >= 26) R.string.uhd_recovery_description
                        else R.string.uhd_recovery_adaptive_description),
                    onCheckedChange = { PlaybackSettingsState.uhdRecovery = it })
            }
            if (Build.VERSION.SDK_INT >= 30 && config.playRender == 1) {
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSwitchRow("匹配屏幕刷新率", checked = config.seamlessFrameRate,
                        subtitle = "仅请求系统无缝切换，保留影片原始帧率。",
                        onCheckedChange = { PlaybackSettingsState.seamlessFrameRate = it })
                }
            }
            SettingsCard(SettingsCardPosition.MIDDLE) {
                val modes = listOf("自动", "仅 PCM")
                val selected = if (config.pcmOnly) 1 else 0
                SettingsOptionMenuRow("音频输出", options = modes, selectedIndex = selected,
                    valueText = modes[selected], onSelect = { PlaybackSettingsState.pcmOnly = it == 1 },
                    subtitle = if (config.pcmOnly) "关闭编码直通与隧道播放，适合 HDMI 无声时尝试。"
                        else "根据设备与接收端能力自动选择直通或解码输出。")
            }
            var disc by rememberSaveable { mutableStateOf(false) }
            SettingsCard(SettingsCardPosition.MIDDLE) {
                SettingsRow("蓝光镜像", subtitle = "读取未加密镜像中的主影片，不提供原盘菜单。",
                    valueText = if (disc) "收起" else "音轨与字幕", onClick = { disc = !disc })
            }
            if (disc) {
                DiscSwitch("LPCM 音轨", IsoSettings.lpcmEnabled) { IsoSettings.lpcmEnabled = it }
                DiscSwitch("TrueHD 兼容核心音轨", IsoSettings.trueHdCoreEnabled) { IsoSettings.trueHdCoreEnabled = it }
                DiscSwitch("PGS 图形字幕", IsoSettings.pgsEnabled) { IsoSettings.pgsEnabled = it }
            }
            SettingsCard(SettingsCardPosition.LAST) {
                SettingsRow("组件与脚本环境", subtitle = "查看当前版本、占用空间和可选组件",
                    onClick = { context.startActivity(Intent(context, RuntimeActivity::class.java)) })
            }
        }
    }
}

@Composable
private fun DiscSwitch(label: String, initial: Boolean, update: (Boolean) -> Unit) {
    var checked by remember(initial) { mutableStateOf(initial) }
    SettingsCard(SettingsCardPosition.MIDDLE) {
        SettingsSwitchRow(label, checked, onCheckedChange = { update(it); checked = it })
    }
}

@Composable
private fun MotionOptions() {
    val app = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var levels by remember { mutableStateOf(MotionProbe.levels(app)) }
    var selected by remember { mutableIntStateOf(MotionProbe.selected(app)) }
    var running by remember { mutableStateOf(false) }
    var evaluated by remember { mutableStateOf(false) }
    val options = levels.choices()
    SettingsCard(SettingsCardPosition.MIDDLE) {
        SettingsRow("MPV 运动补帧性能检测", subtitle = when {
            running -> "正在测试真实帧处理速度…"
            evaluated && options.size == 1 -> "暂未达标。请关闭省电模式，待设备降温后重试。"
            else -> "在本机短时运行 FFmpeg。重新检测会关闭补帧。"
        }, valueText = if (running) "检测中" else "检测", onClick = {
            if (!running) {
                running = true
                scope.launch {
                    try {
                        levels = MotionProbe.test(app)
                        selected = 0
                        evaluated = true
                    } finally {
                        running = false
                    }
                }
            }
        })
    }
    if (options.size > 1 && !running) {
        val labels = options.map {
            when (it) {
                0 -> "关闭"
                1 -> "自动"
                else -> "$it FPS · 最高 " + levels.height(it) + "p"
            }
        }
        val index = options.indexOf(selected).coerceAtLeast(0)
        SettingsCard(SettingsCardPosition.MIDDLE) {
            SettingsOptionMenuRow("视频补帧（实验）", options = labels, selectedIndex = index,
                valueText = labels[index], subtitle = "仅限常速 SDR 点播，最高输入 1080p。会降低分辨率，过热或卡顿时自动退出。下次播放生效。",
                onSelect = { selected = options[it]; MotionProbe.select(app, selected) })
        }
    }
}
