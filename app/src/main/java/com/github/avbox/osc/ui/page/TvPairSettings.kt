package com.github.avbox.osc.ui.page

import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.R
import com.github.avbox.osc.sync.LanPair
import com.github.avbox.osc.ui.components.SettingsCard
import com.github.avbox.osc.ui.components.SettingsCardPosition
import com.github.avbox.osc.ui.components.SettingsGroup
import com.github.avbox.osc.ui.components.SettingsRow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

@Composable
internal fun TvPairSettings(enabled: Boolean) {
    val context = LocalContext.current
    val vm: TvPairViewModel = viewModel()
    val state by vm.state.collectAsStateWithLifecycle()
    val busy = state.busy
    val records = state.records
    var scanning by remember { mutableStateOf(false) }
    var pair by remember { mutableStateOf<LanPair?>(null) }
    var message by remember { mutableStateOf("") }
    var showRecords by remember { mutableStateOf(false) }
    var clear by remember { mutableStateOf(false) }
    LaunchedEffect(state) {
        when {
            state.failed -> message = context.getString(R.string.tv_sync_failed)
            state.received != null -> message = context.getString(R.string.tv_sync_done, state.received)
        }
    }
    fun connect() {
        val target = pair ?: return
        pair = null
        message = ""
        vm.connect(target)
    }
    val network = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) connect() else {
            pair = null
            message = context.getString(R.string.tv_sync_permission)
        }
    }
    SettingsGroup(title = stringResource(R.string.tv_sync_title)) {
        SettingsCard(SettingsCardPosition.FIRST) {
            SettingsRow(stringResource(R.string.tv_sync_scan),
                subtitle = if (busy) stringResource(R.string.tv_sync_busy) else message.ifEmpty { stringResource(R.string.tv_sync_hint) },
                enabled = enabled && !busy, onClick = { scanning = true })
        }
        SettingsCard(SettingsCardPosition.LAST) {
            SettingsRow(stringResource(R.string.tv_sync_records), subtitle = stringResource(R.string.tv_sync_details),
                valueText = records.size.toString(), enabled = !busy, onClick = { showRecords = true })
        }
    }
    if (scanning) TvQrScanner(onCode = { code ->
        scanning = false
        pair = runCatching { LanPair.parse(code) }.getOrNull()
        if (pair == null) message = context.getString(R.string.tv_sync_invalid)
    }, onDismiss = { scanning = false })
    pair?.let { target ->
        AlertDialog(onDismissRequest = { pair = null },
            title = { Text(stringResource(R.string.tv_sync_title)) },
            text = { Text(stringResource(R.string.tv_sync_confirm, target.address())) },
            dismissButton = { TextButton({ pair = null }) { Text(stringResource(R.string.common_cancel)) } },
            confirmButton = {
                TextButton({
                    val permission = "android.permission.ACCESS_LOCAL_NETWORK"
                    if (Build.VERSION.SDK_INT >= 37 && context.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED)
                        network.launch(permission)
                    else connect()
                }) { Text(stringResource(R.string.tv_sync_start)) }
            })
    }
    if (showRecords) AlertDialog(
        onDismissRequest = { showRecords = false },
        title = { Text(stringResource(R.string.tv_sync_records)) },
        text = {
            if (records.isEmpty()) Text(stringResource(R.string.tv_sync_empty))
            else LazyColumn(Modifier.fillMaxWidth().heightIn(max = 440.dp)) {
                item { Text(stringResource(R.string.tv_sync_details), style = MaterialTheme.typography.bodySmall) }
                items(records) { item ->
                    Column(Modifier.fillMaxWidth().clickable {
                        showRecords = false
                        context.jumpToSearch(item.title, item.json().toString())
                    }.padding(vertical = 12.dp)) {
                        Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        val progress = if (item.positionMs > 0) android.text.format.DateUtils.formatElapsedTime(item.positionMs / 1000) else ""
                        val label = if (item.favorite) stringResource(R.string.tv_sync_favorite)
                            else listOf(item.episode, progress).filter { it.isNotBlank() }.joinToString("  ·  ")
                        if (label.isNotEmpty()) Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                    HorizontalDivider()
                }
            }
        },
        confirmButton = { TextButton({ showRecords = false }) { Text(stringResource(R.string.common_back)) } },
        dismissButton = { if (records.isNotEmpty()) TextButton({ clear = true }) { Text(stringResource(R.string.tv_sync_clear)) } }
    )
    if (clear) AlertDialog(
        onDismissRequest = { clear = false },
        title = { Text(stringResource(R.string.tv_sync_clear)) },
        text = { Text(stringResource(R.string.tv_sync_clear_hint)) },
        dismissButton = { TextButton({ clear = false }) { Text(stringResource(R.string.common_cancel)) } },
        confirmButton = { TextButton({
            vm.clearRecords()
            clear = false
            showRecords = false
            message = ""
        }) { Text(stringResource(R.string.tv_sync_clear)) } }
    )
}
