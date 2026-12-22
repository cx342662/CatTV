package com.github.avbox.osc.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.R

@Composable
internal fun SearchModeButton(exact: Boolean, onModeChange: (Boolean) -> Unit) {
    val label = stringResource(if (exact) R.string.search_mode_exact else R.string.search_mode_broad)
    val action = stringResource(if (exact) R.string.search_to_broad else R.string.search_to_exact)
    FilterChip(
        selected = exact,
        onClick = { onModeChange(!exact) },
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        shape = RoundedCornerShape(50),
        modifier = Modifier.widthIn(min = 48.dp, max = 94.dp).semantics {
            stateDescription = label
            contentDescription = action
        },
    )
}

@Composable
internal fun NoExactResults(title: String, count: Int, topPad: Dp, running: Boolean = false, onShowAll: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(top = topPad).verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Text(
            stringResource(if (running) R.string.search_checking_exact else R.string.search_no_exact_result, title),
            textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FilledTonalButton(onClick = onShowAll) {
            Text(stringResource(R.string.search_show_broad_results, count), textAlign = TextAlign.Center)
        }
    }
}
