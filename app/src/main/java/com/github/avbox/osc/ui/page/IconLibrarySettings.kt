package com.github.avbox.osc.ui.page

import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun IconLibrarySettings() {
    val context = LocalContext.current
    var chosen by remember { mutableStateOf<String?>(null) }
    IconBrowser(selected = chosen, embedded = true) { chosen = it }
    chosen?.let { icon ->
        val targets = remember { SubscriptionIcons.targets() }
        AlertDialog(
            onDismissRequest = { chosen = null },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (icon.isNotEmpty()) SourceAvatar("", icon)
                    Text(stringResource(if (icon.isEmpty()) R.string.sub_icon_default else R.string.icon_assign))
                }
            },
            text = {
                if (targets.isEmpty()) Text(stringResource(R.string.home_no_source))
                else LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
                    items(targets, key = { it.second.url }) { (mode, source) ->
                        Row(Modifier.fillMaxWidth().clickable {
                            val saved = SubscriptionIcons.save(source.url, icon)
                            Toast.makeText(context, if (saved) R.string.icon_applied else R.string.icon_save_failed,
                                Toast.LENGTH_SHORT).show()
                            if (saved) chosen = null
                        }.padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(if (mode == SubscribeMode.Live) R.string.common_live else R.string.common_vod),
                                color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                            Text(source.displayTitle(), Modifier.weight(1f).padding(start = 12.dp),
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { chosen = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

@Composable
internal fun IconCacheButton() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    TextButton(enabled = !clearing, onClick = { confirm = true }) {
        if (clearing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        else Text(stringResource(R.string.icon_cache_clear))
    }
    if (!confirm) return
    val bytes by produceState<Long?>(initialValue = null) {
        try {
            value = IconFeed.imageCacheBytes(context.applicationContext)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A size estimate is optional. Keep clearing available for damaged caches.
        }
    }
    AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(stringResource(R.string.icon_cache_clear)) },
        text = {
            Column {
                bytes?.let { Text(Formatter.formatFileSize(context, it), style = MaterialTheme.typography.headlineSmall) }
                Text(stringResource(R.string.icon_cache_note), Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = {
            TextButton(onClick = {
                confirm = false
                clearing = true
                scope.launch {
                    try {
                        IconFeed.clearImageCache(context.applicationContext)
                        Toast.makeText(context, R.string.toast_cache_cleared, Toast.LENGTH_SHORT).show()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        Toast.makeText(context, R.string.icon_cache_failed, Toast.LENGTH_SHORT).show()
                    } finally {
                        clearing = false
                    }
                }
            }) { Text(stringResource(R.string.settings_clear_cache)) }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.common_cancel)) } },
    )
}
