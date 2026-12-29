package com.github.avbox.osc.ui.page

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.R
import com.github.avbox.osc.ui.components.CardPickerSheet
import java.net.URI
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import com.github.avbox.osc.util.LibraryAccount
import com.github.avbox.osc.util.LibraryItem
import com.github.avbox.osc.util.PersonalLibrary
import kotlinx.coroutines.*
import androidx.compose.ui.text.input.PasswordVisualTransformation

internal fun serverAddress(raw: String): String? = runCatching {
    val uri = URI(raw.trim())
    require(uri.scheme?.lowercase() in listOf("http", "https") && !uri.host.isNullOrBlank())
    require(uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null)
    require(uri.port == -1 || uri.port in 1..65535)
    uri.toASCIIString().trimEnd('/') + "/"
}.getOrNull()

@Composable
internal fun EmbyServers(
    connected: (LibraryAccount, List<LibraryItem>) -> Unit,
    removed: (LibraryAccount) -> Unit,
    close: () -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("media_servers", 0) }
    var previous by remember { mutableStateOf(prefs.getStringSet("addresses", emptySet()).orEmpty().toList()) }
    var form by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var accounts by remember { mutableStateOf(emptyList<LibraryAccount>()) }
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
                error = libraryFailure(context, e)
            } finally { busy = false }
        }
    }
    suspend fun refresh() {
        accounts = withContext(Dispatchers.IO) { PersonalLibrary.all() }
    }
    LaunchedEffect(Unit) { work { refresh() } }
    suspend fun open(account: LibraryAccount) {
        connected(account,withContext(Dispatchers.IO) { PersonalLibrary.list(account,"") })
    }
    if (form) {
        val initial = remember { runCatching { URI(address) }.getOrNull() }
        var host by remember { mutableStateOf(initial?.host.orEmpty()) }
        var secure by remember { mutableStateOf(initial?.scheme != "http") }
        var port by remember { mutableStateOf(initial?.port?.takeIf { it > 0 }?.toString().orEmpty()) }
        var path by remember { mutableStateOf(initial?.rawPath.orEmpty().trim('/')) }
        var reveal by remember { mutableStateOf(false) }
        val valid = libraryEndpoint(host, secure, port, path)
        fun cancel() { if (!busy) { password = ""; form = false; error = "" } }
        AlertDialog(onDismissRequest = ::cancel, title = { Text(stringResource(R.string.media_server)) },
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
                        val saved = withContext(Dispatchers.IO) {
                            PersonalLibrary.login(requireNotNull(valid), user, pw, note.trim())
                        }
                        val first = withContext(Dispatchers.IO) {
                            val list = PersonalLibrary.list(saved,"")
                            PersonalLibrary.store(saved,false)
                            list
                        }
                        password = ""; name = ""; address = ""
                        refresh()
                        form = false; connected(saved,first)
                    }
                }) { Text(stringResource(R.string.lib_connect)) }
            })
        return
    }
    CardPickerSheet(stringResource(R.string.media_server), close) {
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (error.isNotBlank()) Text(error, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
        LazyColumn(
            Modifier.fillMaxWidth().imePadding().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Button(onClick = { address = ""; name = ""; password = ""; note = ""; error = ""; form = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("＋ " + stringResource(R.string.library_add) + " Emby")
                }
            }
            item {
                Text(stringResource(R.string.emby_search_scope), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(accounts) { saved ->
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Text(saved.note.ifBlank { saved.name }, style = MaterialTheme.typography.titleMedium)
                        Text(saved.name + "  ·  " + saved.base, style = MaterialTheme.typography.bodySmall)
                        Row {
                            Button(enabled = !busy, onClick = { work { open(saved) } }) {
                                Text(stringResource(R.string.library_use_home))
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
                                    removed(saved); refresh()
                                }
                            }) { Text(stringResource(R.string.lib_remove)) }
                        }
                    }
                }
            }
            items(previous) { old ->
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

internal fun libraryFailure(context: android.content.Context, e: Exception): String {
    val code = (e as? PersonalLibrary.Status)?.code
    val reason = when {
        code == 401 || code == 403 -> R.string.lib_denied
        code in listOf(404,405,301,302,307,308) || e is org.json.JSONException || e is IllegalArgumentException -> R.string.library_path_error
        e is javax.net.ssl.SSLException -> R.string.library_tls
        e is java.net.UnknownHostException || e is java.net.ConnectException || e is java.net.SocketTimeoutException -> R.string.library_network
        else -> R.string.lib_failed
    }
    return context.getString(reason) + if (code != null) " (HTTP $code)" else ""
}

internal fun libraryEndpoint(host: String, secure: Boolean, port: String, path: String): String? {
    val authority = host.trim()
    if (authority.isEmpty() || authority.any { it in "/?#@" }) return null
    if (port.isNotEmpty() && (port.toIntOrNull() ?: 0) !in 1..65535) return null
    val scheme = if (secure) "https://" else "http://"
    return serverAddress(scheme + authority + (if (port.isEmpty()) "" else ":" + port) + "/" + path.trim().trim('/'))
}
