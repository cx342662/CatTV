package com.github.avbox.osc.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.TmdbDetail
import com.github.avbox.osc.bean.TmdbPosterChoice
import com.github.avbox.osc.util.HeroPosterSettings
import com.github.avbox.osc.util.TmdbImages

internal fun posterMatches(choice: TmdbPosterChoice, wide: Boolean, language: Int, original: String?) =
    choice.backdrop == wide && when (language) {
        1 -> choice.language.isNullOrBlank()
        2 -> choice.language == "zh"
        3 -> !original.isNullOrBlank() && choice.language == original
        else -> true
    }

@Composable
internal fun ArtworkPicker(vm: DetailViewModel, detail: TmdbDetail?, landscape: Boolean, onDismiss: () -> Unit) {
    val type = detail?.mediaType
    val id = detail?.tmdbId ?: 0
    var wide by remember { mutableStateOf(landscape) }
    var language by remember { mutableIntStateOf(0) }
    var season by remember { mutableStateOf<Int?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    val options by vm.posterChoices.collectAsState()
    val saved by vm.customHeroPoster.collectAsState()
    val active = saved["custom_hero_" + type + "_" + id + "_" + wide]
    LaunchedEffect(type, id, season, retry) { vm.loadPosterChoices(type, id, season) }
    val choices = remember(options, wide, language, detail?.originalLanguage) {
        options.orEmpty().filter { posterMatches(it, wide, language, detail?.originalLanguage) }.distinctBy { it.path }
    }
    fun select(path: String) {
        vm.chooseCustomHeroPoster(type, id, wide, path)
        if (path.isNotEmpty() && landscape == wide) HeroPosterSettings.setEnabled(false)
        onDismiss()
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.safeDrawingPadding().padding(12.dp).widthIn(max = 700.dp).fillMaxWidth()
            .heightIn(max = 680.dp), shape = RoundedCornerShape(26.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.detail_poster_choose), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = { select("") }, enabled = !active.isNullOrEmpty()) {
                        Text(stringResource(R.string.detail_poster_reset))
                    }
                    IconButton(onClick = onDismiss) { Text("×", style = MaterialTheme.typography.headlineSmall) }
                }
                key(wide, language, season) {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(if (wide) 146.dp else 96.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(bottom = 10.dp),
                    ) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Column {
                                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(R.string.poster_portrait, R.string.poster_backdrop).forEachIndexed { i, label ->
                                        FilterChip(wide == (i == 1), { wide = i == 1; season = null }, { Text(stringResource(label)) })
                                    }
                                }
                                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(R.string.poster_language_all, R.string.poster_textless,
                                        R.string.poster_chinese, R.string.poster_original).forEachIndexed { i, label ->
                                        FilterChip(language == i, { language = i }, { Text(stringResource(label)) })
                                    }
                                }
                                if (!wide && type == "tv" && !detail?.seasons.isNullOrEmpty()) {
                                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        FilterChip(season == null, { season = null }, { Text(stringResource(R.string.poster_series)) })
                                        detail?.seasons?.forEach { item ->
                                            FilterChip(season == item.seasonNumber, { season = item.seasonNumber },
                                                { Text(stringResource(R.string.poster_season, item.seasonNumber)) })
                                        }
                                    }
                                }
                            }
                        }
                        if (choices.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                            Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                if (options == null && id > 0) CircularProgressIndicator()
                                else {
                                    Text(stringResource(R.string.poster_no_matching))
                                    if (options.isNullOrEmpty() && id > 0)
                                        TextButton(onClick = { retry++ }) { Text(stringResource(R.string.common_retry)) }
                                }
                            }
                        }
                        items(choices, key = { it.path }) { choice ->
                            val shape = RoundedCornerShape(14.dp)
                            val isCurrent = choice.path == active
                            val colors = MaterialTheme.colorScheme
                            Box(Modifier.aspectRatio(if (wide) 16f / 9f else 2f / 3f).clip(shape)
                                .background(colors.surfaceContainerHighest)
                                .then(if (isCurrent) Modifier.border(3.dp, colors.primary, shape) else Modifier)
                                .clickable { select(choice.path) }) {
                                AsyncImage(TmdbImages.imageUrl(choice.path, false), stringResource(R.string.detail_poster_choose),
                                    modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                if (isCurrent) Text("✓", Modifier.align(Alignment.TopEnd).padding(6.dp)
                                    .background(colors.primary, RoundedCornerShape(12.dp)).padding(horizontal = 7.dp),
                                    color = colors.onPrimary)
                            }
                        }
                    }
                }
            }
        }
    }
}
