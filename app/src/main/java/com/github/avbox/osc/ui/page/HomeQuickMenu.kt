package com.github.avbox.osc.ui.page

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.github.avbox.osc.R
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.avbox.osc.util.HomeSettings
import com.github.avbox.osc.util.PosterMotion
import com.github.avbox.osc.util.HomeCardSettings
import com.github.avbox.osc.util.homeCardsEnabled
import com.github.avbox.osc.util.homeHeroVisible
import com.github.avbox.osc.util.RatingDisplaySettings
import com.github.avbox.osc.ui.HomePosterPreference
import com.github.avbox.osc.ui.components.glassTopBarSurface

@Composable
internal fun HomeQuickMenu(expanded: Boolean, dismiss: () -> Unit, menuColors: ColorScheme,
    lists: List<Pair<String,String>>, selected: String, openDrama: () -> Unit, editLayout: (() -> Unit)?, choose: (String) -> Unit) {
    val count by HomeSettings.heroCount.collectAsStateWithLifecycle()
    val filter by HomeSettings.filterVisible.collectAsStateWithLifecycle()
    val current = lists.firstOrNull { it.first == selected } ?: ("" to "推荐")
    val motion by HomeSettings.posterMotion.collectAsStateWithLifecycle()
    var picker by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    MaterialTheme(colorScheme = menuColors) {
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides menuColors.onSurface) {
        if (picker == "motion") DefaultPosterEffectPicker(motion) { picker = "" }
            if (picker == "cards") ThemeCardPreview { picker = "" }
            if (picker == "categories") CategoryStylePicker { picker = "" }
        }
    }
    var page by remember { mutableStateOf("") }
    LaunchedEffect(expanded) { if (!expanded) page = "" }
    val layout by HomeSettings.layoutFlow.collectAsStateWithLifecycle()
    val cards by HomeCardSettings.config.collectAsStateWithLifecycle()
    val titles by HomeSettings.artTitles.collectAsStateWithLifecycle()
    val atmosphere by HomeSettings.dualAtmosphere.collectAsStateWithLifecycle()
    val history by HomeSettings.historyVisible.collectAsStateWithLifecycle()
    MaterialTheme(colorScheme = menuColors) {
    DropdownMenu(expanded, dismiss, modifier = Modifier.width(272.dp).glassTopBarSurface(
            androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
            MaterialTheme.colorScheme.surfaceContainer.copy(alpha = .97f), pressEffect = false,
            surfaceTint = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = .98f)) ,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        tonalElevation = 0.dp, shadowElevation = 4.dp) {
        if (page.isNotEmpty()) DropdownMenuItem(text = { Text("‹ 返回") }, onClick = { page = "" })
        when (page) {
            "轮播张数" -> HomeSettings.heroCounts.forEach { n ->
                DropdownMenuItem(text = { Text("$n 张") }, trailingIcon = { if (count == n) Text("✓") },
                    onClick = { HomeSettings.setHeroCount(n); page = "" })
            }
            "轮播列表" -> (listOf("" to "推荐") + lists).forEach { (id, name) ->
                DropdownMenuItem(text = { Text(name, maxLines = 2) }, trailingIcon = { if (id == current.first) Text("✓") },
                    onClick = { choose(id); page = "" })
            }
            "海报样式" -> listOf(HomeSettings.HomeLayout.Horizontal to "沉浸", HomeSettings.HomeLayout.Vertical to "普通").forEach { (value, label) ->
                DropdownMenuItem(text = { Text(label) }, trailingIcon = { if (layout == value) Text("✓") },
                    onClick = { HomeSettings.layout = value; page = "" })
            }
            "海报排列数" -> HomePosterPreference.choices().forEach { value ->
                DropdownMenuItem(text = { Text(HomePosterPreference.label(value)) },
                    trailingIcon = { if (HomePosterPreference.count == value) Text("✓") },
                    onClick = { HomePosterPreference.select(value); page = "" })
            }
            "评分展示" -> RatingDisplaySettings.platforms.forEach { platform ->
                QuickToggle(platform.uppercase(), RatingDisplaySettings.visible(platform)) { RatingDisplaySettings.setVisible(platform, it) }
            }
            else -> {
            DropdownMenuItem(text = { Text(stringResource(R.string.short_play_drawer_title)) },
                onClick = { dismiss(); openDrama() })
            if (editLayout != null) DropdownMenuItem(text = { Text(stringResource(R.string.discovery_edit_layout)) },
                    onClick = { dismiss(); editLayout() })
                DropdownMenuItem(text = { Text("卡片选择") }, onClick = { dismiss(); picker = "cards" })
                DropdownMenuItem(text = { Text("分类设置") }, onClick = { dismiss(); picker = "categories" })
                DropdownMenuItem(text = { Text("海报样式") },
                    trailingIcon = { Text(if (layout == HomeSettings.HomeLayout.Horizontal) "沉浸 ›" else "普通 ›") },
                    onClick = { page = "海报样式" })
                DropdownMenuItem(text = { Text(stringResource(R.string.list_motion_title)) },
                    trailingIcon = { Text(stringResource(motion.style.label()) + " ›") },
                    onClick = { dismiss(); picker = "motion" })
                QuickToggle("轮播海报显示", homeHeroVisible(cards), HomeCardSettings::setHeroVisible)
                QuickToggle("历史观看显示", history, HomeSettings::setHistoryVisible)
                DropdownMenuItem(text = { Text("轮播张数") }, trailingIcon = { Text("$count 张 ›") },
                    onClick = { page = "轮播张数" })
                DropdownMenuItem(text = { Text("轮播列表") },
                    trailingIcon = { Text(current.second, Modifier.widthIn(max = 128.dp), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
                    onClick = { page = "轮播列表" })
                QuickToggle("筛选按钮", filter, HomeSettings::setFilterVisible)
                DropdownMenuItem(text = { Text("海报排列数") },
                    trailingIcon = { Text(HomePosterPreference.label(HomePosterPreference.count) + " ›") },
                    onClick = { page = "海报排列数" })
                DropdownMenuItem(text = { Text("评分展示") },
                    trailingIcon = { Text("${RatingDisplaySettings.platforms.count { RatingDisplaySettings.visible(it) }} 项 ›") },
                    onClick = { page = "评分展示" })
                QuickToggle("艺术字标题", titles, HomeSettings::setArtTitles)
                QuickToggle("双层氛围背景", atmosphere, HomeSettings::setDualAtmosphere)
            }
        }
    }
    }
}

@Composable
private fun QuickToggle(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    DropdownMenuItem(text = { Text(label) }, onClick = { change(!checked) },
        trailingIcon = { Switch(checked, change, modifier = Modifier.height(28.dp)) })
}

internal fun PosterMotion.label() = when (this) {
    PosterMotion.Auto -> R.string.list_motion_auto
    PosterMotion.Orbit -> R.string.list_motion_orbit
    PosterMotion.Cascade -> R.string.list_motion_cascade
    PosterMotion.Flip -> R.string.list_motion_flip
    PosterMotion.Fan -> R.string.list_motion_fan
    PosterMotion.Slide -> R.string.list_motion_slide
    PosterMotion.Off -> R.string.list_motion_off
}
