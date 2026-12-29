package com.github.avbox.osc.ui.music

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.R
import kotlinx.coroutines.launch

@Composable
internal fun PasteLyricsDialog(onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    var invalid by remember { mutableStateOf(false) }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val edit: (String) -> Unit = {
        invalid = it.length > 65_536 || '\u0000' in it
        if (!invalid) text = it
    }
    BackHandler(onBack = onDismiss)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(Modifier.matchParentSize().background(Color(0x850B1F30))
            .clickable(interactionSource = null, indication = null, onClick = onDismiss))
        Surface(
            modifier = Modifier.safeDrawingPadding().imePadding().padding(horizontal = 18.dp, vertical = 8.dp)
                .widthIn(max = 460.dp).fillMaxWidth().heightIn(max = 356.dp),
            shape = RoundedCornerShape(26.dp),
        ) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.music_lyrics_paste), Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge)
                    TextButton(enabled = text.isEmpty(), onClick = {
                        scope.launch {
                            val clip = clipboard.getClipEntry()?.clipData
                            val value = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text
                            if (value.isNullOrBlank()) invalid = true else edit(value.toString())
                        }
                    }) { Text(stringResource(android.R.string.paste)) }
                }
                OutlinedTextField(
                    value = text, onValueChange = edit,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    placeholder = { Text(stringResource(R.string.music_lyrics_paste_hint)) },
                    shape = RoundedCornerShape(16.dp), isError = invalid,
                )
                if (invalid) Text(stringResource(R.string.music_lyrics_text_error),
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
                    Spacer(Modifier.width(8.dp))
                    Button(enabled = text.isNotBlank() && !invalid, onClick = { onSave(text) }) {
                        Text(stringResource(R.string.common_save))
                    }
                }
            }
        }
    }
}
