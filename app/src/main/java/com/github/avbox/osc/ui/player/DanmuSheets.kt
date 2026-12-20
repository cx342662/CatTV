package com.github.avbox.osc.ui.player

import android.content.res.Configuration
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.github.avbox.osc.R
import com.github.avbox.osc.api.DanmakuApi
import com.github.avbox.osc.bean.DanmuSearchResult
import com.github.avbox.osc.player.state.DanmuSearchSheetState
import com.github.avbox.osc.player.state.DanmuSettingSheetState
import com.github.avbox.osc.runtime.node.LogVar
import com.github.avbox.osc.ui.DetailActivity
import com.github.avbox.osc.util.DanmuSettingsState
import com.github.avbox.osc.util.MediaRefKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val DANMU_SPEEDS = listOf(2.4f, 1.8f, 1.5f, 1.0f)

// Keep the panel inside the actual player bounds, including split screen and the IME.
@Composable
private fun DanmuPanel(
    cinema: Boolean,
    onDismiss: () -> Unit,
    search: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    MaterialTheme(colorScheme = if (cinema) colors.copy(
        primary = colors.onSurface, onPrimary = Color.Black,
        primaryContainer = Color.DarkGray, onPrimaryContainer = Color.White,
    ) else colors) {
        PlayerDialog(onDismiss = onDismiss) {
            SheetPanel(
                width = if (search) 640.dp else 420.dp,
                modifier = Modifier.safeDrawingPadding().padding(8.dp)
                    .then(if (search) Modifier.height(480.dp) else Modifier.heightIn(max = 620.dp)),
                content = content,
            )
        }
    }
}

@Composable
private fun DanmuButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
        color = if (selected) colors.primaryContainer else colors.surfaceBright,
        contentColor = if (selected) colors.onPrimaryContainer else colors.onSurface,
        shape = RoundedCornerShape(12.dp),
    ) {
        Box(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
            Text(text, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun DanmuRow(label: String, summary: String? = null, action: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleMedium)
            if (summary != null) Text(
                summary, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        action()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DanmuOptions(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEachIndexed { index, label ->
            DanmuButton(label, { onSelect(index) }, Modifier.weight(1f), selected = index == selected)
        }
    }
}

@Composable
fun DanmuSettingSheet(sheet: DanmuSettingSheetState, onSubtitle: (() -> Unit)? = null, onDismiss: () -> Unit) {
    val cinema = LocalContext.current is DetailActivity
    var tab by remember { mutableIntStateOf(0) }
    DanmuPanel(cinema, onDismiss) {
        val dismissThen = LocalPlayerSheetDismissThen.current
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            DanmuRow(stringResource(R.string.danmu_settings)) {
                TextButton(onClick = sheet.onReset) { Text(stringResource(R.string.theme_reset)) }
            }
            if (cinema) {
                DanmuOptions(
                    listOf(stringResource(R.string.danmu_settings), stringResource(R.string.danmu_style_adjust)),
                    tab,
                ) { tab = it }
            }
            if (!cinema || tab == 0) {
                DanmuRow(stringResource(R.string.danmu_display_enabled), "播放时自动匹配当前集") {
                    Switch(
                        checked = DanmuSettingsState.config.open,
                        onCheckedChange = sheet.onVisibilityChanged,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.Black, checkedTrackColor = Color.White,
                            uncheckedThumbColor = Color.LightGray, uncheckedTrackColor = Color.DarkGray,
                        ),
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DanmuButton(stringResource(R.string.common_search), {
                        dismissThen { sheet.onLegacySearch() }
                    }, Modifier.weight(1f))
                    DanmuButton(stringResource(R.string.danmu_match_entry), {
                        dismissThen { sheet.onLegacyMatch() }
                    }, Modifier.weight(1f))
                }
                DanmuRow(stringResource(R.string.danmu_online)) {
                    DanmuButton(stringResource(R.string.common_search), { dismissThen { sheet.onOpenSearch() } })
                }
                HorizontalDivider()
                MediaRefSettings()
                if (LogVar.supported) {
                    val context = LocalContext.current
                    var localEnabled by remember { mutableStateOf(LogVar.enabled(context)) }
                    val localStatus by LogVar.status.collectAsState()
                    DanmuRow("LogVar", if (localEnabled) localStatus else "本地弹幕") {
                        Switch(checked = localEnabled, onCheckedChange = {
                            localEnabled = it
                            LogVar.setEnabled(context, it)
                            if (it && DanmuSettingsState.config.open) sheet.onVisibilityChanged(true)
                        })
                    }
                }
            }
            if (!cinema || tab == 1) {
                DanmuStyleOptions(sheet)
            }
        }
    }
}

@Composable
private fun DanmuStyleOptions(sheet: DanmuSettingSheetState) {
    val config = DanmuSettingsState.config
    Text(stringResource(R.string.danmu_color), style = MaterialTheme.typography.titleMedium)
    DanmuOptions(
        listOf(stringResource(R.string.common_default), stringResource(R.string.danmu_color_random)),
        if (config.randomColor) 1 else 0,
    ) { idx ->
        DanmuSettingsState.randomColor = idx == 1
        sheet.onSettingsApplied(true)
    }
    Text(stringResource(R.string.danmu_speed), style = MaterialTheme.typography.titleMedium)
    DanmuOptions(
        listOf(
            stringResource(R.string.danmu_speed_very_slow), stringResource(R.string.danmu_speed_slow),
            stringResource(R.string.danmu_speed_normal), stringResource(R.string.danmu_speed_fast),
        ),
        DANMU_SPEEDS.indexOf(config.speed).coerceAtLeast(0),
    ) { idx ->
        DanmuSettingsState.speed = DANMU_SPEEDS[idx]
        sheet.onSettingsApplied(false)
    }
    val size = Math.round(config.sizeScale * 10)
    DanmuStepper(stringResource(R.string.danmu_size), stringResource(R.string.danmu_size_value, size)) { delta ->
        val next = Math.round(DanmuSettingsState.sizeScale * 10) + delta
        if (next in 6..20) {
            DanmuSettingsState.sizeScale = next / 10f
            sheet.onSettingsApplied(false)
        }
    }
    DanmuStepper(stringResource(R.string.danmu_lines), stringResource(R.string.danmu_lines_value, config.maxLine)) { delta ->
        val next = DanmuSettingsState.maxLine + delta
        if (next in 1..15) {
            DanmuSettingsState.maxLine = next
            sheet.onSettingsApplied(false)
        }
    }
    DanmuStepper(stringResource(R.string.danmu_alpha), "${Math.round(config.alpha * 100)}%") { delta ->
        val next = Math.round(DanmuSettingsState.alpha * 100) + delta * 10
        if (next in 10..100) {
            DanmuSettingsState.alpha = next / 100f
            sheet.onSettingsApplied(false)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DanmuStepper(label: String, value: String, change: (Int) -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            DanmuButton("−", { change(-1) })
            Text(value, Modifier.widthIn(min = 72.dp).padding(horizontal = 8.dp), textAlign = TextAlign.Center)
            DanmuButton("+", { change(1) })
        }
    }
}

@Composable
fun DanmuSearchSheet(sheet: DanmuSearchSheetState, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var word by remember { mutableStateOf(sheet.searchWord) }
    var results by remember { mutableStateOf(emptyList<DanmuSearchResult>()) }
    var loading by remember { mutableStateOf(false) }

    var failure by remember { mutableStateOf("") }
    var searchJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var builtin by remember { mutableStateOf(false) }
    val search: (String) -> Unit = { raw ->
        val w = raw.trim()
        if (w.isEmpty()) {
            Toast.makeText(context, context.getString(R.string.toast_input_empty), Toast.LENGTH_SHORT).show()
        } else {
            failure = ""
            loading = true
            results = emptyList()
            searchJob?.cancel()
            searchJob = scope.launch {
                val list = try {
                    DanmakuApi.searchList(w, sheet.episode, builtin)
                } catch (e: DanmakuApi.DanmakuException) {
                    loading = false
                    results = emptyList()
                    failure = e.message ?: "弹幕搜索失败"
                    return@launch
                }
                loading = false
                results = list
                if (list.isEmpty()) {
                    Toast.makeText(context, context.getString(R.string.toast_danmu_not_found), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        if (sheet.searchWord.isNotBlank()) search(sheet.searchWord)
    }

    val cinema = context is DetailActivity && LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    DanmuPanel(cinema, onDismiss, search = true) {
        val dismiss = LocalPlayerSheetDismiss.current
        val focus = LocalFocusManager.current
        val submit = { focus.clearFocus(); search(word) }
        // One scroll area keeps the input, both retry actions and results reachable above the keyboard.
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = word,
                        onValueChange = { word = it },
                        placeholder = { Text("片名或平台播放页链接") },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { submit() }),
                    )
                    DanmuButton(stringResource(R.string.common_search), submit, Modifier.widthIn(min = 64.dp))
                }
            }
            when {
                loading -> item {
                    SheetLoading(size = 32.dp, modifier = Modifier.fillMaxWidth().height(64.dp))
                }
                failure.isNotEmpty() -> {
                    item { Text(failure, Modifier.fillMaxWidth(), textAlign = TextAlign.Center) }
                    item { DanmuButton(stringResource(R.string.common_retry), submit, Modifier.fillMaxWidth()) }
                    if (!builtin && DanmakuApi.hasAlternative()) {
                        item {
                            DanmuButton("用内置源搜索", {
                                builtin = true
                                submit()
                            }, Modifier.fillMaxWidth())
                        }
                    }
                }
                else -> items(results) { item ->
                    DanmuButton(item.name, {
                        loading = true
                        scope.launch {
                            val danmu = try {
                                DanmakuApi.loadSearchResult(item)
                            } catch (e: DanmakuApi.DanmakuException) {
                                loading = false
                                Toast.makeText(context, e.message ?: "", Toast.LENGTH_SHORT).show()
                                return@launch
                            }
                            dismiss()
                            sheet.onLoad(danmu)
                        }
                    }, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun MediaRefSettings() {
    val scope = rememberCoroutineScope()
    var configured by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var key by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        configured = withContext(Dispatchers.IO) { MediaRefKey.read().isNotEmpty() }
    }
    DanmuRow("MediaRef", if (configured) "综艺弹幕 · 已配置" else "综艺弹幕") {
        DanmuButton("配置", { open = true })
    }

    fun close() {
        open = false
        key = ""
        error = false
    }
    fun save(value: String) {
        saving = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { MediaRefKey.save(value) }
                configured = value.isNotEmpty()
                close()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = true
            } finally {
                saving = false
            }
        }
    }
    if (open) Dialog(onDismissRequest = { if (!saving) close() }) {
        Surface(Modifier.safeDrawingPadding(), shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("MediaRef 综艺弹幕", style = MaterialTheme.typography.titleLarge)
                Text("配置后将综艺片名发送给 MediaRef 查找平台，按期数或日期核对单集。留空可继续使用原有弹幕。")
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it; error = false },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    isError = error,
                    visualTransformation = PasswordVisualTransformation(),
                    label = { Text("MediaRef API Key") },
                )
                if (error) Text("密钥格式错误或无法保存", color = MaterialTheme.colorScheme.error)
                Button(
                    enabled = !saving && key.isNotBlank(),
                    onClick = { save(key.trim()) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.common_save)) }
                if (configured) TextButton(
                    enabled = !saving, onClick = { save("") }, modifier = Modifier.fillMaxWidth(),
                ) { Text("清除密钥") }
            }
        }
    }
}
