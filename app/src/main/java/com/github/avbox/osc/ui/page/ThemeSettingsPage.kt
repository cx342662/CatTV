@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.github.avbox.osc.ui.page

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.R
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.CapsuleSegmentedButton
import com.github.avbox.osc.ui.components.PhoneMockupPreview
import com.github.avbox.osc.ui.components.SegmentOption
import com.github.avbox.osc.ui.components.SettingsCard
import com.github.avbox.osc.ui.components.SettingsCardPosition
import com.github.avbox.osc.ui.components.SettingsGroup
import com.github.avbox.osc.ui.components.SettingsSwitch
import com.github.avbox.osc.ui.components.SettingsSwitchRow
import com.github.avbox.osc.ui.components.ThemeColorPickerSheet
import com.github.avbox.osc.ui.components.TopBarActionBox
import com.github.avbox.osc.ui.theme.AppThemeState
import com.github.avbox.osc.ui.theme.LiquidGlassState
import com.github.avbox.osc.ui.theme.PaletteStyles
import com.github.avbox.osc.ui.theme.PresetSeeds
import com.github.avbox.osc.ui.theme.ThemeMode
import com.github.avbox.osc.ui.theme.ThemeSource
import com.github.avbox.osc.ui.theme.filterChipColors
import com.materialkolor.PaletteStyle
import kotlin.math.roundToInt

private const val DisabledAlpha = 0.45f

private val PresetSeedCardSpacing = 12.dp

private val PresetSeedMinCardWidth = 80.dp

private const val PresetSeedNarrowColumns = 4

private const val PresetSeedWideColumns = 8

@Composable
fun ThemeSettingsScreen(onNavigateBack: () -> Unit) {
    val config = AppThemeState.config
    val isCustom = config.source == ThemeSource.CUSTOM
    var seedPickerOpen by remember { mutableStateOf(false) }
    val glassConfig = LiquidGlassState.config
    var blurValue by remember(glassConfig.blurDp) { mutableStateOf(glassConfig.blurDp) }
    var distortionValue by remember(glassConfig.distortionDp) { mutableStateOf(glassConfig.distortionDp) }
    var translucencyValue by remember(glassConfig.translucency) { mutableStateOf(glassConfig.translucency) }

    val listState = rememberScrollState()
    var iconsOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val iconVm: LauncherIconViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val activeIcon by iconVm.selected.collectAsState()
    if (iconsOpen) {
        androidx.activity.compose.BackHandler { iconsOpen = false }
        AppTopBarScaffold(
            titleContent = { Text(stringResource(R.string.launcher_icon_title), style = MaterialTheme.typography.headlineSmall) },
            navigationIcon = { TopBarActionBox(R.drawable.ic_arrow_left, stringResource(R.string.common_back), onClick = { iconsOpen = false }) },
        ) { top, _ ->
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = top + 12.dp, bottom = 48.dp)) {
                LauncherIconSettings()
            }
        }
        return
    }

    AppTopBarScaffold(
        titleContent = {
            Text(
                text = stringResource(R.string.settings_theme),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        navigationIcon = {
            TopBarActionBox(R.drawable.ic_arrow_left, stringResource(R.string.common_back), onClick = onNavigateBack)
        },
    ) { topPad, _ ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(listState)
                .padding(horizontal = 16.dp)
                .padding(bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            Spacer(Modifier.height(topPad - 20.dp))

            SettingsCard(SettingsCardPosition.SINGLE) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    PhoneMockupPreview()
                }
            }

            SettingsCard(SettingsCardPosition.SINGLE) {
                Row(Modifier.fillMaxWidth().clickable { iconsOpen = true }.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    IconArtwork(activeIcon, Modifier.size(42.dp))
                    Text(stringResource(R.string.launcher_icon_title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Text("›", style = MaterialTheme.typography.headlineSmall)
                }
            }
            SettingsGroup(title = stringResource(R.string.theme_color)) {
                ThemeCard(SettingsCardPosition.FIRST) {
                    CustomThemeSwitchRow(
                        checked = isCustom,
                        onCheckedChange = { checked ->
                            AppThemeState.source =
                                if (checked) ThemeSource.CUSTOM else ThemeSource.SYSTEM
                        },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.theme_pure_black),
                        leadingIconRes = R.drawable.ic_dark_mode,
                        checked = config.pureBlack,
                        onCheckedChange = { AppThemeState.pureBlack = it },
                    )
                }
                ThemeCard(SettingsCardPosition.MIDDLE) {
                    ThemeModeRow(
                        currentMode = config.mode,
                        onModeSelected = { AppThemeState.mode = it },
                    )
                }
                ThemeCard(SettingsCardPosition.MIDDLE, enabled = isCustom) {
                    PresetSeedsRow(
                        currentSeed = config.seedArgb,
                        style = config.style,
                        enabled = isCustom,
                        onSeedSelected = { AppThemeState.seed = it },
                    )
                }
                ThemeCard(SettingsCardPosition.MIDDLE, enabled = isCustom) {
                    CustomSeedRow(
                        seedArgb = config.seedArgb,
                        enabled = isCustom,
                        onClick = { seedPickerOpen = true },
                    )
                }
                ThemeCard(SettingsCardPosition.LAST, enabled = isCustom) {
                    VariantSelectorRow(
                        currentStyle = config.style,
                        enabled = isCustom,
                        onStyleSelected = { AppThemeState.style = it },
                    )
                }
            }

            SettingsGroup(title = stringResource(R.string.theme_app_effects)) {
                SettingsCard(SettingsCardPosition.FIRST) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = stringResource(R.string.theme_liquid_glass),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { LiquidGlassState.restoreDefaults() }) {
                                Text(stringResource(R.string.theme_reset))
                            }
                        }
                        Text(
                            text = stringResource(R.string.theme_liquid_glass_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.theme_nav_bar),
                        checked = glassConfig.navbarEnabled,
                        onCheckedChange = { LiquidGlassState.navbarEnabled = it },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.theme_app_controls),
                        checked = glassConfig.controlsEnabled,
                        onCheckedChange = { LiquidGlassState.controlsEnabled = it },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    GlassSliderRow(
                        title = stringResource(R.string.theme_blur),
                        value = blurValue,
                        valueRange = LiquidGlassState.BLUR_RANGE,
                        onValueChange = { blurValue = it },
                        onValueChangeFinished = { LiquidGlassState.blurDp = blurValue },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    GlassSliderRow(
                        title = stringResource(R.string.theme_distortion),
                        value = distortionValue,
                        valueRange = LiquidGlassState.DISTORTION_RANGE,
                        onValueChange = { distortionValue = it },
                        onValueChangeFinished = { LiquidGlassState.distortionDp = distortionValue },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    GlassSliderRow(
                        title = stringResource(R.string.theme_translucency),
                        value = translucencyValue,
                        valueRange = LiquidGlassState.TRANSLUCENCY_RANGE,
                        onValueChange = { translucencyValue = it },
                        onValueChangeFinished = { LiquidGlassState.translucency = translucencyValue },
                        valueText = "${(translucencyValue * 100f).roundToInt()}%",
                    )
                }
                SettingsCard(SettingsCardPosition.LAST) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.theme_dispersion),
                        checked = glassConfig.dispersion,
                        onCheckedChange = { LiquidGlassState.dispersion = it },
                    )
                }
            }

            SettingsCard(SettingsCardPosition.SINGLE) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.control_size_title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = { com.github.avbox.osc.ui.theme.ControlSizeState.reset() }) { Text(stringResource(R.string.theme_reset)) }
                }
                Text(stringResource(R.string.control_size_hint), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyMedium)
                val controls = com.github.avbox.osc.ui.theme.ControlSizeState
                GlassSliderRow(stringResource(R.string.discovery_spacing), controls.iconGap.toFloat(), 4f..24f,
                    { controls.updateGap(it.roundToInt()) }, {}, "${controls.iconGap} dp", steps = 19)
                val labels = listOf(R.string.control_size_top, R.string.control_size_clover, R.string.control_size_nav_height, R.string.control_size_nav_icon, R.string.control_size_search, R.string.control_size_search_icon)
                labels.forEachIndexed { index, label ->
                    val value = com.github.avbox.osc.ui.theme.ControlSizeState.values[index]
                    GlassSliderRow(stringResource(label), value.toFloat(), 60f..120f,
                        { com.github.avbox.osc.ui.theme.ControlSizeState.update(index, it.roundToInt()) }, {}, "$value%", steps = 11)
                }
            }

            Spacer(Modifier.height(36.dp))
        }
    }

    if (seedPickerOpen) {
        ThemeColorPickerSheet(
            title = stringResource(R.string.theme_custom_color),
            initialColor = config.seedArgb,
            onConfirm = { argb ->
                AppThemeState.seed = argb
            },
            onDismiss = { seedPickerOpen = false },
        )
    }
}

@Composable
private fun ThemeCard(
    position: SettingsCardPosition,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    SettingsCard(
        position = position,
        modifier = Modifier.then(if (enabled) Modifier else Modifier.alpha(DisabledAlpha)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            content()
        }
    }
}

@Composable
private fun CustomThemeSwitchRow(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.theme_custom_theme),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(16.dp))
        SettingsSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun GlassSliderRow(
    title: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    valueText: String = value.roundToInt().toString(),
    steps: Int = 0,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(16.dp))
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ) {
                Text(
                    text = valueText,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Slider(
            value = value,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = valueRange,
            steps = steps,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                disabledThumbColor = MaterialTheme.colorScheme.outline,
                disabledActiveTrackColor = MaterialTheme.colorScheme.outline,
                disabledInactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
        )
    }
}

@Composable
private fun ThemeModeRow(currentMode: Int, onModeSelected: (Int) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.theme_mode),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(8.dp))
        CapsuleSegmentedButton(
            options = listOf(
                SegmentOption(
                    label = stringResource(R.string.theme_mode_auto),
                    value = ThemeMode.FOLLOW_SYSTEM,
                    iconPainter = painterResource(R.drawable.ic_brightness_auto),
                ),
                SegmentOption(
                    label = stringResource(R.string.theme_mode_light),
                    value = ThemeMode.LIGHT,
                    iconPainter = painterResource(R.drawable.ic_light_mode),
                ),
                SegmentOption(
                    label = stringResource(R.string.theme_mode_dark),
                    value = ThemeMode.DARK,
                    iconPainter = painterResource(R.drawable.ic_dark_mode),
                ),
            ),
            selectedValue = currentMode,
            onOptionSelected = onModeSelected,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun CustomSeedRow(seedArgb: Int, enabled: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.theme_custom_color),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(16.dp))
        val seedShape = MaterialTheme.shapes.small
        Surface(
            modifier = Modifier
                .size(40.dp)
                .clip(seedShape)
                .clickable(enabled = enabled, onClick = onClick),
            shape = seedShape,
            color = Color(seedArgb),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {}
    }
}

@Composable
private fun VariantSelectorRow(
    currentStyle: PaletteStyle,
    enabled: Boolean,
    onStyleSelected: (PaletteStyle) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.theme_palette_style),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PaletteStyles.forEach { (style, labelRes) ->
                FilterChip(
                    selected = currentStyle == style,
                    onClick = { onStyleSelected(style) },
                    enabled = enabled,
                    label = { Text(stringResource(labelRes)) },
                    colors = MaterialTheme.colorScheme.filterChipColors(),
                )
            }
        }
    }
}

@Composable
private fun PresetSeedsRow(
    currentSeed: Int,
    style: PaletteStyle,
    enabled: Boolean,
    onSeedSelected: (Int) -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val wideColumnsMinWidth = PresetSeedMinCardWidth * PresetSeedWideColumns +
            PresetSeedCardSpacing * (PresetSeedWideColumns - 1)
        val columns =
            if (maxWidth >= wideColumnsMinWidth) PresetSeedWideColumns
            else PresetSeedNarrowColumns
        Column {
            PresetSeeds.chunked(columns).forEachIndexed { rowIndex, rowItems ->
                if (rowIndex > 0) Spacer(Modifier.height(PresetSeedCardSpacing))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(PresetSeedCardSpacing),
                ) {
                    rowItems.forEach { (nameRes, argb) ->
                        key(argb, style) {
                            PresetSeedCard(
                                nameRes = nameRes,
                                seedArgb = argb,
                                selected = currentSeed == argb,
                                style = style,
                                enabled = enabled,
                                onClick = { onSeedSelected(argb) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    repeat(columns - rowItems.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun PresetSeedCard(
    nameRes: Int,
    seedArgb: Int,
    selected: Boolean,
    style: PaletteStyle,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val previewScheme by produceState(
        initialValue = MaterialTheme.colorScheme,
        key1 = seedArgb,
        key2 = style,
    ) {
        value = AppThemeState.previewScheme(seedArgb, style)
    }
    val borderColor = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent
    val cardShape = RoundedCornerShape(16.dp)
    Surface(
        modifier = modifier
            .aspectRatio(1f)
            .clip(cardShape)
            .clickable(enabled = enabled, onClick = onClick),
        shape = cardShape,
        color = previewScheme.surfaceContainer,
        border = BorderStroke(2.dp, borderColor),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val unit = maxWidth
            val barHeight = unit * 0.14f
            val gap = unit * 0.05f
            val blockCorner = unit * 0.04f
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(unit * 0.08f),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .fillMaxWidth(0.6f)
                        .height(barHeight)
                        .background(previewScheme.primary, RoundedCornerShape(barHeight / 2)),
                )
                if (selected) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(unit * 0.25f),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(unit * 0.04f),
                        )
                    }
                }
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth(),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(barHeight)
                                .background(previewScheme.secondary, RoundedCornerShape(blockCorner)),
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(barHeight)
                                .background(previewScheme.tertiary, RoundedCornerShape(blockCorner)),
                        )
                    }
                    Spacer(Modifier.height(gap))
                    Text(
                        text = stringResource(nameRes),
                        style = MaterialTheme.typography.labelSmall,
                        color = previewScheme.onSurface,
                        maxLines = 1,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}


private val iconArt = listOf(R.drawable.launcher_choice_default, R.drawable.launcher_choice_blue,
    R.drawable.launcher_choice_red, R.drawable.launcher_choice_white, R.drawable.launcher_choice_sketch,
    R.drawable.launcher_choice_glow)

@Composable
private fun IconArtwork(index: Int, modifier: Modifier) {
    Box(modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(23))
        .background(if (index == 5) Color.Black else Color.White)) {
        androidx.compose.foundation.Image(painterResource(iconArt[index]), null, Modifier.fillMaxSize().graphicsLayer {
            val zoom = when(index) { 4 -> 1.32f; 2 -> 1.05f; else -> 1f }
            scaleX = zoom
            scaleY = zoom
        }, contentScale = androidx.compose.ui.layout.ContentScale.Crop)
    }
}

@Composable
internal fun LauncherIconSettings() {
    val vm: LauncherIconViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val selected by vm.selected.collectAsState()
    val labels = androidx.compose.ui.res.stringArrayResource(R.array.launcher_icon_choices)
    val accent = MaterialTheme.colorScheme.primary
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= 600.dp) 6 else 3
        val side = ((maxWidth - 12.dp * (columns - 1)) / columns).coerceAtMost(118.dp)
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            iconArt.indices.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)) {
                    row.forEach { index ->
                        val checked = selected == index
                        val shape = androidx.compose.foundation.shape.RoundedCornerShape(23)
                        Column(Modifier.width(side).clickable { vm.select(index) }, horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.size(side).border(if (checked) 3.dp else 1.dp,
                                if (checked) accent else MaterialTheme.colorScheme.outlineVariant, shape).padding(5.dp)) {
                                IconArtwork(index, Modifier.fillMaxSize())
                                if (checked) Icon(Icons.Filled.Check, null, Modifier.align(Alignment.BottomEnd)
                                    .size(24.dp).background(accent, androidx.compose.foundation.shape.CircleShape).padding(4.dp),
                                    tint = MaterialTheme.colorScheme.onPrimary)
                            }
                            Text(labels[index], Modifier.padding(top = 6.dp), color = if (checked) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun HomeStyleControls() {
    val cardConfig by com.github.avbox.osc.util.HomeCardSettings.config.collectAsState()
    val cardsEnabled = com.github.avbox.osc.util.homeCardsEnabled(cardConfig)
    var navigationPreviewOpen by remember { mutableStateOf(false) }
    if (navigationPreviewOpen) NavigationCardPreview { navigationPreviewOpen = false }
    var cardPreviewOpen by remember { mutableStateOf(false) }
    if (cardPreviewOpen) ThemeCardPreview(onDismiss = { cardPreviewOpen = false })
            SettingsCard(SettingsCardPosition.SINGLE) {
                SettingsSwitchRow(title = stringResource(R.string.home_hero_visible),
                        leadingIconRes = R.drawable.ic_layout_horizontal,
                    checked = com.github.avbox.osc.util.homeHeroVisible(cardConfig),
                    onCheckedChange = { com.github.avbox.osc.util.HomeCardSettings.setHeroVisible(it) })
            }

            val catalog = androidx.lifecycle.viewmodel.compose.viewModel<CardPreviewViewModel>()
            val sections by catalog.categories.collectAsState()
            val layout by com.github.avbox.osc.util.HomeSettings.layoutFlow.collectAsState()
            HomeShelfSettings(cardConfig, catalog.sourceKey, homeCategories(sections),
                layout == com.github.avbox.osc.util.HomeSettings.HomeLayout.Horizontal,
                categoryStyle = com.github.avbox.osc.util.CategoryPreferences.style,
                save = com.github.avbox.osc.util.HomeCardSettings::setShelf)

            val atmosphere by com.github.avbox.osc.util.HomeSettings.dualAtmosphere.collectAsState()
            SettingsCard(SettingsCardPosition.SINGLE) {
                SettingsSwitchRow(
                    title = stringResource(R.string.home_dual_atmosphere),
                    leadingIconRes = R.drawable.ic_layout_horizontal,
                    checked = atmosphere,
                    onCheckedChange = com.github.avbox.osc.util.HomeSettings::setDualAtmosphere,
                )
            }
            val artTitles by com.github.avbox.osc.util.HomeSettings.artTitles.collectAsState()
            SettingsCard(SettingsCardPosition.SINGLE) {
                SettingsSwitchRow(
                    title = stringResource(R.string.home_art_titles),
                    leadingIconRes = R.drawable.ic_layout_horizontal,
                    checked = artTitles,
                    onCheckedChange = com.github.avbox.osc.util.HomeSettings::setArtTitles,
                )
            }

            SettingsGroup(title = stringResource(R.string.card_preview_title)) {
                SettingsCard(SettingsCardPosition.FIRST) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.card_custom_enabled),
                        leadingIconRes = R.drawable.ic_card_source,
                        checked = cardsEnabled,
                        onCheckedChange = { com.github.avbox.osc.util.HomeCardSettings.setEnabled(it) },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    com.github.avbox.osc.ui.components.SettingsRow(
                        title = stringResource(R.string.card_preview_title),
                        leadingIconRes = R.drawable.ic_episode_grid_all,
                        onClick = { cardPreviewOpen = true },
                    )
                }
                SettingsCard(SettingsCardPosition.LAST) {
                    com.github.avbox.osc.ui.components.SettingsRow(
                        title = stringResource(R.string.card_restore_default),
                        leadingIconRes = R.drawable.ic_player_rotate,
                        onClick = { com.github.avbox.osc.util.HomeCardSettings.reset() },
                    )
                }
            }

            var categoryPicker by remember { mutableStateOf(false) }
            if (categoryPicker) CategoryStylePicker { categoryPicker = false }
            SettingsGroup(title = stringResource(R.string.card_navigation_title)) {
                SettingsCard(SettingsCardPosition.FIRST) {
                    com.github.avbox.osc.ui.components.SettingsRow(
                        title = stringResource(R.string.home_all_categories),
                        valueText = androidx.compose.ui.res.stringArrayResource(R.array.category_styles)[
                            com.github.avbox.osc.util.categoryDisplayStyle(cardConfig, com.github.avbox.osc.util.CategoryPreferences.style).ordinal],
                        onClick = { categoryPicker = true },
                    )
                }
                SettingsCard(SettingsCardPosition.LAST) {
                    com.github.avbox.osc.ui.components.SettingsRow(
                        title = stringResource(R.string.navigation_cards),
                        onClick = { navigationPreviewOpen = true },
                    )
                }
            }

            SettingsGroup(title = stringResource(R.string.rating_display_settings)) {
                SettingsCard(SettingsCardPosition.SINGLE) { RatingIconControls() }
            }
}
