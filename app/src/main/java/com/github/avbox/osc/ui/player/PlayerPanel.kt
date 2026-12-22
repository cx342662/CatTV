package com.github.avbox.osc.ui.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.R

@Composable
internal fun PlayerPanel(
    onDismiss: () -> Unit,
    fromEnd: Boolean? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.(side: Boolean, height: Dp) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val side = fromEnd ?: (maxWidth > maxHeight)
        val maxPanelWidth = if (maxWidth >= 1000.dp) 480.dp else 408.dp
        val width = if (side) (maxWidth * .43f).coerceIn(304.dp, maxPanelWidth) else 520.dp
        val height = if (side) maxHeight else maxHeight * .78f
        PlayerDialog(onDismiss, if (side) Alignment.CenterEnd else Alignment.BottomCenter, scrimAlpha = .12f) {
            PlayerPanelSurface(
                modifier.safeDrawingPadding().padding(horizontal = if (side) 0.dp else 8.dp, vertical = 8.dp)
                    .width(width).height(height),
                side,
            ) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val available = maxHeight
                    Column(Modifier.fillMaxSize()) { content(side, available) }
                }
            }
        }
    }
}

@Composable
internal fun PlayerPanelSurface(modifier: Modifier, side: Boolean = false, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val light = colors.surfaceContainer.luminance() > .5f
    Surface(
        modifier = modifier,
        shape = if (side) RoundedCornerShape(topStart = 22.dp, bottomStart = 22.dp) else RoundedCornerShape(22.dp),
        color = colors.surfaceContainer.copy(alpha = if (light) .89f else .84f),
        contentColor = colors.onSurface,
        border = BorderStroke(.5.dp, colors.onSurface.copy(alpha = .14f)),
        content = content,
    )
}

@Composable
internal fun PlayerPanelHeader(title: String, action: @Composable () -> Unit = {}) {
    val dismiss = LocalPlayerSheetDismiss.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        action()
        TextButton(onClick = dismiss) { Text(stringResource(R.string.common_done)) }
    }
}
