package com.github.avbox.osc.ui.page

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.compose.AsyncImage
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.SourceProbeResult

@Composable
internal fun SourceAvatar(name: String, icon: String?, small: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    var failed by remember(icon) { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }
    Box(Modifier.onGloballyPositioned { visible = !it.boundsInWindow().isEmpty }.size(if (small) 30.dp else 36.dp).clip(CircleShape).background(colors.secondaryContainer),
        contentAlignment = Alignment.Center) {
        if (icon != null && icon.startsWith("emoji:")) {
            Text(icon.removePrefix("emoji:"), style = MaterialTheme.typography.titleMedium)
        } else if (icon.isNullOrBlank() || failed) {
            val text = name.trim().ifEmpty { "?" }
            Text(text.substring(0, text.offsetByCodePoints(0, 1)), color = colors.onSecondaryContainer,
                style = MaterialTheme.typography.titleSmall, maxLines = 1)
        } else {
            val state by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
            if (visible && state.isAtLeast(Lifecycle.State.RESUMED))
                AsyncImage(imageLoader = IconFeed.images(LocalContext.current), model = icon, contentDescription = null, modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit, onError = { failed = true })
        }
    }
    Spacer(Modifier.width(if (small) 8.dp else 10.dp))
}

@Composable
internal fun OrderSourcesButton(onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Icon(painterResource(R.drawable.ic_episode_reverse), null, Modifier.size(18.dp))
        Spacer(Modifier.width(4.dp))
        Text(stringResource(R.string.subscription_sort))
    }
}

internal fun subscriptionIcon(
    url: String, remote: Map<String, SourceProbeResult>, local: Map<String, LocalSubscription>,
): String = SubscriptionIcons.selected(url).ifBlank {
    remote[url]?.icon.orEmpty().ifBlank { local[url]?.icon.orEmpty() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SubscriptionOrderSheet(
    entries: List<String>, active: String, icon: (String) -> String,
    dismiss: () -> Unit, save: (List<String>) -> Unit,
) {
    ModalBottomSheet(onDismissRequest = dismiss, sheetGesturesEnabled = false,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        SubscriptionOrderDraft(entries, active, icon, dismiss, save)
    }
}

@Composable
internal fun SubscriptionOrderDraft(
    entries: List<String>, active: String, icon: (String) -> String,
    dismiss: () -> Unit, save: (List<String>) -> Unit,
) {
    val titles = remember(entries) { entries.associateWith { parseSubscribe(it) } }
    val saver = listSaver<List<String>, Int>(
        save = { items -> items.map { entries.indexOf(it) } },
        restore = { order -> order.mapNotNull(entries::getOrNull).takeIf { it.size == entries.size } ?: entries },
    )
    var draft by rememberSaveable(entries, stateSaver = saver) { mutableStateOf(entries) }
    var dragging by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().heightIn(max = 720.dp).padding(horizontal = 14.dp).padding(bottom = 12.dp)) {
        Row(Modifier.padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.subscription_sort), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold)
            IconButton(onClick = dismiss) { Icon(Icons.Rounded.Close, stringResource(R.string.common_cancel)) }
            FilledTonalButton(onClick = { save(draft) }, enabled = !dragging) { Text(stringResource(R.string.common_save)) }
        }
        Text(stringResource(R.string.subscription_sort_hint), Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        DraggableRows(draft, { it }, { titles.getValue(it).displayTitle() }, { dragging = it }, { from, to ->
            draft = draft.toMutableList().apply { add(to, removeAt(from)) }
        }) { raw, _, title, _ ->
            val source = titles.getValue(raw)
            val current = active == source.url
            SourceAvatar(title, icon(source.url))
            Text(title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge, color = if (current) colors.primary else colors.onSurface,
                fontWeight = if (current) FontWeight.Bold else FontWeight.Normal)
        }
    }
}
