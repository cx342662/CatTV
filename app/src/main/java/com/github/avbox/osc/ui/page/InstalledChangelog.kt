package com.github.avbox.osc.ui.page

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.github.avbox.osc.BuildConfig
import com.github.avbox.osc.R
import com.github.avbox.osc.ui.components.SettingsGroup
import com.github.avbox.osc.ui.components.SettingsIconBadge
import com.github.avbox.osc.ui.components.SettingsRow

@Composable
internal fun InstalledChangelog() {
    var visible by rememberSaveable { mutableStateOf(false) }
    val title = stringResource(R.string.release_log_title)
    val versions = stringResource(R.string.release_log_versions)
    SettingsGroup(null) {
        SettingsRow(title = title, subtitle = versions, onClick = { visible = true })
    }
    if (visible) ChangelogDialog { visible = false }
}

@Composable
internal fun ChangelogDialog(onDismiss: () -> Unit) {
    val title = stringResource(R.string.release_log_title)
    val versions = stringResource(R.string.release_log_versions)
    val colors = MaterialTheme.colorScheme
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.widthIn(max = 560.dp).fillMaxWidth(.93f).heightIn(max = 720.dp),
            shape = RoundedCornerShape(26.dp), color = colors.surfaceContainer) {
            Column(Modifier.padding(horizontal = 18.dp)) {
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SettingsIconBadge(R.drawable.ic_settings_history)
                    Column(Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(versions, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                    }
                    TextButton(onDismiss) { Text(stringResource(R.string.common_done)) }
                }
                HorizontalDivider(color = colors.outlineVariant)
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                    .padding(top = 16.dp, bottom = 22.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    if (BuildConfig.BUNDLED_NODE) {
                        Surface(shape = MaterialTheme.shapes.large, color = colors.primaryContainer) {
                            Text(stringResource(R.string.release_log_node), Modifier.fillMaxWidth().padding(14.dp),
                                style = MaterialTheme.typography.bodyMedium, color = colors.onPrimaryContainer)
                        }
                    }
                    ChangeSection(stringResource(R.string.release_log_new),
                        stringArrayResource(R.array.release_log_features), colors.primary)
                    ChangeSection(stringResource(R.string.release_log_improved),
                        stringArrayResource(R.array.release_log_improvements), colors.tertiary)
                    ChangeSection(stringResource(R.string.release_log_fixed),
                        stringArrayResource(R.array.release_log_fixes), colors.secondary)
                }
            }
        }
    }
}

@Composable
private fun ChangeSection(title: String, items: Array<String>, accent: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, color = accent, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
        items.forEach { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.padding(top = 8.dp).size(5.dp).background(accent, CircleShape))
                Text(line, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
