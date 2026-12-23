package com.github.avbox.osc.ui.page

import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.github.avbox.osc.R
import com.github.avbox.osc.ui.components.CardPickerSheet
import java.net.URI
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import com.github.avbox.osc.util.LibraryAccount
import com.github.avbox.osc.util.LibraryItem
import com.github.avbox.osc.util.PersonalLibrary
import kotlinx.coroutines.*
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.github.avbox.osc.player.core.OkHttpDataSource
import androidx.compose.ui.text.input.PasswordVisualTransformation

internal fun serverAddress(raw: String): String? = runCatching {
    val uri = URI(raw.trim())
    require(uri.scheme?.lowercase() in listOf("http", "https") && !uri.host.isNullOrBlank())
    require(uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null)
    require(uri.port == -1 || uri.port in 1..65535)
    uri.toASCIIString().trimEnd('/') + "/"
}.getOrNull()

@Composable
internal fun PersonalMedia(emby: Boolean, close: () -> Unit) {
    val context = LocalContext.current
    val handler = LocalUriHandler.current
    val prefs = remember(context) { context.getSharedPreferences("media_servers", 0) }
    var previous by remember { mutableStateOf(prefs.getStringSet("addresses", emptySet()).orEmpty().toList()) }
    var desktop by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf<String?>(null) }
    var form by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    val url = active
    if (url != null) {
        var browser by remember { mutableStateOf<WebView?>(null) }
        Dialog(onDismissRequest = {
            val web = browser
            if (web != null && web.canGoBack()) web.goBack() else active = null
        }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize()) {
                Column {
                    Row {
                        TextButton(onClick = { active = null }) { Text(stringResource(R.string.common_back)) }
                        TextButton(onClick = { runCatching { handler.openUri(url) } }) { Text(stringResource(R.string.media_browser)) }
                    }
                    AndroidView(factory = { ctx ->
                        WebView(ctx).apply {
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.domStorageEnabled = true
                            settings.javaScriptEnabled = true
                            if (desktop) {
                                settings.userAgentString = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"
                                settings.useWideViewPort = true
                                settings.loadWithOverviewMode = true
                                settings.builtInZoomControls = true
                                settings.displayZoomControls = false
                            }
                            webViewClient = WebViewClient()
                            browser = this
                            loadUrl(url)
                        }
                    }, modifier = Modifier.fillMaxWidth().weight(1f), onRelease = { it.stopLoading(); it.destroy() })
                }
            }
        }
        return
    }
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var accounts by remember { mutableStateOf(emptyList<LibraryAccount>()) }
    var current by remember { mutableStateOf<LibraryAccount?>(null) }
    var trail by remember { mutableStateOf(emptyList<LibraryItem>()) }
    var entries by remember { mutableStateOf(emptyList<LibraryItem>()) }
    var playing by remember { mutableStateOf<LibraryItem?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    fun work(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = ""
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                error = context.getString(if (e is PersonalLibrary.Status && e.code in listOf(401,403)) R.string.lib_denied else R.string.lib_failed) +
                    if (e is PersonalLibrary.Status) " (HTTP " + e.code + ")" else ""
            } finally { busy = false }
        }
    }
    suspend fun refresh() {
        accounts = withContext(Dispatchers.IO) { PersonalLibrary.all().filter { it.emby == emby } }
    }
    LaunchedEffect(emby) { work { refresh() } }
    suspend fun open(account: LibraryAccount, folders: List<LibraryItem>) {
        entries = withContext(Dispatchers.IO) { PersonalLibrary.list(account, folders.lastOrNull()?.path.orEmpty()) }
        trail = folders
        current = account
    }
    fun back() {
        when {
            busy -> close()
            trail.isNotEmpty() -> work { open(requireNotNull(current), trail.dropLast(1)) }
            current != null -> { current = null; entries = emptyList(); error = "" }
            else -> close()
        }
    }
    val account = current
    val video = playing
    if (video != null && account != null) {
        LibraryPlayback(account, video) { playing = null }
        return
    }
    if (form) {
        val initial = remember { runCatching { URI(address) }.getOrNull() }
        var host by remember { mutableStateOf(initial?.host.orEmpty()) }
        var secure by remember { mutableStateOf(initial?.scheme != "http") }
        var port by remember { mutableStateOf(initial?.port?.takeIf { it > 0 }?.toString().orEmpty()) }
        var path by remember { mutableStateOf(initial?.rawPath.orEmpty().trim('/')) }
        var reveal by remember { mutableStateOf(false) }
        val valid = libraryEndpoint(host,secure,port,path)
        fun cancel() { if (!busy) { password = ""; form = false; error = "" } }
        AlertDialog(onDismissRequest = ::cancel, title = { Text(if (emby) "Emby" else "WebDAV") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(host, { raw ->
                        val uri = if (raw.contains("://")) serverAddress(raw)?.let { URI(it) } else null
                        if (uri != null) {
                            host = uri.host; secure = uri.scheme.equals("https",true)
                            port = uri.port.takeIf { it > 0 }?.toString().orEmpty()
                            path = uri.rawPath.trim('/')
                        } else host = raw
                    }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.library_host)) }, singleLine = true)
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton({ secure = !secure }, Modifier.weight(1f), contentPadding = PaddingValues(4.dp)) { Text(if (secure) "HTTPS ⇄" else "HTTP ⇄") }
                        OutlinedTextField(port, { port = it }, Modifier.weight(1f), singleLine = true,
                            label = { Text(stringResource(R.string.library_port)) }, placeholder = { Text(if (secure) "443" else "80") })
                    }
                    OutlinedTextField(path, { path = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.library_path)) })
                    if (host.isNotBlank()) Text(valid ?: stringResource(R.string.media_invalid), style = MaterialTheme.typography.bodySmall)
                    if (!secure) Text(stringResource(R.string.lib_http), color = MaterialTheme.colorScheme.error)
                    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.lib_user)) })
                    OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), singleLine = true,
                        visualTransformation = if (reveal) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = { TextButton({ reveal = !reveal }) { Text(stringResource(if (reveal) R.string.library_hide else R.string.library_show)) } },
                        label = { Text(stringResource(R.string.lib_pass)) })
                    OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.library_note)) })
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (error.isNotBlank()) Text(error,color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(::cancel, enabled = !busy) { Text(stringResource(R.string.common_cancel)) } },
            confirmButton = {
                TextButton(enabled = !busy && valid != null && name.isNotBlank(), onClick = {
                            val user = name.trim()
                            val pw = password
                            work {
                                val saved = withContext(Dispatchers.IO) { PersonalLibrary.login(requireNotNull(valid),user,pw,emby,note.trim()) }
                                val first = withContext(Dispatchers.IO) {
                                    val list = PersonalLibrary.list(saved,"")
                                    PersonalLibrary.store(saved,false)
                                    list
                                }
                                password = ""; name = ""; address = ""
                                refresh()
                                entries = first
                                current = saved; form = false
                            }
                }) { Text(stringResource(R.string.lib_connect)) }
            })
        return
    }
    CardPickerSheet(trail.lastOrNull()?.title ?: account?.name ?: stringResource(if (emby) R.string.media_server else R.string.media_drives), ::back) {
        val names = stringResource(R.string.media_providers).split(',')
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (error.isNotBlank()) Text(error, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
        key(account,trail) {
            val state = androidx.compose.foundation.lazy.rememberLazyListState()
            LazyColumn(Modifier.fillMaxWidth().imePadding().padding(horizontal = 16.dp), state = state, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (account != null) {
                    if (entries.isEmpty()) item { Text(stringResource(R.string.lib_empty)) }
                    items(entries) { item ->
                        Card(enabled = !busy, onClick = {
                            if (item.folder) work { open(account,trail + item) } else playing = item
                        }, modifier = Modifier.fillMaxWidth()) {
                            Text((if (item.folder) "▸  " else "▶  ") + item.title, Modifier.padding(16.dp))
                        }
                    }
                } else {
                    items(accounts) { saved ->
                        ElevatedCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(14.dp)) {
                                Text(saved.note.ifBlank { saved.name }, style = MaterialTheme.typography.titleMedium)
                                Text(saved.name + "  ·  " + saved.base, style = MaterialTheme.typography.bodySmall)
                                Row {
                                    Button(enabled = !busy, onClick = { work { open(saved, emptyList()) } }) {
                                        Text(stringResource(if (emby) R.string.lib_views else R.string.lib_files))
                                    }
                                    TextButton(enabled = !busy, onClick = {
                                        address = saved.base; name = saved.name; password = ""
                                        note = saved.note; error = ""; form = true
                                    }) { Text(stringResource(R.string.lib_edit)) }
                                    TextButton(enabled = !busy, onClick = {
                                        work {
                                            withContext(Dispatchers.IO) {
                                                PersonalLibrary.store(saved,true)
                                                runCatching { PersonalLibrary.logout(saved) }
                                            }
                                            refresh()
                                        }
                                    }) { Text(stringResource(R.string.lib_remove)) }
                                }
                            }
                        }
                    }
                    if (!emby) {
                        val sites = listOf("https://pan.quark.cn/", "https://drive.uc.cn/", "https://pan.baidu.com/", "https://www.alipan.com/", "https://115.com/")
                        items(names.zip(sites)) { (provider, site) ->
                            if (provider == names.last()) Text(stringResource(R.string.library_extra), style = MaterialTheme.typography.titleSmall)
                            OutlinedCard(Modifier.fillMaxWidth(), shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp)) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                        Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                                            Text(provider.take(1), Modifier.padding(12.dp), style = MaterialTheme.typography.titleMedium)
                                        }
                                        Text(provider, Modifier.weight(1f).padding(start = 10.dp), style = MaterialTheme.typography.titleMedium)
                                        Text(stringResource(R.string.library_web), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                                    }
                                    Text(stringResource(R.string.library_tip), style = MaterialTheme.typography.bodySmall)
                                    HorizontalDivider()
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        FilledTonalButton(onClick = { desktop = true; active = site }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(4.dp)) {
                                            Text(stringResource(R.string.library_scan))
                                        }
                                        Button(onClick = { desktop = false; active = site }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(4.dp)) {
                                            Text(stringResource(R.string.lib_files))
                                        }
                                    }
                                }
                            }
                        }
                    }
                    item {
                        Button(onClick = { address = ""; name = ""; password = ""; note = ""; error = ""; form = true }, modifier = Modifier.fillMaxWidth()) {
                            Text("＋ " + stringResource(R.string.library_add) + if (emby) " Emby" else " WebDAV")
                        }
                        if (emby) previous.forEach { old ->
                            Row {
                                TextButton(onClick = { address = old; form = true }, modifier = Modifier.weight(1f)) { Text(old) }
                                TextButton(onClick = {
                                    previous = previous - old
                                    prefs.edit().putStringSet("addresses",previous.toSet()).apply()
                                }) { Text(stringResource(R.string.media_delete)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun LibraryPlayback(account: LibraryAccount, item: LibraryItem, close: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    var failed by remember { mutableStateOf(false) }
    val player = remember(account,item) {
        val factory = OkHttpDataSource.Factory(account.client(stream = true))
        ExoPlayer.Builder(context).setMediaSourceFactory(DefaultMediaSourceFactory(factory)).build().apply {
            addListener(object : androidx.media3.common.Player.Listener {
                override fun onPlayerError(error: androidx.media3.common.PlaybackException) { failed = true }
            })
            setMediaItem(androidx.media3.common.MediaItem.fromUri(item.path))
            prepare()
            playWhenReady = true
        }
    }
    DisposableEffect(player,lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) player.pause()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); player.release() }
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column {
                TextButton(onClick = close) { Text(stringResource(R.string.common_back) + "   " + item.title, maxLines = 1) }
                if (failed) Text(stringResource(R.string.lib_failed))
                AndroidView(factory = { PlayerView(it).also { view -> view.player = player } }, modifier = Modifier.fillMaxWidth().weight(1f))
            }
        }
    }
}

internal fun libraryEndpoint(host: String, secure: Boolean, port: String, path: String): String? {
    val authority = host.trim()
    if (authority.isEmpty() || authority.any { it in "/?#@" }) return null
    if (port.isNotEmpty() && (port.toIntOrNull() ?: 0) !in 1..65535) return null
    val scheme = if (secure) "https://" else "http://"
    return serverAddress(scheme + authority + (if (port.isEmpty()) "" else ":" + port) + "/" + path.trim().trim('/'))
}
