package com.github.avbox.osc.ui.player

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.BuildConfig
import com.github.avbox.osc.R
import com.github.avbox.osc.player.state.DanmuSettingSheetState
import com.github.avbox.osc.runtime.node.LogVar
import com.github.avbox.osc.runtime.node.NodePackage
import com.github.avbox.osc.runtime.node.NodeTasks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun DanmuSources(sheet: DanmuSettingSheetState) {
    val dismissThen = LocalPlayerSheetDismissThen.current
    val config = sheet.config()
    Text(stringResource(R.string.danmu_auto_order), style = MaterialTheme.typography.titleSmall)
    DanmuOptions(
        listOf(R.string.danmu_auto_fast, R.string.danmu_auto_custom, R.string.danmu_auto_local).map { stringResource(it) },
        config.autoOrder, sheet.onOrderChanged,
    )
    Text(
        stringResource(R.string.dm_order_hint), color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall,
    )
    HorizontalDivider()
    ImportRow(sheet)
    ApiRow(config.api, sheet.onApiChanged)
    MediaRefSettings()
    if (LogVar.supported) {
        val context = LocalContext.current
        var localEnabled by remember { mutableStateOf(LogVar.enabled(context)) }
        val localStatus by LogVar.status.collectAsState()
        DanmuRow("LogVar", if (localEnabled) logVarLabel(localStatus) else stringResource(R.string.dm_local)) {
            Switch(checked = localEnabled, onCheckedChange = {
                localEnabled = it
                LogVar.setEnabled(context, it)
                if (it && config.open) sheet.onVisibilityChanged(true)
            })
        }
        if (localEnabled) LocalDanmuDownload(sheet.onLocalInstalled)
    }
    HorizontalDivider()
    Text(stringResource(R.string.dm_source_site), style = MaterialTheme.typography.titleSmall)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DanmuButton(stringResource(R.string.common_search), { dismissThen(sheet.onLegacySearch) }, Modifier.weight(1f))
        DanmuButton(stringResource(R.string.danmu_match_entry), { dismissThen(sheet.onLegacyMatch) }, Modifier.weight(1f))
    }
}

@Composable
private fun logVarLabel(status: LogVar.Status) = stringResource(when (status) {
    LogVar.Status.IDLE -> R.string.dm_logvar_ready
    LogVar.Status.MISSING -> R.string.dm_logvar_missing
    LogVar.Status.STARTING -> R.string.dm_logvar_starting
    LogVar.Status.RUNNING -> R.string.dm_logvar_running
    LogVar.Status.FAILED -> R.string.dm_logvar_failed
})

@Composable
internal fun LocalDanmuRecovery(onSearch: () -> Unit) {
    if (!LogVar.supported) return
    val app = LocalContext.current.applicationContext
    var enabled by remember(app) { mutableStateOf(LogVar.enabled(app)) }
    if (!enabled) {
        DanmuButton(stringResource(R.string.dm_logvar_enable), {
            LogVar.setEnabled(app, true)
            enabled = true
        }, Modifier.fillMaxWidth())
        return
    }
    LocalDanmuDownload(onSearch, offerSearch = true)
}

@Composable
internal fun LocalDanmuDownload(onInstalled: () -> Unit, offerSearch: Boolean = false) {
    val app = LocalContext.current.applicationContext
    if (!LogVar.enabled(app) || (BuildConfig.BUNDLED_NODE && !offerSearch)) return
    val status by NodeTasks.status.collectAsState()
    val busy = status.first != null
    val missing by produceState<Boolean?>(null, app, busy) {
        if (!busy) value = !BuildConfig.BUNDLED_NODE && withContext(Dispatchers.IO) {
            runCatching { NodePackage.active(app) }.getOrNull() == null
        }
    }
    if (missing == null) return
    if (offerSearch) {
        val localStatus by LogVar.status.collectAsState()
        val label = when {
            missing == true -> stringResource(R.string.dm_logvar_hint)
            localStatus == LogVar.Status.MISSING -> logVarLabel(LogVar.Status.IDLE)
            else -> logVarLabel(localStatus)
        }
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
        if (missing == false) {
            DanmuButton(stringResource(R.string.dm_logvar_search), onInstalled,
                Modifier.fillMaxWidth(), selected = true, enabled = !busy)
        }
    }
    if (missing != true) return
    DanmuButton(
        text = if (busy) stringResource(R.string.dm_node_progress, status.first ?: 0)
            else stringResource(R.string.dm_node_download),
        onClick = {
            NodeTasks.run(app) { installed ->
                if (installed) onInstalled()
                else Toast.makeText(app, R.string.dm_node_failed, Toast.LENGTH_LONG).show()
            }
        },
        modifier = Modifier.fillMaxWidth(), enabled = !busy,
    )
}

@Composable
private fun ImportRow(sheet: DanmuSettingSheetState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var reading by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            reading = true
            try {
                val message = if (sheet.onImport(uri)) R.string.dm_import_ok else R.string.dm_import_error
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            } finally {
                reading = false
            }
        }
    }
    DanmuRow(stringResource(R.string.dm_import), stringResource(R.string.dm_import_formats)) {
        DanmuButton(stringResource(if (reading) R.string.dm_reading else R.string.dm_choose), {
            if (!reading) try {
                // Many providers use text/plain or application/octet-stream for both formats.
                launcher.launch(arrayOf("*/*"))
            } catch (_: android.content.ActivityNotFoundException) {
                Toast.makeText(context, R.string.dm_no_picker, Toast.LENGTH_SHORT).show()
            }
        })
    }
}

@Composable
private fun ApiRow(api: String, onSave: (String) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    DanmuRow(
        stringResource(R.string.settings_danmu_api),
        stringResource(if (api.isEmpty()) R.string.common_default else R.string.common_set),
    ) {
        DanmuButton(stringResource(R.string.dm_config), { editing = !editing })
    }
    if (!editing) return
    var value by remember(api) { mutableStateOf(api) }
    val url = value.trim()
    val uri = Uri.parse(url)
    val valid = url.isEmpty() || (uri.scheme in listOf("http", "https") && !uri.host.isNullOrBlank() && url.none { it.isWhitespace() })
    OutlinedTextField(
        value = value, onValueChange = { value = it }, modifier = Modifier.fillMaxWidth(),
        singleLine = true, isError = !valid, visualTransformation = PasswordVisualTransformation(),
        supportingText = { Text(stringResource(if (valid) R.string.dm_api_hint else R.string.dm_api_invalid)) },
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = { editing = false }) { Text(stringResource(R.string.common_cancel)) }
        Button(enabled = valid, onClick = { onSave(url); editing = false }) { Text(stringResource(R.string.common_save)) }
    }
}
