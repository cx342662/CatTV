package com.github.avbox.osc.ui.player

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import com.github.avbox.osc.R
import com.github.avbox.osc.player.SkipLookup
import com.github.avbox.osc.player.SkipSegmentKind
import com.github.avbox.osc.player.state.ParamsChoice
import com.github.avbox.osc.util.PlayerUtils
import com.github.avbox.osc.util.SmartSkipSettings
import com.github.avbox.osc.player.state.ParamsSheetState
import com.github.avbox.osc.player.state.ParamsTab
import com.github.avbox.osc.player.state.PlayerCorner
import com.github.avbox.osc.player.state.PlayerLogoPosition
import com.github.avbox.osc.ui.components.CapsuleSegmentedButton
import com.github.avbox.osc.ui.components.SegmentOption
import com.github.avbox.osc.ui.components.SegmentStyle
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.key
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun PlayerParamsSheet(
    sheet: ParamsSheetState,
    decodeChoice: ParamsChoice,
    tab: ParamsTab,
    onTabSelected: (ParamsTab) -> Unit,
    osdVisible: Boolean,
    onToggleOsd: () -> Unit,
    onDismiss: () -> Unit,
    onSubtitle: (() -> Unit)? = null,
    onSubtitleSearch: (() -> Unit)? = null,
    skipLookup: SkipLookup? = null,
    corner: PlayerCorner,
    updateCorner: (PlayerCorner) -> Unit,
) {
    PlayerPanel(onDismiss) { _, height ->
        val dismissThen = LocalPlayerSheetDismissThen.current
        val compact = height < 244.dp
        val outer = if (compact) Modifier.verticalScroll(rememberScrollState()) else Modifier
        Column(outer) {
            PlayerPanelHeader(stringResource(R.string.player_menu_more))
            CapsuleSegmentedButton(
                options = listOf(
                    SegmentOption(
                        label = stringResource(R.string.player_menu_params),
                        value = ParamsTab.Playback,
                        iconPainter = painterResource(R.drawable.player_ic_params_playback),
                    ),
                    SegmentOption(
                        label = stringResource(R.string.player_menu_picture),
                        value = ParamsTab.Picture,
                        iconPainter = painterResource(R.drawable.player_ic_params_picture),
                    ),
                ),
                selectedValue = tab,
                onOptionSelected = onTabSelected,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                style = SegmentStyle.Separated,
                containerColor = MaterialTheme.colorScheme.surfaceBright,
                pressMorph = true,
            )
            key(tab) {
                val scroll = if (compact) Modifier else Modifier.weight(1f).verticalScroll(rememberScrollState())
                Column(scroll.fillMaxWidth().padding(14.dp)) {
                    when (tab) {
                        ParamsTab.Playback -> {
                            if (onSubtitle != null || onSubtitleSearch != null) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (onSubtitle != null) SheetButton(stringResource(R.string.player_menu_subtitle),
                                        onClick = { dismissThen(onSubtitle) }, modifier = Modifier.weight(1f))
                                    if (onSubtitleSearch != null) SheetButton(stringResource(R.string.player_subtitle_search_entry),
                                        onClick = { dismissThen(onSubtitleSearch) }, modifier = Modifier.weight(1f))
                                }
                                Spacer(Modifier.height(12.dp))
                            }
                            ScreenSettings(corner, updateCorner)
                            ParamsGroupDivider()
                            PlaybackParams(sheet, decodeChoice, osdVisible, onToggleOsd, skipLookup)
                        }
                        ParamsTab.Picture -> PictureParams(sheet.picture)
                    }
                }
            }
        }
    }
}

@Composable
private fun ScreenSettings(corner: PlayerCorner, change: (PlayerCorner) -> Unit) {
    ParamsGroupHeader(R.string.player_corner_title, valueText = stringResource(R.string.player_corner_hint))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SheetButton(stringResource(R.string.player_corner_clock), { change(corner.copy(clock = !corner.clock)) },
            Modifier.weight(1f), selected = corner.clock)
        SheetButton(stringResource(R.string.player_corner_battery), { change(corner.copy(battery = !corner.battery)) },
            Modifier.weight(1f), selected = corner.battery)
        SheetButton(stringResource(R.string.player_corner_progress), { change(corner.copy(progress = !corner.progress)) },
            Modifier.weight(1.55f), selected = corner.progress)
    }
    Spacer(Modifier.height(6.dp))
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(corner.persistentLogo, role = Role.Switch) {
            change(corner.copy(persistentLogo = it))
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.film_logo_pin), Modifier.weight(1f),
            color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
        Switch(checked = corner.persistentLogo, onCheckedChange = null)
    }
    if (corner.persistentLogo) {
        val labels = stringArrayResource(R.array.film_logo_positions)
        for (pair in PlayerLogoPosition.entries.chunked(2)) {
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (position in pair) {
                    SheetButton(
                        text = labels[position.id],
                        onClick = { change(corner.copy(logoPosition = position)) },
                        modifier = Modifier.weight(1f),
                        selected = corner.logoPosition == position,
                    )
                }
            }
        }
    }
}

@Composable
private fun PlaybackParams(
    sheet: ParamsSheetState,
    decodeChoice: ParamsChoice,
    osdVisible: Boolean,
    onToggleOsd: () -> Unit,
    skipLookup: SkipLookup?,
) {
    Column(Modifier.fillMaxWidth()) {
        sheet.isoSummary?.let { summary ->
            Text(summary, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = playerTextSize(R.dimen.ts_22))
            val dismissThen = LocalPlayerSheetDismissThen.current
            listOf(R.string.iso_titles to sheet.onIsoTitle, R.string.iso_chapters to sheet.onIsoChapter)
                .forEach { (label, action) ->
                    if (action != null) {
                        Spacer(Modifier.height(playerDim(R.dimen.vs_10)))
                        SheetButton(
                            text = stringResource(label),
                            onClick = { dismissThen(action) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            ParamsGroupDivider()
        }
        ParamsChoiceGroup(R.string.player_params_player, sheet.player, R.drawable.player_ic_params_player)
        ParamsGroupDivider()
        ParamsChoiceGroup(R.string.settings_play_decode, decodeChoice, R.drawable.player_ic_params_decode)
        ParamsGroupDivider()
        ParamsSliderGroup(R.string.player_params_speed, sheet.speed, R.drawable.player_ic_params_speed)
        ParamsGroupDivider()
        ParamsTimeGroup(sheet, skipLookup)
        ParamsGroupDivider()
        ParamsChoiceGroup(R.string.live_group_scale, sheet.scale, R.drawable.player_ic_params_scale)
        ParamsGroupDivider()
        SheetButton(
            text = stringResource(R.string.player_info),
            iconRes = R.drawable.ic_settings_about,
            selected = osdVisible,
            onClick = onToggleOsd,
            modifier = Modifier.fillMaxWidth(),
        )
        sheet.onSearchDanmu?.let { onSearch ->
            Spacer(Modifier.height(playerDim(R.dimen.vs_30)))
            val dismissThen = LocalPlayerSheetDismissThen.current
            SheetButton(
                text = stringResource(R.string.player_menu_search_danmu),
                iconRes = R.drawable.player_ic_menu_danmu,
                onClick = { dismissThen(onSearch) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ParamsChoiceGroup(
    @StringRes labelRes: Int,
    choice: ParamsChoice,
    @DrawableRes iconRes: Int? = null,
) {
    ParamsGroupHeader(labelRes, iconRes)
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(playerDim(R.dimen.vs_10)),
        verticalArrangement = Arrangement.spacedBy(playerDim(R.dimen.vs_10)),
    ) {
        choice.options.forEachIndexed { index, option ->
            SheetButton(
                text = option,
                selected = index == choice.selected,
                onClick = { choice.onSelect(index) },
                contentPadding = playerDim(R.dimen.vs_20),
            )
        }
    }
}

@Composable
internal fun ParamsGroupHeader(
    @StringRes labelRes: Int,
    @DrawableRes iconRes: Int? = null,
    valueText: String? = null,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (iconRes != null) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(playerDim(R.dimen.vs_24)),
            )
            Spacer(Modifier.width(playerDim(R.dimen.vs_10)))
        }
        Text(
            text = stringResource(labelRes),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = playerTextSize(R.dimen.ts_22),
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        valueText?.let {
            Text(
                text = it,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = playerTextSize(R.dimen.ts_22),
                fontWeight = FontWeight.Medium,
            )
        }
    }
    Spacer(Modifier.height(playerDim(R.dimen.vs_10)))
}

@Composable
internal fun ParamsGroupDivider() {
    Spacer(Modifier.height(playerDim(R.dimen.vs_15)))
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Spacer(Modifier.height(playerDim(R.dimen.vs_15)))
}

@Composable
private fun ParamsSliderGroup(
    @StringRes labelRes: Int,
    choice: ParamsChoice,
    @DrawableRes iconRes: Int? = null,
) {
    var index by remember(choice) { mutableFloatStateOf(choice.selected.toFloat()) }
    val stop = index.roundToInt().coerceIn(choice.options.indices)
    ParamsGroupHeader(labelRes, iconRes, choice.options[stop])
    Slider(
        value = index,
        onValueChange = { index = it },
        onValueChangeFinished = { choice.onSelect(index.roundToInt().coerceIn(choice.options.indices)) },
        valueRange = 0f..(choice.options.size - 1).toFloat(),
        steps = choice.options.size - 2,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
internal fun SkipMatchStatus(lookup: SkipLookup?, settings: SmartSkipSettings.Config, onEnable: () -> Unit) {
    val status = when (lookup) {
        null -> stringResource(if (settings.intro || settings.outro) R.string.skip_waiting else R.string.skip_off)
        SkipLookup.MissingMetadata -> stringResource(R.string.skip_metadata_missing)
        SkipLookup.TitleSearchAvailable -> stringResource(R.string.skip_metadata_help)
        SkipLookup.DisabledSegments -> stringResource(R.string.skip_disabled_segments)
        SkipLookup.Loading -> stringResource(R.string.skip_query_loading)
        SkipLookup.Unmatched -> stringResource(R.string.skip_query_unmatched)
        SkipLookup.NoData -> stringResource(R.string.skip_query_empty)
        SkipLookup.Failed -> stringResource(R.string.skip_query_failed)
        is SkipLookup.Found -> {
            val intro = stringResource(R.string.player_time_start)
            val outro = stringResource(R.string.player_time_end)
            lookup.segments.joinToString("\n") {
                val label = if (it.kind == SkipSegmentKind.INTRO) intro else outro
                "$label  ${PlayerUtils.stringForTime(it.startMs.toInt())} – ${PlayerUtils.stringForTime(it.endMs.toInt())}"
            }
        }
    }
    val message = if (!settings.prompts && lookup is SkipLookup.Found) {
        status + "\n" + stringResource(R.string.skip_prompts_disabled)
    } else status
    Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = playerDim(R.dimen.vs_10)))
    if (lookup == SkipLookup.TitleSearchAvailable && !settings.tvmaze) {
        TextButton(onClick = onEnable) {
            Text(stringResource(R.string.skip_maze_enable))
        }
    }
}

@Composable
private fun ParamsTimeGroup(sheet: ParamsSheetState, lookup: SkipLookup?) {
    ParamsGroupHeader(R.string.player_params_time, R.drawable.player_ic_params_time)
    val settings by SmartSkipSettings.config.collectAsState()
    SkipMatchStatus(lookup, settings) { SmartSkipSettings.update("smart_skip_tvmaze", true) }
    val startActive = sheet.timeStartText.isNotEmpty()
    val endActive = sheet.timeEndText.isNotEmpty()
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(playerDim(R.dimen.vs_10)),
    ) {
        SheetButton(
            text = timeMarkText(sheet.timeStartText, R.string.player_time_start, R.string.player_params_set_start),
            iconRes = R.drawable.player_ic_params_time_start,
            selected = startActive,
            onClick = sheet.onSetTimeStart,
            modifier = Modifier.weight(1f),
        )
        SheetButton(
            text = timeMarkText(sheet.timeEndText, R.string.player_time_end, R.string.player_params_set_end),
            iconRes = R.drawable.player_ic_params_time_end,
            selected = endActive,
            onClick = sheet.onSetTimeEnd,
            modifier = Modifier.weight(1f),
        )
        SheetActionButton(
            text = stringResource(R.string.common_clear),
            iconRes = R.drawable.ic_delete,
            onClick = sheet.onResetTime,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun timeMarkText(time: String, @StringRes labelRes: Int, @StringRes setRes: Int): String =
    if (time.isEmpty()) stringResource(setRes) else "${stringResource(labelRes)} $time"
