package com.github.avbox.osc.ui.page

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.avbox.osc.R
import com.github.avbox.osc.ui.HomePosterPreference
import com.github.avbox.osc.ui.components.glassTopBarSurface
import com.github.avbox.osc.util.HomeCardSettings
import com.github.avbox.osc.util.HomeSettings
import com.github.avbox.osc.util.PosterMotion
import com.github.avbox.osc.util.RatingDisplaySettings
import com.github.avbox.osc.util.homeHeroVisible

internal enum class HomeMenuPage(val title: Int, val parent: HomeMenuPage? = null) {
    Display(R.string.quick_home_display),
    Posters(R.string.quick_posters),
    Carousel(R.string.quick_carousel),
    Ratings(R.string.quick_ratings, Display),
    Style(R.string.search_home_poster, Posters),
    Columns(R.string.quick_columns, Posters),
    Count(R.string.quick_carousel_count, Carousel),
    List(R.string.quick_carousel_list, Carousel),
}

private enum class HomePicker { Motion, Cards, Categories }

@Composable
internal fun HomeQuickMenu(
    expanded: Boolean, dismiss: () -> Unit, menuColors: ColorScheme,
    lists: List<Pair<String, String>>, selected: String, openDrama: () -> Unit,
    editLayout: (() -> Unit)?, choose: (String) -> Unit,
) {
    var picker by rememberSaveable { mutableStateOf<HomePicker?>(null) }
    var page by remember(expanded) { mutableStateOf<HomeMenuPage?>(null) }
    val shape = RoundedCornerShape(24.dp)
    MaterialTheme(colorScheme = menuColors) {
        CompositionLocalProvider(LocalContentColor provides menuColors.onSurface) {
            when (picker) {
                HomePicker.Motion -> {
                    val motion by HomeSettings.posterMotion.collectAsStateWithLifecycle()
                    DefaultPosterEffectPicker(motion) { picker = null }
                }
                HomePicker.Cards -> ThemeCardPreview { picker = null }
                HomePicker.Categories -> CategoryStylePicker { picker = null }
                null -> Unit
            }
        }
        DropdownMenu(
            expanded = expanded, onDismissRequest = dismiss,
            scrollState = remember(page) { ScrollState(0) },
            modifier = Modifier.width(252.dp).glassTopBarSurface(
                shape, menuColors.surfaceContainer.copy(alpha = .97f), pressEffect = false,
                surfaceTint = menuColors.surfaceContainer.copy(alpha = .98f),
            ),
            shape = shape, containerColor = Color.Transparent, tonalElevation = 0.dp, shadowElevation = 4.dp,
        ) {
            val current = page
            if (current == null) {
                HomeMenuRoot({ dismiss(); openDrama() }, editLayout?.let { edit -> { dismiss(); edit() } }) {
                    page = it
                }
            } else {
                val back = { page = current.parent }
                DropdownMenuItem(
                    text = { Text(stringResource(current.title), fontWeight = FontWeight.SemiBold) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_arrow_left), stringResource(R.string.common_back), Modifier.size(20.dp)) },
                    onClick = back,
                )
                MenuDivider()
                HomeMenuOptions(current, lists, selected, choose, back, { page = it }) {
                    dismiss()
                    picker = it
                }
            }
        }
    }
}

@Composable
internal fun HomeMenuRoot(openDrama: () -> Unit, editLayout: (() -> Unit)?, navigate: (HomeMenuPage) -> Unit) {
    QuickLink(R.string.short_play_drawer_title, R.drawable.ic_tab_short_play, arrow = false, onClick = openDrama)
    if (editLayout != null) QuickLink(R.string.discovery_edit_layout, R.drawable.ic_edit, arrow = false, onClick = editLayout)
    MenuDivider()
    QuickLink(HomeMenuPage.Display.title, R.drawable.ic_config_poster_style) { navigate(HomeMenuPage.Display) }
    QuickLink(HomeMenuPage.Posters.title, R.drawable.ic_settings_theme) { navigate(HomeMenuPage.Posters) }
    QuickLink(HomeMenuPage.Carousel.title, R.drawable.ic_layout_horizontal) { navigate(HomeMenuPage.Carousel) }
}

@Composable
private fun HomeMenuOptions(
    page: HomeMenuPage, lists: List<Pair<String, String>>, selected: String, choose: (String) -> Unit,
    back: () -> Unit, navigate: (HomeMenuPage) -> Unit, showPicker: (HomePicker) -> Unit,
) {
    when (page) {
        HomeMenuPage.Display -> {
            val history by HomeSettings.historyVisible.collectAsStateWithLifecycle()
            val filter by HomeSettings.filterVisible.collectAsStateWithLifecycle()
            QuickLink(R.string.quick_cards) { showPicker(HomePicker.Cards) }
            QuickLink(R.string.quick_categories) { showPicker(HomePicker.Categories) }
            val visible = RatingDisplaySettings.platforms.count { RatingDisplaySettings.visible(it) }
            QuickLink(HomeMenuPage.Ratings.title, value = stringResource(R.string.quick_rating_count, visible)) {
                navigate(HomeMenuPage.Ratings)
            }
            MenuDivider()
            QuickToggle(stringResource(R.string.quick_history), history, HomeSettings::setHistoryVisible)
            QuickToggle(stringResource(R.string.quick_filter), filter, HomeSettings::setFilterVisible)
        }
        HomeMenuPage.Posters -> {
            val layout by HomeSettings.layoutFlow.collectAsStateWithLifecycle()
            val motion by HomeSettings.posterMotion.collectAsStateWithLifecycle()
            val titles by HomeSettings.artTitles.collectAsStateWithLifecycle()
            val atmosphere by HomeSettings.dualAtmosphere.collectAsStateWithLifecycle()
            QuickLink(HomeMenuPage.Style.title, value = layoutLabel(layout)) { navigate(HomeMenuPage.Style) }
            QuickLink(HomeMenuPage.Columns.title, value = columnLabel(HomePosterPreference.count)) { navigate(HomeMenuPage.Columns) }
            QuickLink(R.string.list_motion_title, value = stringResource(motion.style.label())) { showPicker(HomePicker.Motion) }
            MenuDivider()
            QuickToggle(stringResource(R.string.home_art_titles), titles, HomeSettings::setArtTitles)
            QuickToggle(stringResource(R.string.home_dual_atmosphere), atmosphere, HomeSettings::setDualAtmosphere)
        }
        HomeMenuPage.Carousel -> {
            val cards by HomeCardSettings.config.collectAsStateWithLifecycle()
            val count by HomeSettings.heroCount.collectAsStateWithLifecycle()
            val title = lists.firstOrNull { it.first == selected }?.second ?: stringResource(R.string.home_recommend)
            QuickToggle(stringResource(R.string.quick_show_carousel), homeHeroVisible(cards), HomeCardSettings::setHeroVisible)
            QuickLink(HomeMenuPage.List.title, value = title) { navigate(HomeMenuPage.List) }
            QuickLink(HomeMenuPage.Count.title, value = stringResource(R.string.quick_poster_count, count)) { navigate(HomeMenuPage.Count) }
        }
        HomeMenuPage.Ratings -> RatingDisplaySettings.order.forEach { platform ->
            QuickToggle(platformLabel(platform), RatingDisplaySettings.visible(platform)) {
                RatingDisplaySettings.setVisible(platform, it)
            }
        }
        HomeMenuPage.Style -> {
            val layout by HomeSettings.layoutFlow.collectAsStateWithLifecycle()
            HomeSettings.HomeLayout.entries.forEach { value ->
                QuickChoice(layoutLabel(value), value == layout) { HomeSettings.layout = value; back() }
            }
        }
        HomeMenuPage.Columns -> HomePosterPreference.choices().forEach { value ->
            QuickChoice(columnLabel(value), HomePosterPreference.count == value) { HomePosterPreference.select(value); back() }
        }
        HomeMenuPage.Count -> {
            val count by HomeSettings.heroCount.collectAsStateWithLifecycle()
            HomeSettings.heroCounts.forEach { n ->
                QuickChoice(stringResource(R.string.quick_poster_count, n), n == count) { HomeSettings.setHeroCount(n); back() }
            }
        }
        HomeMenuPage.List -> {
            val current = selected.takeIf { id -> lists.any { it.first == id } }.orEmpty()
            QuickChoice(stringResource(R.string.home_recommend), current.isEmpty()) { choose(""); back() }
            lists.forEach { (id, name) ->
                QuickChoice(name, id == current) { choose(id); back() }
            }
        }
    }
}

@Composable
private fun MenuDivider() {
    HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .55f))
}

@Composable
private fun QuickLink(title: Int, icon: Int? = null, value: String? = null, arrow: Boolean = true, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(title), maxLines = 2, overflow = TextOverflow.Ellipsis) },
        leadingIcon = if (icon != null) { { Icon(painterResource(icon), null, Modifier.size(21.dp)) } } else null,
        trailingIcon = if (arrow) {
            {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (value != null) Text(value, Modifier.widthIn(max = 98.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(18.dp))
                }
            }
        } else null,
        onClick = onClick,
    )
}

@Composable
private fun QuickToggle(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    DropdownMenuItem(text = { Text(label) }, onClick = { change(!checked) },
        trailingIcon = { Switch(checked, change, modifier = Modifier.height(28.dp)) })
}

@Composable
private fun QuickChoice(label: String, active: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        modifier = Modifier.semantics { selected = active },
        trailingIcon = { if (active) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary) },
        onClick = onClick,
    )
}

@Composable
private fun layoutLabel(layout: HomeSettings.HomeLayout) = stringResource(
    if (layout == HomeSettings.HomeLayout.Horizontal) R.string.search_layout_horizontal else R.string.search_layout_vertical
)

@Composable
private fun columnLabel(value: Int) = if (value == 0) stringResource(R.string.quick_auto)
else stringResource(R.string.quick_columns_count, value)

@Composable
private fun platformLabel(platform: String) = when (platform) {
    "douban" -> stringResource(R.string.detail_douban_rating)
    "tomatoes" -> stringResource(R.string.quick_critics)
    "popcorn" -> stringResource(R.string.quick_audience)
    "imdb" -> "IMDb"
    "tmdb" -> "TMDB"
    "trakt" -> "Trakt"
    "metacritic" -> "Metacritic"
    else -> platform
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
