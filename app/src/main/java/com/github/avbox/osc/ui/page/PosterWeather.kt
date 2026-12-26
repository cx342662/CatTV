package com.github.avbox.osc.ui.page

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.avbox.osc.R
import kotlinx.coroutines.delay
import kotlin.math.*

@Composable
internal fun PosterWeather(top: Dp = 0.dp, model: WeatherViewModel = viewModel()) {
    val context = LocalContext.current
    var active by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var attempts by remember { mutableIntStateOf(0) }
    val state by model.weather.collectAsState()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        expanded = !granted
        attempts++
    }
    LifecycleResumeEffect(Unit) {
        active = true
        onPauseOrDispose { active = false }
    }
    var handled by remember { mutableIntStateOf(0) }
    LaunchedEffect(active, attempts) {
        if (active) {
            val force = handled != attempts
            handled = attempts
            model.refresh(force)
            while (true) {
                delay(60_000L)
                model.refresh(false)
            }
        }
    }
    WeatherScene(state, active, top) { expanded = true }
    if (expanded) {
        val denied = state.issue == WeatherIssue.PERMISSION
        val disabled = state.issue == WeatherIssue.DISABLED
        AlertDialog(
            onDismissRequest = { expanded = false },
            title = { Text(stringResource(R.string.wx_today)) },
            text = {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val reading = state.data
                    if (reading != null) {
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(skyBrush(reading))
                            .padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("${reading.degrees}°C", fontSize = 36.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                                Text(skyName(reading), color = Color.White)
                            }
                            WeatherDrawing(reading, active, Modifier.size(80.dp))
                        }
                        val at = android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(reading.time * 1000))
                        Text(stringResource(R.string.wx_at, at))
                    } else {
                        Text(stringResource(when {
                            state.busy -> R.string.wx_loading
                            denied -> R.string.wx_permission
                            disabled -> R.string.wx_disabled
                            state.issue == WeatherIssue.NO_FIX -> R.string.wx_fix
                            else -> R.string.wx_network
                        }))
                    }
                    Text(stringResource(R.string.wx_privacy), style = MaterialTheme.typography.bodySmall)
                    if (denied || disabled) TextButton(onClick = {
                        val intent = if (disabled) Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                            else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName))
                        runCatching { context.startActivity(intent) }
                    }) { Text(stringResource(R.string.wx_settings)) }
                }
            },
            confirmButton = {
                TextButton(enabled = !state.busy, onClick = {
                    if (denied) launcher.launch(Manifest.permission.ACCESS_COARSE_LOCATION) else attempts++
                }) { Text(stringResource(if (denied) R.string.wx_allow else R.string.wx_refresh)) }
            },
            dismissButton = { TextButton(onClick = { expanded = false }) { Text(stringResource(R.string.common_done)) } }
        )
    }
}

@Composable
private fun skyName(data: Conditions) = stringResource(when (data.sky) {
    Sky.SUN -> if (data.day) R.string.wx_sun else R.string.wx_night
    Sky.CLOUD -> R.string.wx_cloud
    Sky.RAIN -> R.string.wx_rain
    Sky.SNOW -> R.string.wx_snow
    Sky.STORM -> R.string.wx_storm
    Sky.FOG -> R.string.wx_fog
})

private fun skyBrush(data: Conditions?): Brush {
    val tone = when {
        data == null -> 0x99465568
        data.sky == Sky.STORM -> 0xed625293
        data.sky == Sky.RAIN -> 0xed347599
        !data.day -> 0xed51488c
        data.sky == Sky.SUN -> 0xed377fc1
        else -> 0xed627e98
    }
    return Brush.linearGradient(listOf(Color(tone), Color(0xdb14253f)))
}

@Composable
internal fun WeatherScene(state: WeatherState, active: Boolean, top: Dp = 0.dp, open: () -> Unit) {
    val data = state.data
    Box(Modifier.fillMaxSize()) {
        if (data != null) {
            val phase = if (active) rememberInfiniteTransition(label = "poster weather").animateFloat(
                0f, 1f, infiniteRepeatable(tween(18000, easing = LinearEasing)), label = "sky"
            ) else remember { mutableFloatStateOf(0f) }
            Canvas(Modifier.fillMaxWidth().heightIn(max = 560.dp).fillMaxHeight(.29f)
                .clipToBounds().graphicsLayer()) {
                drawPosterSky(data, phase.value)
            }
        }
        val shadow = Shadow(Color.Black.copy(alpha = .88f), Offset(0f, 2f), 8f)
        Row(Modifier.padding(top = top, start = 16.dp).heightIn(min = 48.dp).clickable(onClick = open),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (data != null) {
                Text("${data.degrees}°C", color = Color.White, style = MaterialTheme.typography.titleLarge.copy(fontSize = 19.sp,
                    fontWeight = FontWeight.Medium, shadow = shadow))
                Text(skyName(data), color = Color.White, style = MaterialTheme.typography.bodySmall.copy(shadow = shadow))
            } else {
                Text(stringResource(when {
                    state.busy || state.issue == null -> R.string.wx_loading
                    state.issue == WeatherIssue.PERMISSION -> R.string.wx_off
                    state.issue == WeatherIssue.DISABLED -> R.string.wx_gps
                    state.issue == WeatherIssue.NO_FIX -> R.string.wx_fix
                    else -> R.string.wx_error
                }), color = Color.White, style = MaterialTheme.typography.bodySmall.copy(shadow = shadow))
            }
        }
    }
}

// The sky fades out before the poster's focal area. All motion loops over 18 seconds.
internal fun DrawScope.drawPosterSky(data: Conditions, phase: Float) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return
    val angle = phase * 2f * PI.toFloat()
    val storm = data.sky == Sky.STORM
    val fog = data.sky == Sky.FOG
    val cloud = data.sky == Sky.CLOUD
    val snow = data.sky == Sky.SNOW
    val clear = data.sky == Sky.SUN
    val tone = when {
        !data.day -> Color(0xff152441)
        clear -> Color(0xfff9ba76)
        fog -> Color(0xffb7cfdb)
        else -> Color(0xff213b57)
    }
    drawRect(Brush.verticalGradient(listOf(tone.copy(alpha = if (clear) .1f else .2f), tone.copy(alpha = 0f))))
    fun haze(x: Float, y: Float, rx: Float, ry: Float, color: Color) {
        val center = Offset(w * x, h * y)
        val radius = w * rx
        scale(1f, h * ry / radius, center) {
            drawCircle(Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), center, radius), radius, center)
        }
    }
    if (clear) {
        val x = .78f + .045f * sin(angle)
        if (data.day) {
            // Morning light enters from outside the frame. Feather the shafts on both sides.
            val warm = Color(0xffffdfa0)
            haze(x, 0f, .46f, .86f, warm.copy(alpha = .44f + .06f * cos(angle * 2)))
            haze(x, .02f, .16f, .28f, Color(0xfffff5d4).copy(alpha = .64f))
            repeat(5) { i ->
                val origin = Offset(w * (x + (i - 2) * .032f), 0f)
                val reach = h * (.59f + .09f * (i % 3))
                val width = w * (.02f + .024f * (i % 2))
                rotate(21f + (2 - i) * 6f + 3f * sin(angle + i), origin) {
                    scale(width / reach, 1f, origin) {
                        drawCircle(Brush.radialGradient(listOf(warm.copy(alpha = .14f), warm.copy(alpha = 0f)),
                            origin, reach), reach, origin)
                    }
                }
            }
        } else {
            haze(x, .03f, .45f, .79f, Color(0xffa3cfff).copy(alpha = .31f))
            repeat(21) { i ->
                val point = Offset(w * (i * .618034f % 1f), h * (.1f + i * .377f % .58f))
                val light = Color.White.copy(alpha = .49f + .34f * sin(angle * (2 + i % 4) + i))
                drawCircle(light, (.48f + .2f * (i % 3)).dp.toPx(), point)
            }
        }
        return
    }
    val mist = if (data.day) Color(0xffedf6fc) else Color(0xffabc8eb)
    repeat(if (fog) 14 else 7) { i ->
        val drift = angle * (1 + i % 2) + i * 2.4f
        val x = (i * .382f % 1f) + .19f * sin(drift)
        val y = .08f + (i * .317f % 1f) * (if (fog) .54f else .25f) + .04f * cos(drift)
        haze(x, y, .32f + .07f * (i % 4), if (fog) .11f + .05f * (i % 3) else .34f,
            mist.copy(alpha = if (fog) .2f else if (cloud) .19f else .085f))
    }
    if (cloud || fog) return
    if (storm) haze(.67f, .1f, .38f, .64f, Color(0xffd9dfff).copy(alpha = .28f * max(0f, cos(angle * 3)).pow(36)))
    repeat(if (snow) 32 else if (storm) 76 else 48) { i ->
        val depth = i * 17 % 31 / 31f
        val speed = if (snow) 3 + (depth * 4).toInt() else 20 + (depth * 16).toInt()
        val f = (phase * speed + i * .7548777f) % 1f
        val wind = if (snow) .047f * sin(angle * 3 + i) else -.075f * f
        val point = Offset(w * ((1f + i * .618034f + wind) % 1f), h * f)
        val alpha = (.22f + .49f * depth) * min(1f, min(f * 9f, (1f - f) * 2f))
        if (snow) {
            drawCircle(Color.White.copy(alpha = alpha), (.65f + depth * 1.5f).dp.toPx(), point)
        } else {
            val length = min(h * .14f, (6 + 12 * depth).dp.toPx())
            val tail = point + Offset(length * .075f * w / h, -length)
            val light = Color(0xffe0f5ff)
            drawLine(light.copy(alpha = alpha * .36f), tail, point, (.45f + .55f * depth).dp.toPx())
            drawLine(light.copy(alpha = alpha), point + (tail - point) * .35f, point, (.5f + .6f * depth).dp.toPx(), StrokeCap.Round)
        }
    }
}

@Composable
private fun WeatherDrawing(data: Conditions, active: Boolean, modifier: Modifier) {
    val phase = if (active) rememberInfiniteTransition(label = "weather").animateFloat(
        0f, 1f, infiniteRepeatable(tween(4200, easing = LinearEasing)), label = "wind"
    ) else remember { mutableFloatStateOf(0f) }
    val label = skyName(data)
    Canvas(modifier.semantics { contentDescription = label }) {
        val t = phase.value
        val a = t * 2f * PI.toFloat()
        val unit = size.minDimension / 32f
        scale(unit, pivot = Offset.Zero) {
            val sky = data.sky
            if (sky == Sky.SUN || sky == Sky.CLOUD) {
                val c = if (sky == Sky.SUN) Offset(16f,16f) else Offset(21f,11f)
                if (data.day) {
                    drawCircle(Color(0x33ffdb61), 10f + sin(a), c)
                    drawCircle(Color(0xffffd261), 7f, c)
                    repeat(8) { i ->
                        val angle = a / 8 + i * PI.toFloat() / 4
                        val v = Offset(cos(angle),sin(angle))
                        drawLine(Color(0xffffe8a1), c + v * 10f, c + v * 12.5f, 1.6f, StrokeCap.Round)
                    }
                } else {
                    val moon = Path().apply {
                        moveTo(0f,-10f)
                        cubicTo(-14f,-8f,-11f,14f,5f,9f)
                        lineTo(10f,5f)
                        cubicTo(0f,7f,-5f,-4f,0f,-10f)
                        close()
                    }
                    translate(c.x,c.y) { drawPath(moon,Color(0xffffedb9)) }
                    drawCircle(Color.White,1.4f+sin(a)*.4f,c+Offset(7f,-6f))
                }
            }
            if (sky != Sky.SUN) {
                val y = if (sky == Sky.CLOUD) 20f else 13f
                translate(sin(a)*1.7f, y) {
                    drawCircle(Color(0xfff5faff), 7f, Offset(15f,-1f))
                    drawCircle(Color(0xffe7f2ff), 5f, Offset(8f,2f))
                    drawCircle(Color(0xffdbeaff), 5.5f, Offset(23f,1.5f))
                    drawRoundRect(Color(0xffe7f2ff),Offset(7f,1f),androidx.compose.ui.geometry.Size(16f,6f),androidx.compose.ui.geometry.CornerRadius(3f))
                }
            }
            when (sky) {
                Sky.RAIN, Sky.SNOW, Sky.STORM -> repeat(5) { i ->
                    val f = (t * (if (sky == Sky.SNOW) 3 else 7) + i*.41f) % 1f
                    val point = Offset(8f + i*4.6f - f*3f,20f + f*9f)
                    val alpha = sin(f * PI.toFloat()).coerceIn(0f,1f)
                    if (sky == Sky.SNOW) drawCircle(Color.White.copy(alpha = alpha),1.45f,point)
                    else drawLine(Color(0xff89e8ff).copy(alpha = alpha),point,point+Offset(-1.2f,3f),1.65f,StrokeCap.Round)
                }
                Sky.FOG -> repeat(3) { i ->
                    val p = Offset(5f+sin(a+i)*3f,22f+i*3.4f)
                    drawLine(Color(0xbbe7f7ff),p,p+Offset(21f,0f),1.8f,StrokeCap.Round)
                }
                else -> Unit
            }
            if (sky == Sky.STORM) {
                val bolt = Path().apply {
                    moveTo(16f,16f)
                    lineTo(11f,24f)
                    lineTo(16f,24f)
                    lineTo(14f,31f)
                    lineTo(23f,21f)
                    lineTo(18f,21f)
                    lineTo(21f,16f)
                    close()
                }
                drawPath(bolt, Color(0xffffd653), alpha = .85f + .14f*sin(a*3))
            }
        }
    }
}
