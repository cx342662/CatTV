package com.github.avbox.osc.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.Movie

@Composable
internal fun CardLayoutPreview(videos: List<Movie.Video>, progress: (Movie.Video) -> Int?, onDismiss: () -> Unit, onClick: (Movie.Video) -> Unit, onChoose: (Int) -> Unit, selected: Int = -1, layouts: List<Int> = com.github.avbox.osc.util.referenceHomeCardLayouts, scroll: androidx.compose.foundation.lazy.LazyListState = rememberLazyListState()) {
    val patterns = stringArrayResource(R.array.card_preview_patterns)
    val names = listOf(stringResource(R.string.card_preview_portrait), stringResource(R.string.card_preview_landscape)) + patterns.toList() + stringResource(R.string.card_preview_compact) + stringResource(R.string.card_portrait_deck)
    val descriptions = stringArrayResource(R.array.card_view_descriptions)
    val collectionNames = stringArrayResource(R.array.card_collection_styles)
    val order = layouts
    val special = stringArrayResource(R.array.showcase_titles)
    val hints = stringArrayResource(R.array.showcase_hints)
    val newViews = mapOf(
        38 to (R.string.discovery_filmstrip to R.string.discovery_filmstrip_info),
        39 to (R.string.discovery_journal to R.string.discovery_journal_info),
        40 to (R.string.discovery_arch to R.string.discovery_arch_info),
        41 to (R.string.discovery_twins to R.string.discovery_twins_info),
    )
    val scope = rememberCoroutineScope()
    CardPickerSheet(stringResource(R.string.card_select_view), onDismiss, backLabel = R.string.common_cancel) {
        if (20 in order) {
            androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                newViews.forEach { (id, labels) ->
                    val target = order.indexOf(id)
                    if (target >= 0) item(key = "view-$id") {
                        SuggestionChip(onClick = { scope.launch { scroll.animateScrollToItem(target) } },
                            label = { Text(stringResource(labels.first)) })
                    }
                }
                items(special.size) { position ->
                    val i = (position + 5) % special.size
                    val target = order.indexOf(20+i)
                    if (target >= 0) SuggestionChip(onClick = {
                        scope.launch { scroll.animateScrollToItem(target) }
                    }, label = { Text(special[i]) })
                }
            }
        }
        LazyColumn(Modifier.weight(1f), state = scroll, contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            items(order.size, key = { order[it] }) { index ->
                val layout = order[index]
                val view = newViews[layout]
                Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, border = if (selected == layout) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null, modifier = Modifier.fillMaxWidth().clickable { onChoose(layout) }) {
                    Column(Modifier.padding(top = 14.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(Modifier.padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(if (view != null) stringResource(view.first) else if (layout in 20..37) special[layout-20] else if (layout >= 15) collectionNames[layout - 15] else if (layout == 6) stringResource(R.string.card_top_information) else names[layout], fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Text(if (view != null) stringResource(view.second) else if (layout in 20..37) hints[layout-20] else if(layout >= 15) stringArrayResource(R.array.navigation_descriptions)[layout - 15] else descriptions[layout], fontSize = 13.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        HomeCardCollection(layout, videos, progress, { onChoose(layout) }, edgePadding = 16.dp, onCollectionClick = { onChoose(layout) })
                    }
                }
            }
        }
    }
}
