package com.github.avbox.osc.ui.player

import android.graphics.Paint
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.avbox.osc.R
import com.github.avbox.osc.player.danmu.DanmuEffectPainter
import com.github.avbox.osc.player.danmu.EFFECT_INSET
import com.github.avbox.osc.player.danmu.leading
import com.github.avbox.osc.player.danmu.trailing
import com.github.avbox.osc.util.DanmuEffect
import com.github.avbox.osc.util.DanmuStyle

private val groups = listOf(
    R.string.dm_fx_light to listOf(DanmuEffect.NEON, DanmuEffect.AURORA, DanmuEffect.PRISM, DanmuEffect.ORBIT),
    R.string.dm_fx_energy to listOf(DanmuEffect.METEOR, DanmuEffect.FLAME, DanmuEffect.LIGHTNING, DanmuEffect.ROCKET),
    R.string.dm_fx_nature to listOf(DanmuEffect.DROP, DanmuEffect.BLOSSOM, DanmuEffect.SNOW, DanmuEffect.BUBBLE),
    R.string.dm_fx_fun to listOf(DanmuEffect.PAW, DanmuEffect.HEART, DanmuEffect.STAR, DanmuEffect.BEAT, DanmuEffect.CAT),
    R.string.dm_fx_scene to listOf(
        DanmuEffect.FILM, DanmuEffect.ARCADE, DanmuEffect.SCROLL,
        DanmuEffect.BUTTERFLY, DanmuEffect.KOI, DanmuEffect.FIREWORK,
    ),
)

private val DanmuEffect.label: Int get() = when (this) {
    DanmuEffect.OFF -> R.string.dm_fx_off
    DanmuEffect.MIX -> R.string.dm_fx_mix
    DanmuEffect.NEON -> R.string.dm_fx_neon
    DanmuEffect.AURORA -> R.string.dm_fx_aurora
    DanmuEffect.PRISM -> R.string.dm_fx_prism
    DanmuEffect.ORBIT -> R.string.dm_fx_orbit
    DanmuEffect.METEOR -> R.string.dm_fx_meteor
    DanmuEffect.FLAME -> R.string.dm_fx_flame
    DanmuEffect.LIGHTNING -> R.string.dm_fx_lightning
    DanmuEffect.ROCKET -> R.string.dm_fx_rocket
    DanmuEffect.DROP -> R.string.dm_fx_drop
    DanmuEffect.BLOSSOM -> R.string.dm_fx_blossom
    DanmuEffect.SNOW -> R.string.dm_fx_snow
    DanmuEffect.BUBBLE -> R.string.dm_fx_bubble
    DanmuEffect.FILM -> R.string.dm_fx_film
    DanmuEffect.ARCADE -> R.string.dm_fx_arcade
    DanmuEffect.SCROLL -> R.string.dm_fx_scroll
    DanmuEffect.BUTTERFLY -> R.string.dm_fx_butterfly
    DanmuEffect.KOI -> R.string.dm_fx_koi
    DanmuEffect.FIREWORK -> R.string.dm_fx_firework
    DanmuEffect.CAT -> R.string.dm_fx_cat
    DanmuEffect.PAW -> R.string.dm_fx_paw
    DanmuEffect.HEART -> R.string.dm_fx_heart
    DanmuEffect.STAR -> R.string.dm_fx_star
    DanmuEffect.BEAT -> R.string.dm_fx_beat
}

@Composable
internal fun DanmuEffectControls(style: DanmuStyle, update: (DanmuStyle) -> Unit) {
    val fx = style.effects
    val choose = { mode: DanmuEffect -> update(style.copy(effects = fx.copy(mode = mode))) }
    var group by rememberSaveable { mutableIntStateOf(groups.indexOfFirst { fx.mode in it.second }.coerceAtLeast(0)) }
    val elapsed = rememberInfiniteTransition(label = "danmu").animateFloat(
        initialValue = 0f, targetValue = 3200f,
        animationSpec = infiniteRepeatable(tween(3200, easing = LinearEasing)), label = "preview",
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (mode in listOf(DanmuEffect.OFF, DanmuEffect.MIX)) {
            DanmuButton(stringResource(mode.label), { choose(mode) },
                Modifier.weight(1f).semantics { selected = mode == fx.mode }, selected = mode == fx.mode)
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        groups.forEachIndexed { i, (name, _) ->
            DanmuButton(stringResource(name), { group = i },
                Modifier.weight(1f).semantics { selected = group == i }, selected = group == i)
        }
    }
    for (pair in groups[group].second.chunked(2)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (mode in pair) {
                EffectTile(mode, mode == fx.mode, elapsed, fx.strength, Modifier.weight(1f)) { choose(mode) }
            }
        }
    }
    Text(stringResource(R.string.dm_fx_current, stringResource(fx.mode.label)),
        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    DanmuSlider(R.string.dm_fx_chance, fx.chance, 5..100, 5, "%") {
        update(style.copy(effects = fx.copy(chance = it)))
    }
    DanmuSlider(R.string.dm_fx_strength, fx.strength, 10..100, 5, "%") {
        update(style.copy(effects = fx.copy(strength = it)))
    }
}

@Composable
private fun EffectTile(
    mode: DanmuEffect, active: Boolean, elapsed: State<Float>, strength: Int,
    modifier: Modifier, onClick: () -> Unit,
) {
    val name = stringResource(mode.label)
    val painter = remember { DanmuEffectPainter() }
    val text = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            isFakeBoldText = true
        }
    }
    Surface(
        onClick = onClick,
        modifier = modifier.height(54.dp).semantics { selected = active; contentDescription = name },
        color = Color(0xff141828), shape = RoundedCornerShape(15.dp),
        border = if (active) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
    ) {
        Canvas(Modifier.fillMaxSize().padding(horizontal = 5.dp)) {
            val age = (elapsed.value.toLong() + 960L) % 3200L
            val height = 27.dp.toPx()
            text.textSize = 14.sp.toPx().coerceAtMost(height * .58f)
            val width = text.measureText(name) + height * (EFFECT_INSET * 2 + mode.leading + mode.trailing)
            val scale = (size.width / width).coerceAtMost(1f)
            val canvas = drawContext.canvas.nativeCanvas
            val save = canvas.save()
            canvas.translate((size.width - width * scale) / 2, (size.height - height * scale) / 2)
            canvas.scale(scale, scale)
            if (painter.paint(canvas, mode, width, height, age, strength, 1f)) {
                canvas.drawText(name, (mode.leading + EFFECT_INSET) * height,
                    (height - text.ascent() - text.descent()) / 2, text)
            }
            canvas.restoreToCount(save)
        }
    }
}
