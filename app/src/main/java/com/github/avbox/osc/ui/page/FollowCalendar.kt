package com.github.avbox.osc.ui.page

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.R
import com.github.avbox.osc.ui.components.VodPoster
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

@Composable
internal fun FollowCalendar(refresh: () -> Unit, entries: List<FollowEntry>, start: Dp, bottom: Dp,
                           back: () -> Unit, open: (FollowEntry) -> Unit) {
    var today by remember { mutableStateOf(LocalDate.now()) }
    var selected by rememberSaveable { mutableLongStateOf(today.toEpochDay()) }
    var revision by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var rows by remember { mutableStateOf(emptyList<DeskItem>()) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        while (true) {
            delay(30000)
            if (today != LocalDate.now()) {
                today = LocalDate.now()
                refresh()
            }
        }
    }
    LaunchedEffect(entries.map { it.follow.id to it.history?.year }, revision) {
        loading = true
        rows = emptyList()
        calendarRows(entries, revision > 0) { rows = it }
        loading = false
    }
    val reminders = remember(entries, today) { weeklyReminders(entries, today) }
    val missing = remember(rows, entries) {
        val ids = rows.map { it.entry.follow.id }.toSet()
        entries.filterNot { it.follow.id in ids }
    }
    val date = LocalDate.ofEpochDay(selected)
    val choose: (LocalDate) -> Unit = { selected = it.toEpochDay() }
    val mark: (DeskItem) -> Unit = { item ->
        if (!saving) {
            saving = true
            scope.launch {
                try {
                    failed = !markDeskItem(item)
                    if (!failed && item.key != null) rows = rows.map {
                        if (it.key == item.key) it.copy(watched = !item.watched) else it
                    }
                } finally { saving = false }
            }
        }
    }
    Column(Modifier.fillMaxSize().padding(start = start + 12.dp, end = 12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = back) { Text(stringResource(R.string.desk_list)) }
            Text(stringResource(R.string.desk_title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { revision++ }, enabled = !loading && !saving) { Text(stringResource(R.string.common_refresh)) }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (failed) Text(stringResource(R.string.desk_failed), color = MaterialTheme.colorScheme.error)
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 720.dp
            val details = rememberLazyListState()
            val pending = remember(rows, date, today) {
                rows.asReversed().filter { !it.watched && it.date <= today && it.date != date &&
                    YearMonth.from(it.date) == YearMonth.from(date) }
            }
            val month: @Composable () -> Unit = {
                DeskMonth(date, today, rows, reminders, choose)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                val padding = PaddingValues(bottom = bottom + 24.dp)
                if (wide) LazyColumn(Modifier.weight(.9f), contentPadding = padding) {
                    item { month() }
                }
                LazyColumn(Modifier.weight(1.2f), state = details, contentPadding = padding,
                    verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    if (!wide) item { month() }
                    val day = rows.filter { it.date == date }
                    val scheduled = reminders.filter { it.date == date }
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(date.toString(), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                            TextButton(onClick = { choose(date.minusDays(1)) }) { Text("‹") }
                            TextButton(onClick = { choose(today) }) { Text(stringResource(R.string.desk_today)) }
                            TextButton(onClick = { choose(date.plusDays(1)) }) { Text("›") }
                        }
                        if (day.isEmpty() && !loading) Text(stringResource(R.string.desk_none))
                    }
                    items(day.sortedBy { it.watched }) {
                        DeskTicket(it, today, open, !saving && !loading, mark)
                    }
                    if (scheduled.isNotEmpty()) {
                        item { DeskHeading(R.string.desk_week) }
                        items(scheduled) { DeskTicket(it, today, open, !saving, mark) }
                    }
                    item {
                        DeskHeading(R.string.desk_next)
                        if (!loading && rows.none { it.date > today }) Text(stringResource(R.string.desk_none))
                    }
                    items(rows.filter { it.date > today }.take(5)) { item ->
                        DeskTicket(item, today, {
                            choose(item.date)
                            scope.launch { details.scrollToItem(if (wide) 0 else 1) }
                        }, false, mark)
                    }
                    if (pending.isNotEmpty()) {
                        item { DeskHeading(R.string.desk_pending) }
                        items(pending) { DeskTicket(it, today, open, !loading && !saving, mark, true) }
                    }
                    if (!loading && missing.isNotEmpty()) {
                        item { DeskHeading(R.string.desk_missing) }
                        items(missing) { entry ->
                            Text(entry.follow.name.orEmpty(), Modifier.fillMaxWidth().clickable { open(entry) }.padding(10.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DeskHeading(label: Int) {
    Text(stringResource(label), Modifier.padding(top = 10.dp), style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary)
}

@Composable
internal fun DeskMonth(date: LocalDate, today: LocalDate, rows: List<DeskItem>, reminders: List<DeskItem>,
                       choose: (LocalDate) -> Unit) {
    val month = YearMonth.from(date)
    val offset = month.atDay(1).dayOfWeek.value - 1
    val groups = remember(rows) { rows.groupBy { it.date } }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.surfaceContainer)) {
        Row(Modifier.fillMaxWidth().background(colors.primary).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(month.toString(), Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall,
                color = colors.onPrimary, fontWeight = FontWeight.Bold)
            TextButton(onClick = { choose(date.minusMonths(1)) }) { Text("‹", color = colors.onPrimary) }
            TextButton(onClick = { choose(date.plusMonths(1)) }) { Text("›", color = colors.onPrimary) }
        }
        Row(Modifier.padding(vertical = 8.dp)) {
            for (i in 1..7) Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text(DayOfWeek.of(i).getDisplayName(TextStyle.SHORT, Locale.getDefault()).removePrefix("周").removePrefix("週"),
                    style = MaterialTheme.typography.labelSmall)
            }
        }
        repeat((offset + month.lengthOfMonth() + 6) / 7) { week ->
            Row {
                repeat(7) { index ->
                    val number = week * 7 + index - offset + 1
                    if (number !in 1..month.lengthOfMonth()) Spacer(Modifier.weight(1f))
                    else {
                        val day = month.atDay(number)
                        val episodes = groups[day].orEmpty()
                        val reminder = reminders.any { it.date == day }
                        val shape = RoundedCornerShape(12.dp)
                        val bg = when {
                            day == date -> colors.primary
                            episodes.isNotEmpty() -> colors.secondaryContainer
                            else -> Color.Transparent
                        }
                        val ink = when {
                            day == date -> colors.onPrimary
                            episodes.isNotEmpty() -> colors.onSecondaryContainer
                            else -> colors.onSurface
                        }
                        Column(Modifier.weight(1f).padding(1.dp).clip(shape).background(bg)
                            .then(if (today == day) Modifier.border(1.dp, colors.primary, shape) else Modifier)
                            .clickable { choose(day) }.heightIn(min = 46.dp),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Text(number.toString(), color = ink, fontWeight = FontWeight.SemiBold)
                            val count = if (episodes.isEmpty()) "" else episodes.size.toString() +
                                if (episodes.all { it.watched }) " ✓" else ""
                            Text(count + if (reminder) " •" else "", style = MaterialTheme.typography.labelSmall, color = ink)
                        }
                    }
                }
            }
        }
        Text(stringResource(R.string.desk_note), Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun DeskTicket(item: DeskItem, today: LocalDate, open: (FollowEntry) -> Unit, enabled: Boolean,
                       mark: (DeskItem) -> Unit, withDate: Boolean = false) {
    val row = item.entry.follow
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.fillMaxWidth().clickable { open(item.entry) }.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            VodPoster(name = row.name, pic = row.pic, sourceKey = row.sourceKey, tmdbCacheOnly = true,
                modifier = Modifier.size(46.dp, 68.dp).clip(RoundedCornerShape(10.dp)))
            Column(Modifier.weight(1f)) {
                Text(row.name.orEmpty(), maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                Text(if (withDate || item.date > today) "${item.date}  ${item.ref}" else item.ref,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            if (item.date <= today) FilterChip(selected = item.watched, enabled = enabled, onClick = { mark(item) },
                label = { Text(stringResource(if (item.watched) R.string.desk_done else R.string.desk_wait)) })
        }
    }
}
