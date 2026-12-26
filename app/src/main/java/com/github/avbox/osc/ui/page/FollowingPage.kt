@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.github.avbox.osc.ui.page

import android.content.Intent
import android.provider.CalendarContract
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.avbox.osc.R
import com.github.avbox.osc.data.AppGraph
import com.github.avbox.osc.data.EpisodeTotals
import com.github.avbox.osc.data.PlaybackProgress
import com.github.avbox.osc.ui.WindowSize
import com.github.avbox.osc.ui.components.LoadState
import com.github.avbox.osc.ui.components.LoadStateBox
import com.github.avbox.osc.ui.components.ProvideTmdbPosterLookup
import com.github.avbox.osc.ui.components.WeekdayChip
import com.github.avbox.osc.ui.components.WeekdayRes
import com.github.avbox.osc.util.SubscribeList
import kotlinx.coroutines.launch

@Composable
internal fun FollowingActions() {
    val vm: FollowingViewModel = viewModel()
    val items by vm.items.collectAsStateWithLifecycle()
    val editMode by vm.editMode.collectAsStateWithLifecycle()
    val selected by vm.selected.collectAsStateWithLifecycle()
    val checking by vm.checking.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var deleteDialog by remember { mutableStateOf(false) }
    BackHandler(enabled = editMode) { vm.exitEdit() }
    androidx.compose.runtime.DisposableEffect(vm) {
        onDispose { vm.exitEdit() }
    }
    AnimatedContent(
        targetState = editMode,
        transitionSpec = {
            (fadeIn(animationSpec = spring(stiffness = Spring.StiffnessMedium)) +
                scaleIn(initialScale = 0.8f, animationSpec = spring(stiffness = Spring.StiffnessMedium)))
                .togetherWith(fadeOut(animationSpec = spring(stiffness = Spring.StiffnessMedium)))
        },
        label = "followingTopAction",
    ) { managing ->
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (managing) {
                ManageActionIcon(
                    iconRes = R.drawable.ic_check,
                    contentDescription = stringResource(R.string.common_done),
                    onClick = { vm.exitEdit() },
                )
                ManageActionIcon(
                    iconRes = R.drawable.ic_delete,
                    contentDescription = stringResource(R.string.common_delete_selected),
                    enabled = selected.isNotEmpty(),
                    onClick = { deleteDialog = true },
                )
            } else if (items.isNotEmpty()) {
                if (checking) {
                    CircularProgressIndicator(modifier = Modifier.padding(10.dp).size(20.dp), strokeWidth = 2.dp)
                } else {
                    ManageActionIcon(
                        iconRes = R.drawable.player_ic_menu_refresh,
                        contentDescription = stringResource(R.string.film_check),
                        onClick = { scope.launch { vm.checkUpdates(force = true) } },
                    )
                }
                ManageActionIcon(
                    iconRes = R.drawable.ic_edit,
                    contentDescription = stringResource(R.string.common_edit),
                    onClick = { vm.enterEdit() },
                )
            }
        }
    }
    if (deleteDialog) {
        ConfirmDeleteDialog(
            title = stringResource(R.string.common_delete_selected),
            text = stringResource(R.string.following_delete_selected_message, selected.size),
            onConfirm = { vm.deleteSelected() },
            onDismiss = { deleteDialog = false },
        )
    }
}

@Composable
internal fun FollowingTab(navStart: Dp, navBottom: Dp, listState: LazyGridState) {
    val vm: FollowingViewModel = viewModel()
    val context = LocalContext.current

    val items by vm.items.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val selectedDay by vm.selectedDay.collectAsStateWithLifecycle()
    val editMode by vm.editMode.collectAsStateWithLifecycle()
    val selected by vm.selected.collectAsStateWithLifecycle()
    val episodeTotals by vm.episodeTotals.collectAsStateWithLifecycle()
    val playedPercents by vm.playedPercents.collectAsStateWithLifecycle()
    val today by vm.today.collectAsStateWithLifecycle()

    val scope = rememberCoroutineScope()
    var scheduleId by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Int?>(null) }

    val follows = remember(items) { items.map { it.follow } }
    val latest by vm.latest.collectAsStateWithLifecycle()
    val cid by vm.subscription.collectAsStateWithLifecycle()
    var onlyNew by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var activation by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val totals = remember(items, latest, episodeTotals, cid) {
        items.associate { entry ->
            val row = entry.follow
            val same = row.cid.isNullOrEmpty() || row.cid == cid
            val count = latest[row.id] ?: episodeTotals[EpisodeTotals.key(row.sourceKey, row.vodId)]
            row.id to count?.takeIf { same }
        }
    }
    val scopeItems = remember(items, selectedDay) { FollowListRules.visible(items, selectedDay) }
    val pending = remember(scopeItems, selectedDay, totals) {
        scopeItems.filter { entry ->
            !FollowListRules.isWatched(entry, selectedDay) &&
                (FollowListRules.behind(entry.history, totals[entry.follow.id]) ?: 0) > 0
        }
    }
    val visible = if (onlyNew) pending else scopeItems
    val todaySize = remember(items, today) { FollowListRules.visible(items, today).size }
    val dayLabels = WeekdayRes.map { stringResource(it) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        vm.refresh()
        activation++
    }
    LaunchedEffect(activation, cid, follows.map { it.id }) {
        if (activation > 0 && follows.isNotEmpty()) vm.checkUpdates()
    }
    LaunchedEffect(follows) { vm.pruneSelection(follows.map { it.id }.toSet()) }
    var previousFilter by remember { mutableStateOf(selectedDay to onlyNew) }
    LaunchedEffect(selectedDay, onlyNew) {
        val filter = selectedDay to onlyNew
        if (previousFilter != filter) {
            previousFilter = filter
            listState.scrollToItem(0)
        }
    }

    var calendar by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val openFollow: (FollowEntry) -> Unit = { entry ->
        val follow = entry.follow
        val cid = follow.cid.orEmpty()
        when {
            cid.isEmpty() || cid == AppGraph.followRepository.currentCid() ->
                context.jumpToDetail(
                    follow.vodId, follow.sourceKey, follow.name, follow.pic,
                )

            SubscribeList.vodUrls().contains(cid) ->
                scope.launch {
                    reopenViaSubscription(
                        context = context,
                        cid = cid,
                        sourceKey = follow.sourceKey,
                        vodId = follow.vodId,
                        name = follow.name,
                        pic = follow.pic,
                    )
                }

            else -> context.jumpToSearch(follow.name.orEmpty())
        }
    }
    if (calendar && !editMode) {
        BackHandler { calendar = false }
        FollowCalendar(vm::refresh, items, navStart, navBottom, { calendar = false }, openFollow)
        return
    }
    Column(modifier = Modifier.fillMaxSize()) {
        if (items.isNotEmpty()) {
            WeekdayFilterBar(
                navStart = navStart,
                items = items,
                today = today,
                selectedDay = selectedDay,
                onSelectDay = { vm.selectDay(it) },
            )
            val currentDay = selectedDay
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                    .padding(start = 16.dp + navStart, end = 16.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!editMode) FilterChip(
                    selected = false, onClick = { calendar = true },
                    label = { Text(stringResource(R.string.desk_title)) },
                )
                Text(
                    text = if (currentDay == null) {
                        stringResource(R.string.following_section_week, visible.size)
                    } else {
                        stringResource(R.string.following_section_day, dayLabels[currentDay], visible.size)
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                FilterChip(
                    selected = currentDay == today,
                    onClick = { vm.selectDay(if (currentDay == today) null else today) },
                    label = { Text(stringResource(R.string.film_today, todaySize)) },
                )
                FilterChip(
                    selected = onlyNew,
                    onClick = { onlyNew = !onlyNew },
                    label = { Text(stringResource(R.string.film_unseen, pending.size)) },
                )
            }
        }
        when {
            loading -> Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                ContainedLoadingIndicator(Modifier.size(64.dp))
            }

            items.isEmpty() -> LoadStateBox(
                state = LoadState.Empty,
                emptyText = stringResource(R.string.following_empty),
                errorText = "",
                retryText = "",
                emptyIconRes = R.drawable.ic_tab_following,
                modifier = Modifier.fillMaxSize(),
            )

            visible.isEmpty() -> Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = stringResource(if (onlyNew) R.string.film_no_new else R.string.following_day_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = { onlyNew = false; vm.selectDay(null) }) {
                    Text(stringResource(R.string.following_view_week))
                }
            }

            else -> BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val columns = WindowSize.rowColumns((maxWidth - 32.dp - navStart).value.toInt(), 3)
                ProvideTmdbPosterLookup(vm) {
                    LazyVerticalGrid(
                        state = listState,
                        columns = GridCells.Fixed(columns),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 16.dp + navStart,
                            end = 16.dp,
                            top = 8.dp,
                            bottom = 8.dp + navBottom,
                        ),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(visible, key = { it.follow.id }) { entry ->
                            val follow = entry.follow
                            FollowRow(
                                follow = follow,
                                history = entry.history,
                                totalEpisodes = totals[follow.id],
                                playedPercent = playedPercents[PlaybackProgress.key(follow.sourceKey, follow.vodId)],
                                watched = FollowListRules.isWatched(entry, selectedDay),
                                editMode = editMode,
                                selected = follow.id in selected,
                                selectedDay = selectedDay,
                                today = today,
                                modifier = Modifier.animateItem(
                                    fadeInSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                    placementSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                    fadeOutSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                ),
                                onClick = {
                                    if (editMode) {
                                        vm.toggleSelected(follow.id)
                                    } else {
                                        openFollow(entry)
                                    }
                                },
                                onLongClick = {
                                    if (editMode) vm.toggleSelected(follow.id) else vm.enterEdit(follow.id)
                                },
                                onWatchedChange = { vm.setWatched(follow.id, it) },
                                onEditSchedule = { scheduleId = follow.id },
                                onCalendar = {
                                    val days = vm.scheduleDays(follow.id)
                                    val title = context.getString(R.string.film_broadcast, follow.name.orEmpty())
                                    val event = airingEvent(title, days, follow.updateHour)
                                    if (event != null) try {
                                        context.startActivity(event)
                                    } catch (_: android.content.ActivityNotFoundException) {
                                        Toast.makeText(context, R.string.film_calendar_missing, Toast.LENGTH_SHORT).show()
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    follows.firstOrNull { it.id == scheduleId }?.let { record ->
        com.github.avbox.osc.ui.components.FollowReminderSheet(
            initialDays = vm.scheduleDays(record.id),
            detectDays = { vm.suggestedUpdateDays(record) },
            initialHour = record.updateHour,
            onDismissRequest = { scheduleId = null },
            onSave = { days, hour ->
                vm.updateSchedule(record.id, days, hour)
                scheduleId = null
            },
        )
    }
}

@Composable
private fun WeekdayFilterBar(
    navStart: Dp,
    items: List<FollowEntry>,
    today: Int,
    selectedDay: Int?,
    onSelectDay: (Int?) -> Unit,
) {
    val counts = remember(items) { FollowListRules.dayCounts(items) }
    val date = java.time.LocalDate.now()
    val monday = date.minusDays((date.dayOfWeek.value - 1).toLong())
    val labels = WeekdayRes.map { stringResource(it) }
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp + navStart, end = 16.dp, top = 8.dp),
    ) {
        WeekdayChip(
            label = stringResource(R.string.following_week),
            date = date.format(java.time.format.DateTimeFormatter.ofPattern("MMM")),
            selected = selectedDay == null,
            onClick = { onSelectDay(null) },
            modifier = Modifier.weight(1f),
        )
        labels.forEachIndexed { index, label ->
            WeekdayChip(
                label = label,
                selected = selectedDay == index,
                badgeCount = counts[index] ?: 0,
                todayOutline = index == today,
                date = monday.plusDays(index.toLong()).dayOfMonth.toString(),
                onClick = { onSelectDay(index) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

internal fun airingEvent(
    title: String, days: Set<Int>, hour: Int, now: java.time.ZonedDateTime = java.time.ZonedDateTime.now(),
): Intent? {
    val start = FollowListRules.nextAiring(days, hour, now) ?: return null
    val weekdays = listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU")
    val repeat = days.sorted().mapNotNull { weekdays.getOrNull(it) }.joinToString(",")
    return Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI).apply {
        putExtra(CalendarContract.Events.TITLE, title)
        putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start.toInstant().toEpochMilli())
        putExtra(CalendarContract.EXTRA_EVENT_END_TIME, start.plusHours(1).toInstant().toEpochMilli())
        putExtra(CalendarContract.Events.EVENT_TIMEZONE, start.zone.id)
        putExtra(CalendarContract.Events.RRULE, "FREQ=WEEKLY;BYDAY=" + repeat)
    }
}
