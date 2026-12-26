package com.github.avbox.osc.ui.page

import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.avbox.osc.BuildConfig
import com.github.avbox.osc.R
import com.github.avbox.osc.ui.components.SettingsGroup
import com.github.avbox.osc.ui.components.SettingsIconBadge
import com.github.avbox.osc.ui.components.SettingsSwitchRow
import com.github.avbox.osc.util.CatTvUpdater
import com.github.avbox.osc.util.UpdateChecks
import com.github.avbox.osc.util.UpdateDownloadService
import com.github.avbox.osc.util.UpdateTransfer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun AppUpdateScreen(
    probe: suspend (CatTvUpdater.UpdateInfo, Int) -> Long = CatTvUpdater::probe,
) {
    val app = LocalContext.current.applicationContext
    val vm: AppUpdateViewModel = viewModel { AppUpdateViewModel(UpdateChecks(app)) }
    val state by vm.state.collectAsState()
    val transfer by UpdateDownloadService.state.collectAsState()
    val busy = state.checking || transfer?.running == true
    val colors = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        vm.refreshCached()
    }

    VersionCard(state, busy) { vm.check() }
    val info = transfer?.takeIf { it.running }?.info ?: state.info
    if (info != null) {
        SettingsGroup(title = null) {
            UpdatePanel(info, transfer?.takeIf { it.info.assetUrl == info.assetUrl }, probe)
        }
    }
    InstalledChangelog()
    SettingsGroup(stringResource(R.string.upd_preferences)) {
        Row(Modifier.fillMaxWidth().clickable(enabled = !busy) { menu = true }
            .padding(horizontal = 16.dp).heightIn(min = 60.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.upd_channel), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Box {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(if (state.preview) R.string.upd_beta else R.string.upd_stable),
                        color = colors.onSurfaceVariant)
                    Icon(painterResource(R.drawable.ic_arrow_down), null, Modifier.padding(start = 6.dp).size(18.dp))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    listOf(false, true).forEach { preview ->
                        DropdownMenuItem(text = {
                            Text(stringResource(if (preview) R.string.upd_beta else R.string.upd_stable),
                                color = if (preview == state.preview) colors.primary else colors.onSurface)
                        }, onClick = { menu = false; vm.channel(preview) })
                    }
                }
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.outlineVariant)
        SettingsSwitchRow(stringResource(R.string.upd_auto), state.automatic, vm::automatic,
            subtitle = stringResource(if (state.automatic) R.string.upd_on else R.string.upd_off))
    }
}

// Share the launcher artwork and color scheme chosen in CatTV theme settings.
@Composable
private fun VersionCard(state: UpdatePreferences, busy: Boolean, check: () -> Unit) {
    val icons: LauncherIconViewModel = viewModel()
    val icon by icons.selected.collectAsState()
    val colors = MaterialTheme.colorScheme
    val test = LocalContext.current.packageName == CatTvUpdater.TEST_PACKAGE
    Surface(shape = RoundedCornerShape(22.dp), color = colors.surfaceBright) {
        val tint = Brush.linearGradient(listOf(colors.primary.copy(alpha = .15f), colors.primary.copy(alpha = .03f)))
        Column(Modifier.fillMaxWidth().background(tint).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (icon == 0) androidx.compose.foundation.Image(
                    painterResource(R.drawable.cattv_logo_clear), null, Modifier.size(52.dp),
                ) else IconArtwork(icon, Modifier.size(52.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("CatTV", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        if (test) Text(stringResource(R.string.upd_test_badge),
                            style = MaterialTheme.typography.labelMedium, color = colors.primary)
                    }
                    Text(stringResource(R.string.upd_current, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                if (state.info != null) IconButton(check, enabled = !busy) {
                    if (state.checking) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Filled.Refresh, stringResource(R.string.upd_check))
                }
            }
            if (state.message != null) {
                Text(stringResource(state.message), style = MaterialTheme.typography.bodyMedium,
                    color = if (state.message == R.string.upd_latest) colors.primary else colors.error)
            } else if (test && state.info == null) UpdateHint(stringResource(R.string.upd_test))
            if (state.info == null) Button(check, Modifier.fillMaxWidth(), enabled = !busy) {
                if (state.checking) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                else Icon(Icons.Filled.Refresh, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(if (state.checking) R.string.update_check_in_progress else R.string.upd_check))
            }
        }
    }
}

@Composable
private fun UpdateHint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun UpdatePanel(
    info: CatTvUpdater.UpdateInfo,
    transfer: UpdateTransfer?,
    probe: suspend (CatTvUpdater.UpdateInfo, Int) -> Long = CatTvUpdater::probe,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val uriHandler = LocalUriHandler.current
    val lines = remember(info) { CatTvUpdater.lines(info) }
    val running = transfer?.running == true
    val file = transfer?.ready?.takeIf { it.isFile }
    var expanded by rememberSaveable(info.assetUrl) { mutableStateOf(false) }
    var round by remember(info) { mutableIntStateOf(0) }
    val times = remember(info, round) { mutableStateMapOf<Int, Long>() }
    val fastest = times.filterValues { it > 0 }.minByOrNull { it.value }?.key
    val testing = times.size < lines.size
    LaunchedEffect(info, round, running, file) {
        if (!running && file == null) lines.indices.filterNot(times::containsKey).forEach { line ->
            launch {
                times[line] = try {
                    probe(info, line)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    -1L
                }
            }
        }
    }
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SettingsIconBadge(R.drawable.ic_settings_update)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.upd_found), style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold)
                val version = listOfNotNull(info.versionName, info.buildNumber,
                    "%.1f MB".format(info.assetSize / 1048576.0)).joinToString(" · ")
                Text(version, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
            Surface(shape = MaterialTheme.shapes.medium, color = colors.secondaryContainer) {
                Text(stringResource(when {
                    info.buildNumber != null -> R.string.upd_test_badge
                    info.preview -> R.string.upd_preview
                    else -> R.string.upd_stable
                }),
                    Modifier.padding(horizontal = 10.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium)
            }
        }
        if (info.releaseNotes.isNotBlank()) {
            var clipped by remember(info) { mutableStateOf(false) }
            Text(info.releaseNotes.trim(), style = MaterialTheme.typography.bodyMedium,
                maxLines = if (expanded) Int.MAX_VALUE else 5, overflow = TextOverflow.Ellipsis,
                onTextLayout = { if (!expanded) clipped = it.hasVisualOverflow })
            if (clipped || expanded) TextButton({ expanded = !expanded }) {
                Text(stringResource(if (expanded) R.string.upd_less else R.string.upd_more))
            }
        } else UpdateHint(stringResource(R.string.settings_update_source))

        if (running) {
            val percent = transfer.progress
            Text(if (percent == 100) stringResource(R.string.settings_update_verifying)
                else stringResource(R.string.settings_update_download_progress, percent),
                style = MaterialTheme.typography.titleMedium, color = colors.primary)
            LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth())
            UpdateHint(stringResource(R.string.upd_route, Uri.parse(transfer.route).host.orEmpty()))
            UpdateHint(stringResource(R.string.upd_progress))
            OutlinedButton({ UpdateDownloadService.cancel(context) }, Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.common_cancel))
            }
        } else {
            if (transfer?.failed == true) Text(stringResource(R.string.update_failed), color = colors.error)
            if (file != null) UpdateHint(stringResource(R.string.update_ready))
            Button(onClick = {
                if (file == null) UpdateDownloadService.begin(context, info, fastest ?: 0)
                else runCatching { context.startActivity(CatTvUpdater.installIntent(context, file)) }
                    .onFailure { Toast.makeText(context, R.string.update_failed, Toast.LENGTH_LONG).show() }
            }, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) {
                Icon(painterResource(R.drawable.ic_settings_update), null, Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(when {
                    file != null -> R.string.upd_install
                    transfer?.failed == true -> R.string.common_retry
                    else -> R.string.upd_now
                }), style = MaterialTheme.typography.titleMedium)
            }
        }
        if (running || file != null) return@Column
        HorizontalDivider(color = colors.outlineVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.upd_manual), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { round++ }, enabled = !testing) {
                Icon(Icons.Filled.Refresh, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.upd_retest))
            }
        }
        UpdateHint(stringResource(R.string.upd_tip))
        Surface(shape = MaterialTheme.shapes.large, color = colors.onSurface.copy(alpha = .055f)) {
            Column {
                lines.forEachIndexed { index, url ->
                    val recommended = index == fastest && !testing
                    val ms = times[index]
                    if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = colors.outlineVariant)
                    Row(Modifier.fillMaxWidth()
                        .then(if (recommended) Modifier.background(colors.primary.copy(alpha = .08f)) else Modifier)
                        .clickable {
                        runCatching { uriHandler.openUri(url) }.onFailure {
                            Toast.makeText(context, R.string.upd_browser, Toast.LENGTH_SHORT).show()
                        }
                    }.heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(if (index == 0) stringResource(R.string.upd_github) else Uri.parse(url).host.orEmpty(),
                            Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Column(horizontalAlignment = Alignment.End) {
                            if (recommended) Text(stringResource(R.string.upd_fastest),
                                color = colors.primary, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            Text(when {
                                ms == null -> stringResource(R.string.upd_testing)
                                ms < 0 -> stringResource(R.string.upd_unavailable)
                                else -> "$ms ms"
                            }, style = MaterialTheme.typography.bodyMedium,
                                color = if (recommended) colors.primary else colors.onSurfaceVariant)
                        }
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.padding(start = 10.dp).size(16.dp), tint = colors.onSurfaceVariant)
                    }
                }
            }
        }
        TextButton(onClick = {
            context.getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("CatTV", info.assetUrl))
            Toast.makeText(context, R.string.settings_update_copied, Toast.LENGTH_SHORT).show()
        }) {
            Icon(painterResource(R.drawable.ic_contact_copy), null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.upd_copy))
        }
    }
}

@Composable
internal fun StartupUpdatePrompt() {
    val context = LocalContext.current
    val activity = androidx.activity.compose.LocalActivity.current as? androidx.activity.ComponentActivity
    val checks = remember(context) { UpdateChecks(context) }
    val transfer by UpdateDownloadService.state.collectAsState()
    var show by rememberSaveable { mutableStateOf(activity?.intent?.action == UpdateChecks.OPEN) }
    var logVisible by rememberSaveable { mutableStateOf(!show && checks.needsChangelog()) }
    DisposableEffect(activity) {
        val listener = androidx.core.util.Consumer<android.content.Intent> {
            if (it.action == UpdateChecks.OPEN) {
                logVisible = false
                show = true
            }
        }
        activity?.addOnNewIntentListener(listener)
        onDispose { activity?.removeOnNewIntentListener(listener) }
    }
    if (logVisible) {
        ChangelogDialog {
            checks.markChangelogSeen()
            logVisible = false
        }
    }
    LaunchedEffect(checks, logVisible) {
        checks.schedule()
        if (logVisible || show) return@LaunchedEffect
        if (checks.due()) {
            delay(2500)
            try {
                checks.check(onlyIfDue = true)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // Offline startup must not interrupt browsing.
            }
        }
        if (checks.pendingOffer() != null) show = true
    }
    val events = LocalEvents.current
    var prompted by rememberSaveable { mutableStateOf(false) }
    if (!show && !logVisible && !prompted && events != null) {
        events.offer?.let { item ->
            BulletinDialog(item) {
                events.read(item)
                prompted = true
            }
        }
    }
    if (!show) return
    val info = remember(show) { checks.cached() }
    if (info == null) {
        LaunchedEffect(Unit) { show = false }
        return
    }
    LaunchedEffect(info) { checks.markOffered(info) }
    AlertDialog(onDismissRequest = { show = false }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            UpdatePanel(info, transfer?.takeIf { it.info.assetUrl == info.assetUrl })
        }
    }, confirmButton = {
        TextButton({ show = false }) {
            Text(stringResource(if (transfer?.running == true) R.string.update_background else R.string.upd_later))
        }
    })
}
