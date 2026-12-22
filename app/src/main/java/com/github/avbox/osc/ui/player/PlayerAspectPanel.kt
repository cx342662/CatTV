package com.github.avbox.osc.ui.player

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.avbox.osc.R
import com.github.avbox.osc.player.state.SelectDialogState

@Composable
internal fun PlayerAspectPanel(state: SelectDialogState, onDismiss: () -> Unit) {
    PlayerPanel(onDismiss, modifier = Modifier.testTag("aspect-panel")) { _, _ ->
        PlayerPanelHeader(state.tip)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(0 until minOf(4, state.items.size), 4 until state.items.size).forEach { indices ->
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (index in indices) AspectOption(state.items[index], index == state.defaultIndex) { state.onSelected(index) }
                }
            }
            Text(stringResource(R.string.player_scale_mode_hint), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, lineHeight = 14.sp)
            Text(stringResource(R.string.player_direction_title), color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            state.orientation?.let { choice ->
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    choice.options.forEachIndexed { index, label -> AspectOption(label, choice.selected == index) { choice.onSelect(index) } }
                }
            }
            Text(listOf(state.helperText, stringResource(R.string.player_direction_hint)).filter { it.isNotEmpty() }.joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, lineHeight = 14.sp)
        }
    }
}

@Composable
private fun AspectOption(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = onClick, shape = RoundedCornerShape(14.dp),
        color = if (selected) colors.primary else colors.surfaceBright.copy(.78f),
        contentColor = if (selected) colors.onPrimary else colors.onSurface) {
        Text(label, Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}
