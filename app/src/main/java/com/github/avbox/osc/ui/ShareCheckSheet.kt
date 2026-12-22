package com.github.avbox.osc.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.ShareDrive
import com.github.avbox.osc.bean.ShareEntry
import com.github.avbox.osc.bean.ShareRow
import com.github.avbox.osc.bean.ShareStatus

@Composable
internal fun CheckSharesButton(entries: List<ShareEntry>, compact: Boolean = false) {
    var selection by remember { mutableStateOf<List<ShareEntry>?>(null) }
    selection?.let { ShareCheckSheet(it, { selection = null }) }
    if (entries.isEmpty()) return
    val focus = LocalFocusManager.current
    val count = entries.size.coerceAtMost(ShareCandidates.LIMIT)
    FilledTonalButton(
        onClick = {
            focus.clearFocus()
            selection = entries
        },
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
    ) {
        val label = if (compact) stringResource(R.string.share_check_short)
            else stringResource(R.string.share_check_count, count)
        Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShareCheckSheet(initial: List<ShareEntry>, onDismiss: () -> Unit, vm: ShareCheckViewModel = viewModel()) {
    val rows by vm.rows.collectAsState()
    DisposableEffect(vm) {
        if (initial.isNotEmpty()) vm.start(initial)
        onDispose { vm.close() }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        ShareCheckPanel(initial, rows, onDismiss, vm::start, vm::retry)
    }
}

@Composable
internal fun ShareCheckPanel(
    initial: List<ShareEntry>, rows: List<ShareRow>, dismiss: () -> Unit,
    start: (List<ShareEntry>) -> Unit, retry: (ShareEntry) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var text by remember { mutableStateOf("") }
    var invalid by remember { mutableStateOf(false) }
    var truncated by remember { mutableStateOf(initial.size > ShareCandidates.LIMIT) }
    val pending = rows.count { it.status == ShareStatus.WAITING }
    val focus = LocalFocusManager.current
    Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.share_check_title), style = MaterialTheme.typography.titleLarge,
                color = colors.onSurface, modifier = Modifier.weight(1f))
            TextButton(onClick = dismiss) {
                Text(stringResource(if (pending > 0) R.string.common_cancel else R.string.common_done))
            }
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 540.dp),
            contentPadding = PaddingValues(top = 6.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Text(stringResource(R.string.share_check_note), color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall)
            }
            if (initial.isEmpty()) item {
                OutlinedTextField(
                    value = text, modifier = Modifier.fillMaxWidth(),
                    onValueChange = { text = it.take(32_768); invalid = false },
                    label = { Text(stringResource(R.string.share_check_input)) },
                    isError = invalid, minLines = 2, maxLines = 4, enabled = pending == 0,
                    shape = RoundedCornerShape(16.dp),
                )
                if (invalid) Text(stringResource(R.string.share_check_invalid),
                    color = colors.error, style = MaterialTheme.typography.bodySmall)
                FilledTonalButton(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    enabled = pending == 0 && text.isNotBlank(),
                    onClick = {
                        focus.clearFocus()
                        val entries = ShareCandidates.manual(text)
                        invalid = entries.isEmpty()
                        truncated = entries.size > ShareCandidates.LIMIT
                        start(entries)
                    },
                ) { Text(stringResource(R.string.share_check_start)) }
            }
            if (truncated) item {
                Text(stringResource(R.string.share_check_limit, ShareCandidates.LIMIT), color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall)
            }
            if (rows.isNotEmpty()) item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.share_check_progress, rows.size - pending, rows.size),
                        modifier = Modifier.weight(1f), color = colors.onSurface, style = MaterialTheme.typography.labelLarge)
                    if (pending == 0) TextButton(onClick = { start(rows.map { it.entry }) }) {
                        Text(stringResource(R.string.share_check_again))
                    }
                }
                if (pending > 0) LinearProgressIndicator(
                    progress = { 1f - pending.toFloat() / rows.size },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
            items(rows, key = { it.entry.link.url }) { row ->
                ShareResult(row, if (pending == 0) retry else null)
            }
        }
    }
}

@Composable
private fun ShareResult(row: ShareRow, retry: ((ShareEntry) -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    val provider = stringResource(when (row.entry.link.drive) {
        ShareDrive.QUARK -> R.string.share_quark
        ShareDrive.UC -> R.string.share_uc
        ShareDrive.ALI -> R.string.share_ali
        ShareDrive.BAIDU -> R.string.share_baidu
        ShareDrive.PAN115 -> R.string.share_115
        ShareDrive.PAN123 -> R.string.share_123
        ShareDrive.XUNLEI -> R.string.share_xunlei
        ShareDrive.TIAN_YI -> R.string.share_tianyi
    })
    val message = when (row.status) {
        ShareStatus.WAITING -> R.string.share_check_wait
        ShareStatus.REACHABLE -> R.string.share_check_reachable
        ShareStatus.EXPIRED -> R.string.share_check_expired
        ShareStatus.PASSWORD -> R.string.share_check_password
        ShareStatus.RESTRICTED -> R.string.share_check_restricted
        ShareStatus.UNKNOWN -> R.string.share_check_unknown
        ShareStatus.TIMEOUT -> R.string.share_check_timeout
        ShareStatus.NETWORK -> R.string.share_check_network
    }
    val tone = when (row.status) {
        ShareStatus.EXPIRED -> colors.error
        ShareStatus.REACHABLE -> colors.primary
        else -> colors.onSurfaceVariant
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(colors.surfaceContainerHigh)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val short = provider + " · …" + row.entry.link.code.takeLast(4)
            val title = row.entry.label.takeUnless { it.contains("http", true) }.orEmpty()
            if (title.isNotBlank()) Text(title, style = MaterialTheme.typography.titleSmall, color = colors.onSurface,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(short, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
            Text(stringResource(message), style = MaterialTheme.typography.labelLarge, color = tone)
        }
        if (retry != null && row.status != ShareStatus.REACHABLE) {
            TextButton(onClick = { retry(row.entry) }) { Text(stringResource(R.string.common_retry)) }
        }
    }
}
