package com.github.avbox.osc.ui.music

import android.os.SystemClock
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.github.avbox.osc.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Date

// Only the player owns the deadline. Suspend UI ticks while playback continues in the background.
@Composable
internal fun rememberTimerSeconds(deadline: Long): State<Long> = key(deadline) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    fun left() = (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
    produceState((left() + 999L) / 1000L, lifecycle) {
        if (deadline == 0L) return@produceState
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val ms = left()
                value = (ms + 999L) / 1000L
                if (ms == 0L) break
                delay((ms - 1L) % 1000L + 1L)
            }
        }
    }
}

@Composable
internal fun MusicTimerCaption(remaining: State<Long>) {
    val seconds = remaining.value
    if (seconds <= 0) return
    Text(
        stringResource(R.string.music_sleep_remaining, formatDuration(seconds * 1000L)),
        color = Color.White, fontSize = 12.sp, lineHeight = 14.sp, maxLines = 1,
        fontWeight = FontWeight.Medium, style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
    )
}

private val timerChoices = listOf(listOf(15L, 30L, 45L), listOf(60L, 90L, null))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MusicTimerSheet(
    deadline: Long, remaining: State<Long>, dismiss: () -> Unit, onApply: (Long?) -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var custom by rememberSaveable { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    val apply: (Long?) -> Unit = { minutes ->
        if (!closing) {
            closing = true
            onApply(minutes)
            scope.launch { sheet.hide(); dismiss() }
        }
    }
    val panel = Color(0xFF201D20)
    ModalBottomSheet(
        onDismissRequest = dismiss, sheetState = sheet, sheetMaxWidth = 480.dp,
        containerColor = panel, contentColor = Color.White,
        dragHandle = { BottomSheetDefaults.DragHandle(color = Color.White.copy(.28f)) },
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).animateContentSize()
            .padding(start = 20.dp, end = 20.dp, bottom = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.cinema_timer), null,
                    Modifier.size(44.dp).background(Color.White.copy(.09f), CircleShape).padding(10.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.music_sleep_timer), Modifier.semantics { heading() },
                        fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold)
                    TimerSummary(deadline, remaining)
                }
                IconButton(onClick = { scope.launch { sheet.hide(); dismiss() } }) {
                    Icon(painterResource(R.drawable.player_ic_close), stringResource(R.string.player_panel_close),
                        Modifier.size(22.dp), tint = Color.White.copy(.75f))
                }
            }
            Spacer(Modifier.height(12.dp))
            timerChoices.forEach { row ->
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { minutes ->
                        val editing = minutes == null && custom
                        Surface(
                            onClick = { if (minutes == null) custom = !custom else apply(minutes) },
                            modifier = Modifier.weight(1f), shape = RoundedCornerShape(16.dp),
                            color = if (editing) Color.White else Color.White.copy(.09f),
                            contentColor = if (editing) panel else Color.White,
                        ) {
                            Box(Modifier.heightIn(min = 52.dp).padding(4.dp), contentAlignment = Alignment.Center) {
                                Text(if (minutes == null) stringResource(R.string.player_picture_preset_custom)
                                    else stringResource(R.string.music_sleep_minutes, minutes),
                                    textAlign = TextAlign.Center, fontWeight = FontWeight.Medium,
                                    fontSize = 15.sp, lineHeight = 20.sp)
                            }
                        }
                    }
                }
            }
            if (custom) CustomTimerInput(apply)
            if (deadline > 0L) {
                Spacer(Modifier.height(14.dp))
                TextButton(onClick = { apply(null) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.stop_timer_cancel), color = Color.White, fontSize = 15.sp)
                }
            }
        }
    }
}

@Composable
private fun TimerSummary(deadline: Long, remaining: State<Long>) {
    val status = if (deadline == 0L) stringResource(R.string.music_sleep_hint) else {
        val context = LocalContext.current
        val stopAt = remember(deadline, context) {
            android.text.format.DateFormat.getTimeFormat(context)
                .format(Date(System.currentTimeMillis() + deadline - SystemClock.elapsedRealtime()))
        }
        val seconds = remaining.value
        stringResource(R.string.stop_timer_status, seconds / 60, seconds % 60, stopAt)
    }
    Text(status, Modifier.padding(top = 3.dp), color = Color.White.copy(.72f), fontSize = 13.sp, lineHeight = 18.sp)
}

@Composable
private fun CustomTimerInput(apply: (Long) -> Unit) {
    var input by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val manager = LocalFocusManager.current
    val minutes = input.toLongOrNull()?.takeIf { it in 1L..1440L }
    val submit: () -> Unit = {
        if (minutes != null) {
            manager.clearFocus()
            apply(minutes)
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = input, onValueChange = { if (it.length <= 4 && it.all(Char::isDigit)) input = it },
            modifier = Modifier.weight(1f).focusRequester(focus), shape = RoundedCornerShape(16.dp),
            label = { Text(stringResource(R.string.stop_timer_minutes)) },
            singleLine = true, isError = input.isNotEmpty() && minutes == null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Color.White, focusedLabelColor = Color.White,
                focusedTextColor = Color.White, unfocusedTextColor = Color.White, cursorColor = Color.White),
        )
        Spacer(Modifier.width(10.dp))
        Button(onClick = submit, enabled = minutes != null, modifier = Modifier.heightIn(min = 48.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)) {
            Text(stringResource(R.string.common_confirm))
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}
