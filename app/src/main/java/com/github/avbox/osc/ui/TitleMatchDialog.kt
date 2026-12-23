package com.github.avbox.osc.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.TmdbSearchHit
import com.github.avbox.osc.ui.components.AVBoxBottomSheet
import com.github.avbox.osc.ui.components.LocalSheetDismiss
import com.github.avbox.osc.ui.components.LocalSheetDismissThen
import com.github.avbox.osc.util.TmdbImages
import kotlinx.coroutines.CancellationException
import java.util.Locale

@Composable
internal fun resumeCaption(vm: DetailViewModel): String? {
    val resume by vm.resumeMs.collectAsState()
    val snapshot by vm.vodUi.collectAsState()
    val info = snapshot?.info
    val list = info?.seriesMap?.get(info.playFlag).orEmpty()
    val index = info?.playIndex ?: 0
    val episode = remember(list, index, info?.reverseSort) {
        if (list.size > 1) episodeLabels(episodeNumbersFor(list), info?.reverseSort == true).getOrNull(index) else null
    }
    if (resume <= 0) return null
    val seconds = resume / 1000
    val time = if (seconds >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
        else String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
    return if (episode != null) stringResource(R.string.detail_episode_cover_number, episode) + " · " + time else time
}

@Composable
internal fun TabletPlayButton(vm: DetailViewModel, onPlay: () -> Unit) {
    val label = resumeCaption(vm)
    val resume = label != null
    Column(Modifier.width(154.dp).heightIn(min = 48.dp).clip(CircleShape)
        .background(Color(0xFFE4F0FF)).clickable(onClick = onPlay).padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Icon(painterResource(R.drawable.player_ic_play), null, Modifier.size(18.dp), tint = Color.Black)
            Text(stringResource(if (resume) R.string.tablet_resume else R.string.common_play), color = Color.Black,
                fontWeight = FontWeight.Bold, fontSize = 15.sp, lineHeight = 19.sp, maxLines = 1)
        }
        if (label != null) {
            Text(label, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, color = Color(0xFF253344))
        }
    }
}

@Composable
internal fun TitleMatchDialog(vm: DetailViewModel, title: String, year: Int, dismiss: () -> Unit) {
    val key = vm.matchKey(title, year)
    val epoch by TmdbImages.configEpoch.collectAsStateWithLifecycle()
    val current = remember(key, epoch) { vm.matchedItem(key) }
    TitleMatchDialogContent(key, title, year, current, remember(epoch) { TmdbImages.isActive() }, vm::searchTmdb,
        { vm.setMatch(key, it) }, dismiss, epoch, vm::seasonChoices)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TitleMatchDialogContent(
    key: String, title: String, year: Int, current: TmdbSearchHit?, enabled: Boolean,
    searchTitle: suspend (String) -> List<TmdbSearchHit>, choose: (TmdbSearchHit?) -> Unit, dismiss: () -> Unit,
    epoch: Int = 0,
    seasons: suspend (TmdbSearchHit) -> List<Int> = { emptyList() },
) {
    var query by rememberSaveable(key) { mutableStateOf(title) }
    var submitted by rememberSaveable(key) { mutableStateOf(title.trim()) }
    var attempt by remember(key) { mutableIntStateOf(0) }
    var results by remember(key, submitted, attempt, enabled, epoch) { mutableStateOf<List<TmdbSearchHit>?>(null) }
    var unavailable by remember(key, submitted, attempt, enabled, epoch) { mutableStateOf(false) }
    var selection by rememberSaveable(key, submitted, epoch) { mutableStateOf(current?.matchId) }
    LaunchedEffect(key, submitted, attempt, enabled, epoch) {
        if (!enabled || submitted.isBlank()) return@LaunchedEffect
        results = try {
            searchTitle(submitted).sortedByDescending { it.year == year && year > 0 }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            unavailable = true
            emptyList()
        }
    }
    val colors = detailSheetColors()
    AVBoxBottomSheet(onDismissRequest = dismiss, containerColor = colors.panel, isScrollable = false) {
        val context = LocalContext.current
        val focus = LocalFocusManager.current
        val close = LocalSheetDismiss.current
        val closeThen = LocalSheetDismissThen.current
        fun search() {
            submitted = query.trim()
            attempt++
            focus.clearFocus()
        }
        fun save(hit: TmdbSearchHit?) = closeThen {
            dismiss()
            choose(hit)
        }

        val hits = results
        val showResults = enabled && submitted.isNotEmpty() && query.trim() == submitted
        val selected = if (showResults) hits?.firstOrNull { it.matchId == selection } else null
        var season by rememberSaveable(selection) { mutableStateOf(current?.takeIf { it.matchId == selection }?.selectedSeason) }
        val options by produceState<List<Int>>(emptyList(), selected, attempt) {
            value = emptyList()
            if (selected?.mediaType == "tv") {
                try { value = seasons(selected) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { value = emptyList() }
            }
        }
        CompositionLocalProvider(LocalContentColor provides colors.ink) {
            BoxWithConstraints(Modifier.fillMaxWidth().navigationBarsPadding()) {
                var picker by remember(selection) { mutableStateOf(false) }
                if (picker) {
                    var draft by remember { mutableStateOf(season?.toString().orEmpty()) }
                    AlertDialog(onDismissRequest = { picker = false },
                        title = { Text(stringResource(R.string.match_pick_season)) },
                        text = {
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                item {
                                    OutlinedTextField(draft, { if (it.length <= 4 && it.all(Char::isDigit)) draft = it },
                                        label = { Text(stringResource(R.string.media_season)) }, singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
                                }
                                items(options) { number ->
                                    FilterChip(selected = draft == number.toString(), onClick = { season = number; picker = false },
                                        label = { Text(stringResource(R.string.match_season_number, number)) }, modifier = Modifier.fillMaxWidth())
                                }
                            }
                        },
                        dismissButton = { TextButton({ picker = false }) { Text(stringResource(R.string.common_cancel)) } },
                        confirmButton = { TextButton(enabled = draft.isBlank() || (draft.toIntOrNull() ?: 0) > 0,
                            onClick = { season = draft.toIntOrNull(); picker = false }) { Text(stringResource(android.R.string.ok)) } })
                }
                val actions: @Composable () -> Unit = {
                    FlowRow(
                        Modifier.fillMaxWidth().padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (selected?.mediaType == "tv") {
                            FilledTonalButton(onClick = { picker = true }) {
                                Text(season?.let { stringResource(R.string.match_season_number, it) } ?: stringResource(R.string.match_pick_season))
                            }
                        }
                        if (current != null) {
                            MatchButton(R.string.tablet_match_auto, colors) { save(null) }
                        }
                        if (enabled) {
                            MatchButton(R.string.tablet_match_confirm, colors, enabled = selected != null, primary = true) {
                                selected?.let { save(it.copy(selectedSeason = season)) }
                            }
                        }
                    }
                }
                Column(
                    Modifier.fillMaxWidth().fillMaxHeight(if (maxHeight > 540.dp) .78f else 1f)
                        .padding(horizontal = 18.dp),
                ) {
                    LazyColumn(
                        modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        item {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    stringResource(R.string.tablet_match_title), Modifier.weight(1f),
                                    style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                                )
                                TextButton(onClick = close, colors = ButtonDefaults.textButtonColors(contentColor = colors.accent)) {
                                    Text(stringResource(R.string.common_cancel))
                                }
                            }
                        }
                        if (enabled) item {
                            MatchSearchField(query, { query = it }, colors, ::search)
                        }
                        if (current != null) item {
                            Text(
                                stringResource(R.string.tablet_match_selected, current.title),
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                                color = colors.ink.copy(alpha = .8f), style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        when {
                            !enabled || (showResults && unavailable) -> item {
                                Text(stringResource(if (enabled) R.string.tablet_match_failed else R.string.tablet_match_no_key))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (enabled) MatchButton(R.string.common_retry, colors, onClick = ::search)
                                    MatchButton(R.string.tablet_match_setup, colors) {
                                        focus.clearFocus()
                                        ConfigManageActivity.start(context, com.github.avbox.osc.ui.page.ConfigMode.Tmdb)
                                    }
                                }
                            }
                            !showResults -> Unit
                            hits == null -> item { LinearProgressIndicator(Modifier.fillMaxWidth(), color = colors.accent) }
                            hits.isEmpty() -> item { Text(stringResource(R.string.tablet_match_no_result)) }
                            else -> items(hits, key = { it.matchId }) { hit ->
                                MatchResult(hit, selected = hit.matchId == selection, colors = colors) {
                                    focus.clearFocus()
                                    selection = hit.matchId
                                }

                            }
                        }

                    }
                    actions()
                }
            }
        }
    }
}

private val TmdbSearchHit.matchId: String get() = mediaType + id

@Composable
private fun MatchSearchField(query: String, edit: (String) -> Unit, colors: DetailSheetColors, search: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextField(
            value = query, onValueChange = edit, singleLine = true, modifier = Modifier.weight(1f).testTag("match-query"),
            shape = RoundedCornerShape(14.dp),
            placeholder = { Text(stringResource(R.string.tablet_match_hint), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_home_search), null, Modifier.size(22.dp)) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { search() }),
            colors = TextFieldDefaults.colors(
                focusedTextColor = colors.ink, unfocusedTextColor = colors.ink,
                focusedContainerColor = colors.muted, unfocusedContainerColor = colors.muted,
                focusedLeadingIconColor = colors.accent, unfocusedLeadingIconColor = colors.accent,
                focusedPlaceholderColor = colors.ink.copy(alpha = .8f), unfocusedPlaceholderColor = colors.ink.copy(alpha = .8f),
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                cursorColor = colors.accent,
            ),
        )
        MatchButton(R.string.tablet_match_find, colors, enabled = query.isNotBlank(), onClick = search)
    }
}

@Composable
private fun MatchButton(
    label: Int, colors: DetailSheetColors, enabled: Boolean = true, primary: Boolean = false, onClick: () -> Unit,
) {
    Button(
        onClick = onClick, enabled = enabled, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (primary) colors.accent else colors.muted,
            contentColor = if (primary) colors.panel else colors.accent,
            disabledContainerColor = colors.muted, disabledContentColor = colors.ink.copy(alpha = .72f),
        ),
    ) { Text(stringResource(label), fontWeight = FontWeight.SemiBold) }
}

@Composable
private fun MatchResult(hit: TmdbSearchHit, selected: Boolean, colors: DetailSheetColors, select: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(if (selected) colors.muted else Color.Transparent)
            .selectable(selected, role = Role.RadioButton, onClick = select).padding(9.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(44.dp, 66.dp).clip(RoundedCornerShape(7.dp)).background(colors.accent.copy(alpha = .12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.cinema_film), null, Modifier.size(22.dp), tint = colors.accent)
            if (hit.posterPath.isNotBlank()) {
                AsyncImage(
                    model = TmdbImages.imageUrl(hit.posterPath, false), contentDescription = null,
                    modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                )
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(hit.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold)
            if (hit.originalTitle.isNotBlank() && hit.originalTitle != hit.title) {
                Text(hit.originalTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            }
            val type = stringResource(if (hit.mediaType == "tv") R.string.tablet_match_series else R.string.tablet_match_movie)
            Text(
                listOfNotNull(hit.year.takeIf { it > 0 }?.toString(), type, "TMDB #" + hit.id).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = colors.ink.copy(alpha = .82f),
            )
        }
        if (selected) Icon(
            painterResource(R.drawable.ic_check), null,
            Modifier.size(24.dp).background(colors.accent, CircleShape).padding(4.dp), tint = colors.panel,
        )
    }
}
