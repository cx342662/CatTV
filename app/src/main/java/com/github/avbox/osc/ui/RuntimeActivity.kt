package com.github.avbox.osc.ui


import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.BuildConfig
import com.github.avbox.osc.R
import com.github.avbox.osc.runtime.node.NodePackage
import com.github.avbox.osc.runtime.node.NodeTasks
import com.github.avbox.osc.ui.base.BaseActivity
import com.github.avbox.osc.ui.theme.AVBoxTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.zip.ZipFile

class RuntimeActivity : BaseActivity() {
    override fun shouldRefreshAutoSize() = true
    override fun hideSysBar() = Unit
    override fun init() {
        findViewById<ComposeView>(R.id.compose_view).setContent {
            AVBoxTheme { RuntimeSettings { finish() } }
        }
    }
}

@Composable
private fun RuntimeSettings(back: () -> Unit) {
    val c = LocalContext.current
    val status by NodeTasks.status.collectAsState()
    val busy = status.first != null
    val full = BuildConfig.BUNDLED_NODE
    val nodeSupported = com.github.avbox.osc.runtime.node.LogVar.supported
    val abi = if (android.os.Process.is64Bit()) "arm64-v8a" else "armeabi-v7a"
    val node by produceState<org.json.JSONObject?>(null, busy) {
        if (nodeSupported && !full && !busy) value = withContext(Dispatchers.IO) { runCatching { NodePackage.active(c) }.getOrNull() }
    }
    val sizes by produceState(initialValue = emptyMap<String, Long>()) {
        value = withContext(Dispatchers.IO) {
            ZipFile(c.applicationInfo.sourceDir).use { z ->
                z.entries().asSequence().filter { it.name.startsWith("lib/$abi/") }
                    .associate { it.name.substringAfterLast('/') to it.size }
            }
        }
    }
    fun mb(bytes: Long) = "%.1f MB".format(bytes / 1000000.0)
    fun size(vararg names: String) = if (sizes.isEmpty()) "…" else mb(names.sumOf { sizes[it] ?: 0L })
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) NodeTasks.run(c, uri = it, action = "导入")
    }
    var confirm by remember { mutableStateOf(false) }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("卸载 Node.js？") },
        text = { Text("依赖它的猫源将暂停使用，其他组件不受影响。") },
        confirmButton = { TextButton(onClick = { confirm = false; NodeTasks.run(c, action = "卸载") }) { Text("卸载") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } },
    )
    Column(Modifier.fillMaxSize().safeDrawingPadding().wrapContentWidth(Alignment.CenterHorizontally)
        .widthIn(max = 680.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = back) { Icon(painterResource(R.drawable.ic_arrow_left), "返回") }
            Text("运行组件管理", style = MaterialTheme.typography.titleLarge)
        }
        val version = node?.optString("nodeVersion") ?: "24.22.1"
        val amount = if (full) size("libnode.so") else node?.let { mb(it.getLong("elfSize")) } ?: "下载约 39 MB"
        if (nodeSupported) RuntimeCard("Node.js", "$version · $amount", "用于本地弹幕匹配及依赖 Node.js 的猫源。普通 JS 源无需安装。",
            if (full) "内置" else if (node == null) "未安装" else "已安装 v${node?.optInt("version")}") {
            if (!full) {
                if (busy) LinearProgressIndicator(progress = { (status.first ?: 0) / 100f }, modifier = Modifier.fillMaxWidth())
                if (status.second.isNotEmpty()) Text(status.second + (status.first?.let { " $it%" } ?: ""), style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !busy, onClick = { NodeTasks.run(c, action = if (node == null) "下载" else "更新") }) {
                        Text(if (status.second.startsWith("操作失败")) "重试下载" else if (node == null) "下载安装" else "检查更新")
                    }
                    OutlinedButton(enabled = !busy, onClick = { picker.launch(arrayOf("*/*")) }) { Text("本地导入") }
                }
                if (node != null) Row {
                    TextButton(enabled = !busy, onClick = { NodeTasks.run(c, action = "检测") }) { Text("兼容检测") }
                    TextButton(enabled = !busy, onClick = { NodeTasks.run(c, action = "重新安装") }) { Text("重新安装") }
                    TextButton(enabled = !busy, onClick = { confirm = true }) { Text("卸载") }
                }
            }
        }
        RuntimeCard("QuickJS", "Wrapper 3.2.3 · " + size("libquickjs-android-wrapper.so"), "运行轻量 JavaScript 影视源。")
        RuntimeCard("Python", "Chaquopy 3.10 · " + size("libpython3.10.so","libchaquopy_java.so"), "运行 Python 影视源。")
        if (android.os.Build.VERSION.SDK_INT >= 26 && sizes.containsKey("libmpv.so")) RuntimeCard("MPV", "libmpv 1.1.0 · " + size("libmpv.so"), "提供 MPV 播放内核。", icon = R.drawable.ic_settings_play)
        RuntimeCard("FFmpeg", "Media3 1.9.0+1 · " + size("libffmpegJNI.so","libavcodec.so","libavformat.so","libavutil.so","libavdevice.so","libavfilter.so","libswscale.so","libswresample.so"), "音视频解码及格式支持。", icon = R.drawable.ic_settings_play)
        Text("$abi · 已安装大小按主要原生库统计，不含共享依赖和缓存。", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun RuntimeCard(name: String, version: String, description: String, state: String = "内置",
    icon: Int = R.drawable.ic_settings_api, actions: @Composable () -> Unit = {}) {
    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(painterResource(icon), null, Modifier.size(24.dp))
                Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.secondaryContainer) {
                    Text(state, Modifier.padding(horizontal = 12.dp, vertical = 5.dp), style = MaterialTheme.typography.labelMedium)
                }
            }
            Text(version, style = MaterialTheme.typography.bodyMedium)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            actions()
        }
    }
}
