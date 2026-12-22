@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.github.avbox.osc.ui.page

import android.os.SystemClock
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.clickable
import android.content.ContentResolver
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.github.avbox.osc.data.MobileBackup
import com.github.avbox.osc.util.AppLog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import com.github.avbox.osc.ui.panel
import com.github.avbox.osc.ui.LayoutPreference
import com.github.avbox.osc.ui.HomePosterPreference
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.avbox.osc.R
import com.github.avbox.osc.util.CatTvUpdater
import com.github.avbox.osc.io.FileUtils
import com.github.avbox.osc.net.HttpClients
import com.github.avbox.osc.ui.ConfigManageActivity
import com.github.avbox.osc.ui.PlaySettingsActivity
import com.github.avbox.osc.ui.PreferenceSettingsActivity
import com.github.avbox.osc.ui.ThemeSettingsActivity
import com.github.avbox.osc.ui.components.AVBoxAlertDialog
import com.github.avbox.osc.ui.components.AVBoxBottomSheet
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.LocalSheetDismissThen
import com.github.avbox.osc.ui.components.SettingsCard
import com.github.avbox.osc.ui.components.SettingsCardPosition
import com.github.avbox.osc.ui.components.SettingsGroup
import com.github.avbox.osc.ui.components.SettingsOptionMenuRow
import com.github.avbox.osc.ui.components.SettingsRow
import com.github.avbox.osc.ui.settings.UiSettingsState
import com.github.avbox.osc.util.DefaultConfig
import com.github.avbox.osc.util.HistoryHelper
import com.github.avbox.osc.util.SearchSettingsState
import com.github.avbox.osc.api.TmdbPoster
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val CACHE_SIZE_REFRESH_MIN_INTERVAL_MS = 60_000L

data class SettingsState(
    val cacheSizeText: String = "",
)

class SettingsViewModel : ViewModel() {
    private var cacheSizeText: String = ""
    private var cacheSizeRefreshedAt = 0L

    private val _state = mutableStateOf(loadState())

    init {
        refresh()
    }

    val state: androidx.compose.runtime.State<SettingsState> = _state

    fun refresh() {
        UiSettingsState.reload()
        _state.value = loadState()
        refreshCacheSize()
    }

    fun refreshState() {
        UiSettingsState.reload()
        _state.value = loadState()
    }

    fun refreshCacheSize() {
        cacheSizeRefreshedAt = SystemClock.elapsedRealtime()
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) { cacheSizeText() }
            applyCacheSizeText(text)
        }
    }

    fun refreshCacheSizeIfStale() {
        if (SystemClock.elapsedRealtime() - cacheSizeRefreshedAt < CACHE_SIZE_REFRESH_MIN_INTERVAL_MS) return
        refreshCacheSize()
    }

    fun clearCache(onCleared: () -> Unit = {}) {
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) {
                FileUtils.clearCache()
                TmdbPoster.clearCachedPosters()
                cacheSizeText()
            }
            applyCacheSizeText(text)
            onCleared()
        }
    }

    private fun cacheSizeText(): String =
        FileUtils.formatCacheSize(FileUtils.cacheSize())

    private fun applyCacheSizeText(text: String) {
        if (text != cacheSizeText) {
            cacheSizeText = text
            _state.value = _state.value.copy(cacheSizeText = text)
        }
    }

    private fun loadState(): SettingsState = SettingsState(
        cacheSizeText = cacheSizeText,
    )
}

@Composable
fun SettingsPage(
    vm: SettingsViewModel = viewModel(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
) {
    val navStart = contentPadding.calculateStartPadding(LocalLayoutDirection.current)
    val navBottom = contentPadding.calculateBottomPadding()
    val state by vm.state
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        vm.refreshState()
        vm.refreshCacheSizeIfStale()
    }
    val context = LocalContext.current
    val versionName = remember { DefaultConfig.appVersionName(context) ?: "" }
    var badgeSheet by remember { mutableStateOf(false) }
    var disclaimer by remember { mutableStateOf(false) }
    var aboutSheet by remember { mutableStateOf(false) }
    val updateScope = rememberCoroutineScope()
    var backupBusy by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<MobileBackup.Preview?>(null) }
    fun backupAction(block:suspend ()->String?) {
        if (backupBusy) return
        backupBusy = true
        updateScope.launch {
            try {
                block()?.let { Toast.makeText(context,it,Toast.LENGTH_LONG).show() }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val message=if(error.message=="请升级 CatTV 后再恢复") error.message else context.getString(R.string.backup_failed)
                Toast.makeText(context,message,Toast.LENGTH_LONG).show()
            } finally {
                backupBusy = false
            }
        }
    }
    val exportBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) {
        it?.let { uri -> backupAction {
            val n=MobileBackup.exportPortable { context.contentResolver.openOutputStream(uri,"wt") }
            "通用备份已保存，跳过 $n 条不兼容或可能含凭据的记录"
        } }
    }
    val importBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        it?.let { uri -> backupAction {
            preview=MobileBackup.inspect { context.contentResolver.openInputStream(uri) }
            null
        } }
    }
    preview?.let { file ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest={preview=null},
            title={androidx.compose.material3.Text("合并恢复")},
            text={androidx.compose.material3.Text(file.summary)},
            confirmButton={androidx.compose.material3.TextButton(onClick={
                preview=null
                backupAction { MobileBackup.restore(file);context.getString(R.string.backup_restored) }
            }){androidx.compose.material3.Text("合并恢复")}},
            dismissButton={androidx.compose.material3.TextButton(onClick={preview=null}){androidx.compose.material3.Text("取消")}}
        )
    }

    var updateBusy by remember { mutableStateOf(false) }
    var pendingUpdate by remember { mutableStateOf<CatTvUpdater.UpdateInfo?>(null) }



    CatSettingsHub(versionName, navStart, navBottom) { section ->
        when (section) {
            0 -> ResourceControls()
            1 -> LiveControls()
            2 -> SettingsGroup(title = null) {
                val options = listOf("美国样式", "台湾样式", "不显示")
                val modes = listOf("US", "TW", "OFF")
                com.github.avbox.osc.ui.components.SettingsOptionMenuRow("影视分级标识", options,
                    modes.indexOf(com.github.avbox.osc.ui.AgeBadgeSettings.mode),
                    { com.github.avbox.osc.ui.AgeBadgeSettings.select(modes[it]) },
                    valueText = options[modes.indexOf(com.github.avbox.osc.ui.AgeBadgeSettings.mode).coerceAtLeast(0)])

                com.github.avbox.osc.ui.PlaybackRatingSettings()
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsRow(
                        title = stringResource(R.string.media_badges_title),
                        onClick = { badgeSheet = true },
                    )
                }
            }
            5 -> SubtitleControls()
            6 -> SettingsGroup(title = null) {
            val whiteText by com.github.avbox.osc.util.HomeSettings.whiteText.collectAsState()
            SettingsCard(SettingsCardPosition.SINGLE) {
                com.github.avbox.osc.ui.components.SettingsOptionMenuRow(
                    title = stringResource(R.string.hero_font_color),
                    options = listOf(stringResource(R.string.hero_font_white), stringResource(R.string.hero_font_black)),
                    valueText = stringResource(if (whiteText) R.string.hero_font_white else R.string.hero_font_black),
                    selectedIndex = if (whiteText) 0 else 1,
                    onSelect = { com.github.avbox.osc.util.HomeSettings.setWhiteText(it == 0) },
                )
            }

                val choosing = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsRow(
                        title = "界面布局模式",
                        subtitle = LayoutPreference.labels.getValue(LayoutPreference.mode),
                        iconRes = R.drawable.ic_settings_theme,
                        onClick = { choosing.value = true },
                    )
                }
                if (choosing.value) androidx.compose.material3.AlertDialog(
                    onDismissRequest = { choosing.value = false },
                    title = { androidx.compose.material3.Text("界面布局模式") },
                    text = {
                        Column {
                            LayoutPreference.labels.forEach { (key, label) ->
                                androidx.compose.material3.TextButton(onClick = {
                                    LayoutPreference.select(key)
                                    choosing.value = false
                                }) {
                                    androidx.compose.material3.RadioButton(LayoutPreference.mode == key, null)
                                    androidx.compose.material3.Text("  $label")
                                }
                            }
                        }
                    },
                    confirmButton = {},
                )
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsRow(
                        title = stringResource(R.string.settings_theme),
                        subtitle = stringResource(R.string.settings_theme_subtitle),
                        iconRes = R.drawable.ic_settings_theme,
                        onClick = { ThemeSettingsActivity.start(context) },
                    )
                }
            }
            7 -> {
                HomeDisplayControls()
                SettingsGroup(title = null) {
                val choosingPosters = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsRow(
                        title = "首页海报排列数",
                        subtitle = HomePosterPreference.label(HomePosterPreference.count),
                        iconRes = R.drawable.ic_settings_theme,
                        onClick = { choosingPosters.value = true },
                    )
                }
                if (choosingPosters.value) androidx.compose.material3.AlertDialog(
                    onDismissRequest = { choosingPosters.value = false },
                    title = { androidx.compose.material3.Text("首页海报排列数") },
                    text = {
                        Column {
                            HomePosterPreference.options.forEach { key ->
                                val label = HomePosterPreference.label(key)
                                androidx.compose.material3.TextButton(onClick = {
                                    HomePosterPreference.select(key)
                                    choosingPosters.value = false
                                }) {
                                    androidx.compose.material3.RadioButton(HomePosterPreference.count == key, null)
                                    androidx.compose.material3.Text("  $label")
                                }
                            }
                        }
                    },
                    confirmButton = {},
                )
                SettingsCard(SettingsCardPosition.FIRST) {
                    val uiConfig = UiSettingsState.config
                    SettingsOptionMenuRow(
                        title = stringResource(R.string.settings_default_page),
                        subtitle = stringResource(R.string.settings_default_page_subtitle),
                        iconRes = R.drawable.ic_settings_start,
                        valueText = stringResource(if (uiConfig.defaultLoadLive) R.string.common_live else R.string.common_vod),
                        options = listOf(
                            stringResource(R.string.common_vod),
                            stringResource(R.string.common_live),
                        ),
                        selectedIndex = if (uiConfig.defaultLoadLive) 1 else 0,
                        onSelect = { idx -> UiSettingsState.defaultLoadLive = idx == 1 },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsOptionMenuRow(
                        title = stringResource(R.string.settings_history_limit),
                        subtitle = stringResource(R.string.settings_history_limit_subtitle),
                        iconRes = R.drawable.ic_settings_history,
                        valueText = stringResource(
                            R.string.settings_history_limit_value,
                            HistoryHelper.getHisNum(SearchSettingsState.config.historyNumIndex),
                        ),
                        options = listOf(0, 1, 2).map {
                            stringResource(R.string.settings_history_limit_value, HistoryHelper.getHisNum(it))
                        },
                        selectedIndex = SearchSettingsState.config.historyNumIndex,
                        onSelect = { idx -> SearchSettingsState.historyNumIndex = idx },
                    )
                }
                }
            }
            8 -> {
                CloudBackupSettings(backupBusy) { preview=it }
                SettingsGroup(title = "本地备份") {
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsRow(
                        title = stringResource(R.string.backup_export),
                        subtitle = if(backupBusy) "正在处理…" else "通用备份 · 订阅、历史、进度、收藏和追剧",
                        onClick = { if (!backupBusy) exportBackup.launch("CatTV-Android-"+java.text.SimpleDateFormat("yyyyMMdd-HHmmss",java.util.Locale.ROOT).format(java.util.Date())+".cattvbackup") },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsRow(
                        title = stringResource(R.string.backup_import),
                        subtitle = "支持 .cattvbackup 和旧版 Android JSON",
                        onClick = { if (!backupBusy) importBackup.launch(arrayOf("*/*")) },
                    )
                }
                SettingsCard(SettingsCardPosition.LAST) {
                    SettingsRow(
                        title = "恢复前安全副本",
                        subtitle = "仅保留最近一次，按合并规则读取",
                        onClick = { backupAction { preview=MobileBackup.safetyCopy();null } },
                    )
                }
            }
            }
            9 -> SettingsGroup(title = null) {
                SettingsCard(SettingsCardPosition.LAST) {
                    val uiConfig = UiSettingsState.config
                    SettingsOptionMenuRow(
                        title = "加密 DNS",
                        subtitle = stringResource(R.string.settings_doh_subtitle),
                        iconRes = R.drawable.ic_settings_doh,
                        valueText = if (uiConfig.dohIndex == 0) stringResource(R.string.common_off)
                        else HttpClients.dnsHttpsList.getOrNull(uiConfig.dohIndex)
                            ?: stringResource(R.string.common_off),
                        options = HttpClients.dnsHttpsList.mapIndexed { index, name ->
                            if (index == 0) context.getString(R.string.common_off) else name
                        },
                        selectedIndex = uiConfig.dohIndex,
                        onSelect = { idx -> UiSettingsState.dohIndex = idx },
                    )
                }
            }
            10 -> SettingsGroup(title = null) {
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    var showClearCacheDialog by rememberSaveable { mutableStateOf(false) }
                    SettingsRow(
                        title = stringResource(R.string.settings_clear_cache),
                        subtitle = stringResource(R.string.settings_clear_cache_subtitle),
                        iconRes = R.drawable.ic_delete,
                        valueText = state.cacheSizeText,
                        onClick = { showClearCacheDialog = true },
                    )
                    if (showClearCacheDialog) {
                        val dismissThen = LocalSheetDismissThen.current
                        AVBoxAlertDialog(
                            onDismissRequest = { showClearCacheDialog = false },
                            title = { Text(stringResource(R.string.settings_clear_cache)) },
                            text = { Text(stringResource(R.string.settings_clear_cache_confirm_text)) },
                            dismissButton = {
                                TextButton(onClick = { showClearCacheDialog = false }) {
                                    Text(stringResource(R.string.common_cancel))
                                }
                            },
                            confirmButton = {
                                TextButton(onClick = {
                                    showClearCacheDialog = false
                                    dismissThen {
                                        vm.clearCache {
                                            Toast.makeText(
                                                context,
                                                context.getString(R.string.toast_cache_cleared),
                                                Toast.LENGTH_LONG,
                                            ).show()
                                        }
                                    }
                                }) {
                                    Text(stringResource(R.string.common_confirm))
                                }
                            },
                        )
                    }
                }
            }
            11 -> SettingsGroup(title = null) {
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsRow(
                        title = "运行组件管理",
                        subtitle = "Node.js、QuickJS、Python 与播放组件",
                        iconRes = R.drawable.ic_settings_api,
                        onClick = { context.startActivity(android.content.Intent(context, com.github.avbox.osc.ui.RuntimeActivity::class.java)) },
                    )
                }
            }
            12 -> SettingsGroup(title = null) {
                SettingsCard(SettingsCardPosition.FIRST) {
                    SettingsRow(
                        title = "开源及使用声明",
                        subtitle = "版本 $StatementVersion · 开源出处",
                        iconRes = R.drawable.ic_settings_about,
                        onClick = { disclaimer = true },
                    )
                }
                TextButton({ aboutSheet = true }) { Text("项目主页 · GitHub") }
                SupportEntry()
                SettingsCard(SettingsCardPosition.LAST) {
                    SettingsRow(
                        title = stringResource(R.string.settings_update),
                        subtitle = stringResource(if (updateBusy) R.string.update_check_in_progress else R.string.settings_update_subtitle),
                        enabled = !updateBusy,
                        iconRes = R.drawable.ic_settings_update,
                        onClick = {
                            if (updateBusy) return@SettingsRow
                            updateBusy = true
                            updateScope.launch {
                                try {
                                    val info = CatTvUpdater.checkForUpdate(context)
                                    if (info == null) {
                                        Toast.makeText(context, "当前已经是最新版本，或尚未发布可更新版本", Toast.LENGTH_LONG).show()
                                    } else {
                                        pendingUpdate = info
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    Toast.makeText(context, R.string.update_check_failed, Toast.LENGTH_LONG).show()
                                } finally {
                                    updateBusy = false
                                }
                            }
                        },
                    )
                }
            }
        }
        if (section in 3..5) PlayControls(section)
        if (section in listOf(3, 4, 6, 7)) PreferenceControls(section)
    }
    if (badgeSheet) MediaBadgeSettings { badgeSheet = false }

    if (disclaimer) DisclaimerDialog { disclaimer = false }
    if (aboutSheet) {
        AboutSheet(versionName = versionName, onStatement = { aboutSheet = false; disclaimer = true }, onDismiss = { aboutSheet = false })
    }

    pendingUpdate?.let { UpdatePrompt(it) { pendingUpdate = null } }
}

@Composable
internal fun StartupUpdatePrompt() {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<CatTvUpdater.UpdateInfo?>(null) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (context.packageName != "com.cattv.mobile") return@LaunchedEffect
        val prefs = context.getSharedPreferences("mobile_updates", android.content.Context.MODE_PRIVATE)
        val elapsed = System.currentTimeMillis() - prefs.getLong("last_success", 0L)
        if (elapsed in 0L until 24L * 60 * 60 * 1000) return@LaunchedEffect
        kotlinx.coroutines.delay(2500)
        try {
            pending = CatTvUpdater.checkForUpdate(context)
            prefs.edit().putLong("last_success", System.currentTimeMillis()).apply()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Offline startup should not interrupt browsing.
        }
    }
    pending?.let { UpdatePrompt(it) { pending = null } }
}

@Composable
private fun UpdatePrompt(info: CatTvUpdater.UpdateInfo, dismiss: () -> Unit) {
    val context = LocalContext.current
    val updateScope = rememberCoroutineScope()
    var updateBusy by remember { mutableStateOf(false) }
    var updateProgress by remember { mutableStateOf<Int?>(null) }
    var updateDownloadJob by remember { mutableStateOf<Job?>(null) }
    info.let { update ->
        val progress = updateProgress
        var accelerated by remember(update) { mutableStateOf(true) }
        var currentRoute by remember(update) { mutableStateOf(update.assetUrl) }
        val downloadUrl = if (progress == null) CatTvUpdater.downloadUrls(update.assetUrl, accelerated).first() else currentRoute
        AVBoxAlertDialog(
            onDismissRequest = { dismiss() },
            dismissible = progress == null,
            title = { Text("发现 CatTV 新版本 ${update.versionName}") },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (progress == null) {
                        Text(stringResource(R.string.settings_update_notes), style = MaterialTheme.typography.titleSmall)
                        Text(update.releaseNotes.ifBlank { stringResource(R.string.settings_update_notes_fallback) }, style = MaterialTheme.typography.bodyMedium)
                    } else {
                        Text(
                            if (progress == 100) stringResource(R.string.settings_update_verifying)
                            else stringResource(R.string.settings_update_download_progress, progress),
                        )
                        LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                    }
                    if (progress == null && CatTvUpdater.downloadUrls(update.assetUrl, true).size > 1) {
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Text("使用 gh-proxy.com 加速下载", Modifier.weight(1f))
                            androidx.compose.material3.Switch(checked = accelerated, onCheckedChange = { accelerated = it })
                        }
                    }
                    Text(stringResource(R.string.settings_update_source), style = MaterialTheme.typography.labelLarge)
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Text(downloadUrl, style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = {
                        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("CatTV", downloadUrl))
                        Toast.makeText(context, context.getString(R.string.settings_update_copied), Toast.LENGTH_SHORT).show()
                    }) { Text(stringResource(R.string.settings_update_copy_url)) }
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    if (progress == null) dismiss()
                    else updateDownloadJob?.cancel()
                }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
            confirmButton = {
                if (progress == null) {
                    TextButton(onClick = {
                        if (updateBusy) return@TextButton
                        updateBusy = true
                        updateProgress = 0
                        updateDownloadJob = updateScope.launch {
                            try {
                                CatTvUpdater.downloadAndInstall(context, update, accelerated, { currentRoute = it }) { updateProgress = it }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Toast.makeText(context, "更新失败：${e.message ?: "请稍后重试"}", Toast.LENGTH_LONG).show()
                            } finally {
                                dismiss()
                                updateProgress = null
                                updateDownloadJob = null
                                updateBusy = false
                            }
                        }
                    }) {
                        Text(stringResource(R.string.common_confirm))
                    }
                }
            },
        )
    }

}

@Composable
private fun AboutSheet(versionName: String, onStatement: () -> Unit, onDismiss: () -> Unit) {
    AVBoxBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.settings_about),
        modifier = Modifier.fillMaxHeight(AboutSheetHeightFraction),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
        ) {
            if (versionName.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.settings_about_version, versionName),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
            TextButton(onClick = { uriHandler.openUri("https://github.com/cx342662/CatTV") }) {
                Text("GitHub · cx342662/CatTV")
            }
            TextButton(onClick = onStatement) { Text("CatTV 开源及使用声明 · v$StatementVersion") }
        }
    }
}

private const val AboutSheetHeightFraction = 0.6f


@Composable
fun TextEditDialog(
    title: String,
    initialText: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(initialText) }
    AVBoxAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text(stringResource(R.string.dialog_api_url_hint)) },
            )
        },
        confirmButton = {
            val dismissThen = LocalSheetDismissThen.current
            TextButton(onClick = { dismissThen { onConfirm(text.trim()) } }) {
                Text(stringResource(R.string.common_confirm))
            }
        },
    )
}
