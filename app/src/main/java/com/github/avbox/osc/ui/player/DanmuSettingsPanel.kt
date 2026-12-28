package com.github.avbox.osc.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.avbox.osc.R
import com.github.avbox.osc.player.DANMU_OFFSET_LIMIT
import com.github.avbox.osc.player.state.DanmuMatchStatus
import com.github.avbox.osc.player.state.DanmuSettingSheetState
import com.github.avbox.osc.util.DanmuColor
import com.github.avbox.osc.util.DanmuStyle
import kotlin.math.roundToInt

private val speedFactors = listOf(2.4f, 1.8f, 1.5f, 1f)

@Composable
fun DanmuSettingSheet(sheet: DanmuSettingSheetState, onSubtitle: (() -> Unit)? = null, onDismiss: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var matching by remember(sheet) { mutableStateOf(false) }
    var noMatch by remember(sheet, sheet.loadedCount()) { mutableStateOf(false) }
    val status = sheet.matchStatus()
    val rematch = {
        if (!matching) {
            matching = true
            noMatch = false
            sheet.onRematch { ok ->
                matching = false
                noMatch = !ok
            }
        }
    }
    PlayerPanel(onDismiss) { side, panelHeight ->
        val dismiss = LocalPlayerSheetDismiss.current
        val dismissThen = LocalPlayerSheetDismissThen.current
        val compact = panelHeight < 260.dp
        val tight = side && panelHeight < 400.dp
        val outer = if (compact) Modifier.verticalScroll(rememberScrollState()) else Modifier
        Column(outer.padding(horizontal = 14.dp, vertical = if (tight) 2.dp else 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.danmu_settings), Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                TextButton(onClick = sheet.onReset) {
                    Text(stringResource(R.string.theme_reset), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = dismiss) { Text(stringResource(R.string.common_done)) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(R.string.dm_display, R.string.dm_style, R.string.dm_fx_tab, R.string.dm_sources).forEachIndexed { index, label ->
                    DanmuButton(
                        stringResource(label), { tab = index },
                        Modifier.weight(1f).semantics { selected = tab == index }, selected = tab == index, tab = true,
                    )
                }
            }
            key(tab) {
                val body = if (compact) Modifier else Modifier.weight(1f).verticalScroll(rememberScrollState())
                Column(
                    body.fillMaxWidth().padding(vertical = if (tight) 4.dp else 10.dp),
                    verticalArrangement = Arrangement.spacedBy(if (tight) 6.dp else 10.dp),
                ) {
                    if (tab == 0) {
                        DisplayControls(sheet)
                        HorizontalDivider()
                    }
                    if (tab == 2) {
                        DanmuEffectControls(sheet.config().style, sheet.onStyleChanged)
                    } else if (tab == 1) {
                        StyleControls(sheet.config().style, sheet.onStyleChanged)
                        if (onSubtitle != null) {
                            DanmuButton(stringResource(R.string.player_menu_subtitle), {
                                dismissThen(onSubtitle)
                            }, Modifier.fillMaxWidth())
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DanmuButton(stringResource(R.string.player_menu_search_danmu), {
                                dismissThen(sheet.onOpenSearch)
                            }, Modifier.weight(1f))
                            DanmuButton(stringResource(if (matching) R.string.dm_busy else R.string.dm_rematch),
                                rematch, Modifier.weight(1f))
                        }
                        if (noMatch && status != DanmuMatchStatus.SEARCHING && (tab != 0 || sheet.loadedCount() > 0)) {
                            val failure = if (status == DanmuMatchStatus.UNAVAILABLE) R.string.dm_online_unavailable
                                else R.string.toast_danmu_not_found
                            Text(stringResource(failure), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (tab == 0) {
                            DanmuRow(stringResource(R.string.danmu_show_in_pip)) {
                                Switch(checked = sheet.config().showInPip, onCheckedChange = sheet.onShowInPipChanged)
                            }
                            TimingControls(sheet)
                        } else DanmuSources(sheet)
                    }
                }
            }
        }
    }
}

@Composable
private fun DisplayControls(sheet: DanmuSettingSheetState) {
    val config = sheet.config()
    val style = config.style
    val count = sheet.loadedCount()
    val update = sheet.onStyleChanged
    val closed = sheet.isTemporarilyClosed()
    val source = if (count > 0) sheet.sourceLabel() else null
    val status = sheet.matchStatus()
    val summary = when {
        closed -> stringResource(R.string.dm_show_now)
        source != null -> stringResource(R.string.dm_source_count, stringResource(source), count)
        count > 0 -> stringResource(R.string.danmu_loaded_total, count)
        !config.open -> null
        status == DanmuMatchStatus.SEARCHING -> stringResource(R.string.dm_busy)
        status == DanmuMatchStatus.UNAVAILABLE -> stringResource(R.string.dm_online_unavailable)
        else -> stringResource(R.string.dm_empty)
    }
    DanmuRow(stringResource(R.string.danmu_display_enabled), summary) {
        Switch(checked = config.open && !closed, onCheckedChange = sheet.onVisibilityChanged)
    }
    if (config.open && !closed && count == 0 && status != DanmuMatchStatus.SEARCHING) {
        LocalDanmuDownload(sheet.onLocalInstalled)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        TypeToggle(R.string.dm_scrolling, style.scrolling) { update(style.copy(scrolling = !style.scrolling)) }
        TypeToggle(R.string.dm_top, style.top) { update(style.copy(top = !style.top)) }
        TypeToggle(R.string.dm_bottom, style.bottom) { update(style.copy(bottom = !style.bottom)) }
    }
    if (!style.scrolling && !style.top && !style.bottom) {
        Text(stringResource(R.string.dm_all_hidden), style = MaterialTheme.typography.bodySmall)
    }
    DanmuSlider(R.string.dm_opacity, (style.alpha * 100).roundToInt(), 10..100, 5, "%") {
        update(style.copy(alpha = it / 100f))
    }
}

@Composable
private fun RowScope.TypeToggle(label: Int, active: Boolean, change: () -> Unit) {
    DanmuButton(
        stringResource(label), change, Modifier.weight(1f).semantics { selected = active }, selected = active,
    )
}

@Composable
private fun TimingControls(sheet: DanmuSettingSheetState) {
    val offset = sheet.offsetMs()
    val update = sheet.onOffsetChanged
    DanmuRow(stringResource(R.string.dm_offset), stringResource(R.string.dm_step_time)) {
        Text(stringResource(R.string.dm_seconds, offset / 1000f), color = MaterialTheme.colorScheme.primary)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        DanmuButton(stringResource(R.string.dm_earlier), { update(offset - 500) }, Modifier.weight(1f), enabled = offset > -DANMU_OFFSET_LIMIT)
        DanmuButton(stringResource(R.string.dm_sync), { update(0) }, Modifier.weight(1f))
        DanmuButton(stringResource(R.string.dm_later), { update(offset + 500) }, Modifier.weight(1f), enabled = offset < DANMU_OFFSET_LIMIT)
    }
}

@Composable
private fun StyleControls(style: DanmuStyle, update: (DanmuStyle) -> Unit) {
    StylePreview(style)
    Text(stringResource(R.string.danmu_color), style = MaterialTheme.typography.titleSmall)
    DanmuOptions(
        listOf(R.string.common_default, R.string.dm_white, R.string.danmu_color_random, R.string.dm_gradient)
            .map { stringResource(it) }, style.color.ordinal,
    ) { update(style.copy(color = DanmuColor.entries[it])) }
    DanmuRow(stringResource(R.string.dm_bold)) {
        Switch(checked = style.bold, onCheckedChange = { update(style.copy(bold = it)) })
    }
    DanmuRow(stringResource(R.string.dm_merge)) {
        Switch(checked = style.merge, onCheckedChange = { update(style.copy(merge = it)) })
    }
    HorizontalDivider()
    Text(stringResource(R.string.danmu_speed), style = MaterialTheme.typography.titleSmall)
    DanmuOptions(
        listOf(R.string.danmu_speed_very_slow, R.string.danmu_speed_slow, R.string.danmu_speed_normal, R.string.danmu_speed_fast)
            .map { stringResource(it) }, speedFactors.indexOf(style.speed),
    ) { update(style.copy(speed = speedFactors[it])) }
    DanmuSlider(R.string.danmu_size, (style.sizeScale * 100).roundToInt(), 60..200, 10, "%") {
        update(style.copy(sizeScale = it / 100f))
    }
    DanmuSlider(R.string.danmu_lines, style.maxLine, 1..15) { update(style.copy(maxLine = it)) }
    DanmuSlider(R.string.dm_reserve, style.reserve, 0..50, 5, "%") { update(style.copy(reserve = it)) }
    DanmuSlider(R.string.dm_outline, style.stroke, 0..8, unit = " px") { update(style.copy(stroke = it)) }
    DanmuSlider(R.string.dm_vertical, style.verticalGap, 0..24, unit = " dp") { update(style.copy(verticalGap = it)) }
    DanmuSlider(R.string.dm_horizontal, style.horizontalGap, 0..80, 4, " dp") { update(style.copy(horizontalGap = it)) }
}

@Composable
private fun StylePreview(style: DanmuStyle) {
    val sample = stringResource(R.string.dm_sample)
    val typography = TextStyle(
        fontSize = (20 * style.sizeScale).sp,
        fontWeight = if (style.bold) FontWeight.Bold else FontWeight.Medium,
    )
    Box(
        Modifier.fillMaxWidth().background(
            Brush.horizontalGradient(listOf(
                MaterialTheme.colorScheme.primary.copy(alpha = .32f).compositeOver(Color.Black),
                MaterialTheme.colorScheme.tertiary.copy(alpha = .28f).compositeOver(Color.Black),
            )), RoundedCornerShape(14.dp),
        ).padding(12.dp).alpha(style.alpha),
        contentAlignment = Alignment.Center,
    ) {
        if (style.stroke > 0) Text(
            sample, Modifier.clearAndSetSemantics { }, color = Color.Black,
            style = typography.copy(drawStyle = Stroke(style.stroke.toFloat())),
        )
        val fill = when (style.color) {
            DanmuColor.GRADIENT -> typography.copy(brush = Brush.horizontalGradient(listOf(Color(0xff77ecff), Color(0xffffb0eb))))
            DanmuColor.RANDOM -> typography.copy(color = Color(0xff70f3ff))
            else -> typography.copy(color = Color.White)
        }
        Text(sample, style = fill)
    }
}

@Composable
internal fun DanmuSlider(
    label: Int, value: Int, range: IntRange, step: Int = 1, unit: String = "", change: (Int) -> Unit,
) {
    val title = stringResource(label)
    var pending by remember(value) { mutableIntStateOf(value) }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Text("$pending$unit", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
        }
        // Commit once per gesture so dragging cannot queue a series of renderer rebuilds.
        Slider(
            value = pending.toFloat(),
            onValueChange = { pending = it.roundToInt() },
            onValueChangeFinished = { if (pending != value) change(pending) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            steps = (range.last - range.first) / step - 1,
            colors = SliderDefaults.colors(activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent),
            modifier = Modifier.semantics { contentDescription = title },
        )
    }
}
