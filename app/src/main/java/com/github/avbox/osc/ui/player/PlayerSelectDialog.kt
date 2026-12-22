package com.github.avbox.osc.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.player.state.SelectDialogState

@Composable
fun PlayerSelectDialog(
    dialogState: SelectDialogState,
    onDismiss: () -> Unit,
) {
    if (dialogState.orientation != null) {
        PlayerAspectPanel(dialogState, onDismiss)
        return
    }
    PlayerPanel(onDismiss) { _, _ ->
        val dismiss = LocalPlayerSheetDismiss.current
        PlayerPanelHeader(dialogState.tip)
        val selected = dialogState.defaultIndex
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp),
            state = androidx.compose.foundation.lazy.rememberLazyListState(selected.coerceIn(0, dialogState.items.lastIndex.coerceAtLeast(0))),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(dialogState.items.size) { index ->
                SheetButton(
                    text = dialogState.items[index],
                    selected = index == selected,
                    onClick = {
                        if (index != selected) dialogState.onSelected(index)
                        dismiss()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
