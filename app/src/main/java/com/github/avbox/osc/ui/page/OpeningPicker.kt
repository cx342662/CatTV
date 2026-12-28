package com.github.avbox.osc.ui.page

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.github.avbox.osc.R
import com.github.avbox.osc.player.state.OpeningStyle
import com.github.avbox.osc.player.state.openingDurations
import com.github.avbox.osc.ui.OpeningFrame

internal fun OpeningStyle.labelRes(): Int = when (this) {
    OpeningStyle.Original -> R.string.film_original
    OpeningStyle.Curtain -> R.string.film_curtain
    OpeningStyle.Tiles -> R.string.film_tiles
    OpeningStyle.Iris -> R.string.film_iris
    OpeningStyle.Blinds -> R.string.film_blinds
    OpeningStyle.Cinema -> R.string.film_screen
    OpeningStyle.Focus -> R.string.film_focus
    OpeningStyle.Leak -> R.string.film_leak
    OpeningStyle.Cat -> R.string.film_cat
    OpeningStyle.Aurora -> R.string.film_aurora
    OpeningStyle.Warp -> R.string.film_warp
    OpeningStyle.Ink -> R.string.film_ink
    OpeningStyle.Shutter -> R.string.film_shutter
    OpeningStyle.Disc -> R.string.film_disc
    OpeningStyle.Card -> R.string.film_card
    OpeningStyle.Reel -> R.string.film_reel
}

private val posterOpenings = OpeningStyle.entries.filter { it.posterMotion }

@Composable
internal fun OpeningPicker(
    initial: OpeningStyle, initialMs: Int, dismiss: () -> Unit, save: (OpeningStyle, Int) -> Unit,
) {
    var selected by rememberSaveable { mutableIntStateOf(initial.id) }
    var ms by rememberSaveable { mutableIntStateOf(initialMs) }
    var replay by remember { mutableIntStateOf(0) }
    val style = OpeningStyle.stored(selected)
    val enabled = style != OpeningStyle.Original
    val restart = { replay += 1 }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.widthIn(max = 780.dp).fillMaxWidth(.94f),
            shape = RoundedCornerShape(26.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            BoxWithConstraints {
                val wide = maxWidth >= 596.dp || (maxWidth >= 460.dp && maxWidth > maxHeight * 1.35f)
                val scrollPreview = !wide && maxHeight < maxWidth / 2.1f + 224.dp
                val preview: @Composable () -> Unit = {
                    Column {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.film_transition), Modifier.weight(1f),
                                style = MaterialTheme.typography.titleLarge)
                            TextButton(restart, enabled = enabled) { Text(stringResource(R.string.film_preview)) }
                        }
                        Box(Modifier.fillMaxWidth().aspectRatio(2.1f).clip(RoundedCornerShape(16.dp))
                            .clickable(enabled = enabled, onClick = restart)) {
                            key(selected, ms, replay) { OpeningPreview(style, ms) }
                        }
                    }
                }
                val choose: (OpeningStyle) -> Unit = { selected = it.id; restart() }
                val choices: @Composable ColumnScope.() -> Unit = {
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                        if (scrollPreview) preview()
                        StyleGroup(R.string.film_poster_motion, posterOpenings, style, choose)
                        StyleGroup(R.string.film_signature, listOf(OpeningStyle.Cat, OpeningStyle.Aurora,
                            OpeningStyle.Warp, OpeningStyle.Ink, OpeningStyle.Shutter), style, choose)
                        StyleGroup(R.string.film_modern, listOf(OpeningStyle.Cinema, OpeningStyle.Focus,
                            OpeningStyle.Leak), style, choose)
                        StyleGroup(R.string.film_classic, listOf(OpeningStyle.Curtain, OpeningStyle.Tiles,
                            OpeningStyle.Iris, OpeningStyle.Blinds, OpeningStyle.Original), style, choose)
                        if (enabled) DurationOptions(ms) { ms = it; restart() }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                        TextButton(dismiss) { Text(stringResource(R.string.common_cancel)) }
                        Spacer(Modifier.width(8.dp))
                        FilledTonalButton({ save(style, ms) }) { Text(stringResource(R.string.common_confirm)) }
                    }
                }
                if (wide) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(22.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { preview() }
                        Column(Modifier.weight(1f)) { choices() }
                    }
                } else {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        if (!scrollPreview) preview()
                        choices()
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StyleGroup(title: Int, styles: List<OpeningStyle>, selected: OpeningStyle, choose: (OpeningStyle) -> Unit) {
    Text(stringResource(title), Modifier.padding(top = 10.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.labelLarge)
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (style in styles) {
            FilterChip(selected == style, { choose(style) }, label = { Text(stringResource(style.labelRes())) })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DurationOptions(ms: Int, choose: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Text(stringResource(R.string.film_duration), Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelLarge)
        Text(ms.toString() + " ms", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (duration in openingDurations) {
            FilterChip(ms == duration, { choose(duration) }, label = { Text(duration.toString(), maxLines = 1) })
        }
    }
}

@Composable
private fun OpeningPreview(style: OpeningStyle, ms: Int) {
    Image(painterResource(R.drawable.card_sample_b4), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    if (style == OpeningStyle.Original) return
    val clock = remember { Animatable(0f) }
    val lead = 540
    LaunchedEffect(clock) { clock.animateTo((lead + ms).toFloat(), tween(lead + ms, easing = LinearEasing)) }
    OpeningFrame(
        style, stringArrayResource(R.array.card_local_sample_titles)[5],
        stringResource(R.string.detail_episode_cover_number, 3), null, stringResource(R.string.film_loading),
        elapsedMs = { clock.value }, reveal = { ((clock.value - lead) / ms).coerceIn(0f, 1f) },
    ) {
        Image(painterResource(R.drawable.card_sample_b6), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}
