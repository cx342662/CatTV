package com.github.avbox.osc.ui.player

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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.DanmuSearchResult
import com.github.avbox.osc.player.state.DanmuSearchSheetState
import com.github.avbox.osc.util.MediaRefKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun DanmuButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    tab: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
        color = when {
            selected && tab -> colors.primary
            selected -> colors.primaryContainer
            else -> colors.surfaceBright.copy(alpha = .78f)
        },
        contentColor = when {
            !enabled -> colors.onSurface.copy(alpha = 0.45f)
            selected && tab -> colors.onPrimary
            selected -> colors.onPrimaryContainer
            else -> colors.onSurface
        },
        shape = RoundedCornerShape(if (tab) 24.dp else 14.dp),
    ) {
        Box(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
            Text(text, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
        }
    }
}

@Composable
internal fun DanmuRow(label: String, summary: String? = null, action: @Composable () -> Unit) {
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
internal fun DanmuOptions(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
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
fun DanmuSearchSheet(sheet: DanmuSearchSheetState, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var word by remember { mutableStateOf(sheet.searchWord) }
    var results by remember { mutableStateOf(emptyList<DanmuSearchResult>()) }
    var loading by remember { mutableStateOf(false) }

    var failure by remember { mutableStateOf("") }
    var searchJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var builtin by remember { mutableStateOf(false) }
    fun search(raw: String, localOnly: Boolean = false) {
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
                    val local = sheet.searchLocal
                    if (localOnly && local != null) local(w) else sheet.search(w, sheet.episode, builtin)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    loading = false
                    results = emptyList()
                    failure = e.message ?: context.getString(R.string.danmu_search_failed)
                    return@launch
                }
                loading = false
                results = list
                if (list.isEmpty()) {
                    failure = context.getString(if (localOnly) R.string.dm_logvar_empty else R.string.toast_danmu_not_found)
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        if (sheet.searchWord.isNotBlank()) search(sheet.searchWord)
    }

    PlayerPanel(onDismiss) { _, _ ->
        val dismiss = LocalPlayerSheetDismiss.current
        val focus = LocalFocusManager.current
        val submit = { focus.clearFocus(); search(word) }
        val retryLocal = { focus.clearFocus(); search(word, localOnly = true) }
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
                        placeholder = { Text(stringResource(R.string.dm_search_hint)) },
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
                    if (sheet.searchLocal != null) {
                        item { LocalDanmuRecovery { scope.launch { retryLocal() } } }
                    }
                    if (!builtin && sheet.hasAlternative()) {
                        item {
                            DanmuButton(stringResource(R.string.dm_search_builtin), {
                                builtin = true
                                submit()
                            }, Modifier.fillMaxWidth())
                        }
                    }
                }
                else -> items(results) { item ->
                    DanmuButton(item.name, {
                        loading = true
                        searchJob?.cancel()
                        searchJob = scope.launch {
                            val danmu = try {
                                sheet.fetch(item)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                loading = false
                                Toast.makeText(context, e.message ?: context.getString(R.string.danmu_search_failed), Toast.LENGTH_SHORT).show()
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
internal fun MediaRefSettings() {
    val scope = rememberCoroutineScope()
    var configured by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var key by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        configured = withContext(Dispatchers.IO) { MediaRefKey.read().isNotEmpty() }
    }
    DanmuRow("MediaRef", stringResource(if (configured) R.string.dm_media_configured else R.string.dm_media)) {
        DanmuButton(stringResource(R.string.dm_config), { open = true })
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
        PlayerPanelSurface(Modifier.safeDrawingPadding()) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.dm_media_title), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.dm_media_hint))
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it; error = false },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    isError = error,
                    visualTransformation = PasswordVisualTransformation(),
                    label = { Text(stringResource(R.string.dm_media_key_label)) },
                )
                if (error) Text(stringResource(R.string.dm_key_error), color = MaterialTheme.colorScheme.error)
                Button(
                    enabled = !saving && key.isNotBlank(),
                    onClick = { save(key.trim()) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.common_save)) }
                if (configured) TextButton(
                    enabled = !saving, onClick = { save("") }, modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.dm_key_clear)) }
            }
        }
    }
}
