package com.github.avbox.osc.ui.page

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.github.avbox.osc.R
import com.github.avbox.osc.ui.components.categoryPlaceholder
import com.github.avbox.osc.ui.rememberPosterEntrance
import com.github.avbox.osc.util.HomeSettings
import com.github.avbox.osc.util.PosterEffect
import com.github.avbox.osc.util.PosterMotion
import com.github.avbox.osc.util.posterMotionPreference
import kotlin.math.roundToInt

@Composable
internal fun DefaultPosterEffectPicker(effect: PosterEffect, dismiss: () -> Unit) {
    PosterEffectPicker(stringResource(R.string.list_motion_title), effect, dismiss = dismiss) { result ->
        result?.let(HomeSettings::setPosterMotion)
        dismiss()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PosterEffectPicker(
    title: String,
    initial: PosterEffect?,
    automatic: PosterMotion = PosterMotion.Orbit,
    allowInherit: Boolean = false,
    dismiss: () -> Unit,
    confirm: (PosterEffect?) -> Unit,
) {
    val fallback = posterMotionPreference()
    var selection by rememberSaveable { mutableStateOf(initial?.style?.name) }
    var ms by rememberSaveable { mutableIntStateOf((initial ?: fallback).durationMs) }
    val choice = PosterMotion.entries.firstOrNull { it.name == selection }
    val effect = choice?.let { PosterEffect(it, ms) }
    val current = effect ?: fallback
    var previewMs by remember { mutableIntStateOf(current.durationMs) }
    var replay by remember { mutableIntStateOf(0) }
    val colors = MaterialTheme.colorScheme
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier.widthIn(max = 420.dp).fillMaxWidth(.94f),
            shape = RoundedCornerShape(28.dp), color = colors.surfaceContainer,
        ) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    TextButton({ replay++ }, enabled = current.style != PosterMotion.Off) {
                        Text(stringResource(R.string.list_motion_replay))
                    }
                }
                key(selection, previewMs, replay) {
                    PosterEffectPreview(automatic, current.copy(durationMs = previewMs))
                }
                Spacer(Modifier.height(10.dp))
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (allowInherit) {
                        FilterChip(choice == null, { selection = null; previewMs = fallback.durationMs },
                            label = { Text(stringResource(R.string.list_motion_inherit)) })
                    }
                    PosterMotion.entries.forEach { style ->
                        FilterChip(choice == style, { selection = style.name; previewMs = ms },
                            label = { Text(stringResource(style.label())) })
                    }
                }
                if (current.style != PosterMotion.Off) {
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.list_motion_duration), Modifier.weight(1f))
                        Text(current.durationMs.toString() + " ms", color = colors.primary,
                            style = MaterialTheme.typography.labelLarge)
                    }
                    Slider(
                        value = current.durationMs.toFloat(),
                        onValueChange = {
                            if (choice == null) selection = current.style.name
                            ms = (it / 100f).roundToInt() * 100
                        },
                        valueRange = PosterEffect.MIN_MS.toFloat()..PosterEffect.MAX_MS.toFloat(),
                        steps = (PosterEffect.MAX_MS - PosterEffect.MIN_MS) / 100 - 1,
                        onValueChangeFinished = { previewMs = ms; replay++ },
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(dismiss) { Text(stringResource(R.string.common_cancel)) }
                    Spacer(Modifier.width(8.dp))
                    FilledTonalButton({ confirm(effect) }) { Text(stringResource(R.string.common_confirm)) }
                }
            }
        }
    }
}

@Composable
private fun PosterEffectPreview(automatic: PosterMotion, effect: PosterEffect) {
    val entrance = rememberPosterEntrance(automatic, effect)
    val grid = rememberLazyGridState()
    val animation = entrance.bind(grid, count = 6, headers = 0)
    Box(Modifier.fillMaxWidth().height(174.dp).clip(RoundedCornerShape(18.dp))
        .background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(3), state = grid, userScrollEnabled = false,
            modifier = Modifier.size(166.dp, 166.dp).then(animation?.backdrop() ?: Modifier),
            horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            items(6) { index ->
                Image(painterResource(categoryPlaceholder(index)), null,
                    (animation?.card(index) ?: Modifier).fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(5.dp)),
                    contentScale = ContentScale.Crop)
            }
        }
    }
}
