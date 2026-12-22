package com.github.avbox.osc.ui.page

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.BuildConfig
import com.github.avbox.osc.R
import com.github.avbox.osc.io.LocalInput
import com.github.avbox.osc.runtime.node.NodePackage
import com.github.avbox.osc.runtime.node.NodeTasks
import com.github.avbox.osc.ui.NodeConfigActivity
import com.github.avbox.osc.ui.RuntimeActivity
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.SettingsGroup
import com.github.avbox.osc.ui.components.SettingsRow
import com.github.avbox.osc.ui.components.TopBarActionBox
import com.github.avbox.osc.util.SpiderStorageNotice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun rememberSourcePicker(
    vm: ConfigManageViewModel,
    regular: ((Uri) -> Unit)? = null,
    onReady: (LocalInput.Ready) -> Unit,
): () -> Unit {
    val context = LocalContext.current
    var expected by rememberSaveable { mutableStateOf<String?>(null) }
    var choice by rememberSaveable { mutableStateOf<Uri?>(null) }
    var forceCat by remember { mutableStateOf(false) }
    var files by remember { mutableStateOf(emptyList<Uri>()) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        if (it.isEmpty()) expected = null
        files = it
    }
    fun pick() {
        SpiderStorageNotice.suppress()
        try {
            picker.launch(arrayOf("*/*"))
        } catch (_: android.content.ActivityNotFoundException) {
            expected = null
            Toast.makeText(context, R.string.toast_file_picker_unavailable, Toast.LENGTH_SHORT).show()
        }
    }
    val ready by rememberUpdatedState(onReady)
    val ordinary by rememberUpdatedState(regular)
    LaunchedEffect(files) {
        if (files.isEmpty()) return@LaunchedEffect
        val result = vm.readLocalFiles(context.applicationContext, files, ordinary == null || forceCat, expected)
        files = emptyList()
        expected = null
        forceCat = false
        when (result) {
            is LocalInput.Ready -> ready(result)
            is LocalInput.Error -> Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
            is LocalInput.Regular -> ordinary?.invoke(result.uri)
            is LocalInput.ChooseJs -> choice = result.uri
            is LocalInput.NeedScript -> {
                expected = result.digest
                Toast.makeText(context, R.string.cat_pick_script, Toast.LENGTH_LONG).show()
                pick()
            }
        }
    }
    choice?.let { uri ->
        AlertDialog(
            onDismissRequest = { choice = null },
            title = { Text(stringResource(R.string.cat_script_type)) },
            text = { Text(stringResource(R.string.cat_script_hint)) },
            confirmButton = {
                TextButton(onClick = { choice = null; forceCat = true; files = listOf(uri) }) {
                    Text(stringResource(R.string.cat_script_node))
                }
            },
            dismissButton = {
                TextButton(onClick = { choice = null; ordinary?.invoke(uri) }) {
                    Text(stringResource(R.string.cat_script_regular))
                }
            },
        )
    }
    return { if (files.isEmpty()) { expected = null; pick() } }
}

@Composable
internal fun CatSourceSettings(vm: ConfigManageViewModel, back: () -> Unit) {
    val context = LocalContext.current
    val active by vm.activeUrl.collectAsState()
    val opening by vm.openingLocal.collectAsState()
    val items by vm.vodItems.collectAsState()
    val current = items.firstOrNull { parseSubscribe(it).url == active }?.let(::parseSubscribe)
    val catActive = subscriptionKindHint(active) == SubscriptionKind.CAT
    val status by NodeTasks.status.collectAsState()
    val busy = status.first != null || opening != null
    val bundled = BuildConfig.BUNDLED_NODE
    val supported = com.github.avbox.osc.runtime.node.LogVar.supported
    val version by produceState<String?>(null, status.first == null) {
        value = when {
            !supported -> null
            bundled -> "24.22.1"
            else -> withContext(Dispatchers.IO) { runCatching {
                NodePackage.checked(context)
                NodePackage.active(context)?.getString("nodeVersion")
            }.getOrNull() }
        }
    }
    val pick = rememberSourcePicker(vm, onReady = vm::activateLocal)
    val runtimePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) NodeTasks.run(context, uri = it, action = context.getString(R.string.cat_runtime_import))
    }
    AppTopBarScaffold(
        titleContent = {},
        navigationIcon = { TopBarActionBox(R.drawable.ic_arrow_left, stringResource(R.string.common_back), onClick = back) },
    ) { top, bottom ->
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = top, bottom = bottom + 20.dp)
            .wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 680.dp).fillMaxWidth().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(stringResource(R.string.node_config_title), style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp))
            SettingsGroup(null) {
                SettingsRow(
                    stringResource(R.string.cat_runtime_title),
                    subtitle = version?.let { "nodejs-mobile $it · arm64-v8a" } ?: stringResource(R.string.cat_runtime_required),
                    valueText = stringResource(when {
                        !supported -> R.string.cat_runtime_unsupported
                        bundled -> R.string.cat_runtime_bundled
                        version != null -> R.string.cat_runtime_ready
                        else -> R.string.cat_runtime_install
                    }),
                    onClick = { context.startActivity(Intent(context, RuntimeActivity::class.java)) },
                )
                CatDivider()
                SettingsRow(stringResource(R.string.cat_import_title), subtitle = stringResource(R.string.cat_import_hint),
                    enabled = supported && !busy, onClick = pick)
                if (!bundled && supported) {
                    CatDivider()
                    SettingsRow(stringResource(R.string.cat_runtime_import), subtitle = stringResource(R.string.cat_runtime_file_hint),
                        enabled = !busy, onClick = { runtimePicker.launch(arrayOf("*/*")) })
                }
                if (catActive) {
                    CatDivider()
                    SettingsRow(stringResource(R.string.cat_web), subtitle = current?.displayTitle(), enabled = !busy,
                        onClick = { NodeConfigActivity.start(context) })
                }
            }
            if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            val label = opening?.let { stringResource(R.string.local_import_opening, it.name) } ?: status.second
            if (label.isNotBlank()) Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.cat_import_note), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp))
        }
    }
}

@Composable
private fun CatDivider() = HorizontalDivider(
    modifier = Modifier.padding(horizontal = 16.dp), thickness = .5.dp, color = MaterialTheme.colorScheme.outlineVariant,
)
