package com.github.avbox.osc.ui.page

import android.app.ActivityManager
import androidx.compose.ui.MotionDurationScale
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import com.kyant.capsule.ContinuousCapsule
import com.github.avbox.osc.ui.components.glassTopBarSurface
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.geometry.Size
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.avbox.osc.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlin.math.*

@Composable
internal fun EventHost(content: @Composable () -> Unit) {
    val model: EventViewModel = viewModel()
    LifecycleResumeEffect(model) {
        model.tick(force = true)
        onPauseOrDispose { }
    }
    CompositionLocalProvider(LocalEvents provides model, content = content)
}

@Composable
internal fun BulletinStrip() {
    val model = LocalEvents.current ?: return
    val items = model.visible
    if (items.isEmpty()) return
    var index by remember(items) { mutableIntStateOf(0) }
    val current = items[index]
    var detail by remember { mutableStateOf<Bulletin?>(null) }
    val glass = com.github.avbox.osc.ui.theme.LiquidGlassState.config
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
        Row(
            Modifier.widthIn(max = 272.dp)
                .glassTopBarSurface(
                    ContinuousCapsule, Color(0x55212a3a), pressEffect = false,
                    surfaceTint = Color(0xff202536).copy(alpha = (.26f * glass.containerAlphaScale).coerceIn(.12f, .46f)),
                    forceGlass = glass.navbarEnabled
                )
                .border(.65.dp, Brush.verticalGradient(listOf(Color(0x86ffffff), Color(0x22ffffff))), ContinuousCapsule),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(Modifier.weight(1f, fill = false).clickable { detail = current }.padding(start = 3.dp),
                verticalAlignment = Alignment.CenterVertically) {
                coil3.compose.AsyncImage(
                    model = R.drawable.cat_announcer,
                    imageLoader = IconFeed.images(LocalContext.current),
                    contentDescription = null,
                    modifier = Modifier.size(39.dp, 34.dp)
                )
                val style = LocalTextStyle.current.copy(
                    color = Color(0xfffffaf4), fontSize = 13.sp, lineHeight = 19.sp,
                    letterSpacing = .35.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                    shadow = androidx.compose.ui.graphics.Shadow(Color(0xa6000000), Offset(0f, 1f), 4f)
                )
                val measurer = androidx.compose.ui.text.rememberTextMeasurer()
                val layouts = remember(items, measurer, style) {
                    items.map { measurer.measure(androidx.compose.ui.text.AnnotatedString(
                        it.title.lines().joinToString(" ") { part -> part.trim() }
                    ), style = style, softWrap = false) }
                }
                val density = androidx.compose.ui.platform.LocalDensity.current
                val gap = with(density) { 22.dp.toPx() }
                val step = remember(layouts, gap) { layouts.map { it.size.width + gap } }
                val cycle = step.sum()
                var offset by remember(step) { mutableFloatStateOf(0f) }
                val viewport = with(density) { (layouts.maxOf { it.size.width } + 24.dp.toPx()).toDp() }
                val height = with(density) { layouts.maxOf { it.size.height }.toDp() + 4.dp }
                var windowWidth by remember { mutableIntStateOf(0) }
                var running by remember { mutableStateOf(false) }
                LifecycleResumeEffect(Unit) {
                    running = true
                    onPauseOrDispose { running = false }
                }
                LaunchedEffect(items, step, detail, windowWidth, running) {
                    if (!running || detail != null || windowWidth == 0) return@LaunchedEffect
                    var previous = withFrameNanos { it }
                    while (true) {
                        withFrameNanos { now ->
                            offset = (offset + (now - previous).coerceAtMost(80_000_000L) * 34f * density.density / 1e9f) % cycle
                            previous = now
                            var center = (offset + windowWidth / 2f) % cycle
                            for (n in step.indices) {
                                if (center < step[n]) {
                                    if (index != n) index = n
                                    break
                                }
                                center -= step[n]
                            }
                        }
                    }
                }
                Canvas(Modifier.weight(1f, fill = false).padding(horizontal = 4.dp)
                    .width(if (items.size == 1) viewport else 200.dp).height(height)
                    .onSizeChanged { windowWidth = it.width }
                    .semantics { contentDescription = current.title }
                    .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }) {
                    var x = -offset
                    while (x < size.width) {
                        layouts.forEachIndexed { n, layout ->
                            if (x + layout.size.width > 0 && x < size.width) {
                                drawText(layout, topLeft = Offset(x, (size.height - layout.size.height) / 2f))
                            }
                            x += step[n]
                        }
                    }
                    val edge = min(14.dp.toPx(), size.width * .22f)
                    val clear = Color.Transparent
                    val solid = Color.White
                    drawRect(Brush.horizontalGradient(listOf(clear, solid), 0f, edge),
                        size = Size(edge, size.height), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
                    drawRect(Brush.horizontalGradient(listOf(solid, clear), size.width - edge, size.width),
                        topLeft = Offset(size.width - edge, 0f), size = Size(edge, size.height),
                        blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
                }
            }
            Box(Modifier.size(33.dp).clickable(onClickLabel = stringResource(R.string.event_mute)) {
                model.options(true, model.enabled, today = true, item = current)
            }, contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(17.dp)) {
                    drawCircle(Color(0x20ffffff))
                    val r = 3.dp.toPx()
                    for (sign in listOf(-1f, 1f)) {
                        val arm = Offset(r, r * sign)
                        drawLine(Color(0xdfffffff), center - arm, center + arm, 1.25.dp.toPx(), StrokeCap.Round)
                    }
                }
            }
        }
    }

    detail?.let { item -> BulletinDialog(item) { model.read(item); detail = null } }
}

@Composable
internal fun BulletinDialog(item: Bulletin, close: () -> Unit) {
    val model = LocalEvents.current ?: return
    AlertDialog(onDismissRequest = close, title = { Text(item.icon + " " + item.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                item.image?.let {
                    coil3.compose.AsyncImage(model = it, imageLoader = IconFeed.images(LocalContext.current),
                        contentDescription = null, modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp))
                }
                Text(item.body, Modifier.padding(top = 10.dp))
            }
        }, confirmButton = { TextButton(close) { Text(stringResource(R.string.common_done)) } },
        dismissButton = { TextButton({ model.options(true, model.enabled, today = true, item = item); close() }) { Text(stringResource(R.string.event_mute)) } })
}

@Composable
internal fun EventCenter() {
    val model = LocalEvents.current ?: return
    var open by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Bulletin?>(null) }
    val title = stringResource(R.string.event_center)
    TextButton({ open = true }) { Text(title) }
    if (!open) return
    selected?.let { item -> BulletinDialog(item) { model.read(item); selected = null }; return }
    AlertDialog(onDismissRequest = { open = false }, title = { Text(title) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.event_bar), Modifier.weight(1f))
                Switch(model.display, { model.options(it, model.enabled) })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(stringResource(R.string.event_fx))
                    Text(stringResource(R.string.event_fx_hint), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(model.enabled, { model.options(model.banner, it, keepMute = true) })
            }
            if (model.failed) Text(stringResource(R.string.event_offline))
            if (model.archive.isEmpty() && !model.busy) Text(stringResource(R.string.event_empty))
            for (item in model.archive) {
                HorizontalDivider()
                Text(item.icon + " " + item.title, Modifier.fillMaxWidth().clickable { selected = item }.padding(vertical = 16.dp))
            }
        }
    }, confirmButton = { TextButton({ open = false }) { Text(stringResource(R.string.common_done)) } },
        dismissButton = { TextButton({ model.tick(true) }, enabled = !model.busy) { Text(stringResource(R.string.event_refresh)) } })
}

@Composable
internal fun HolidayLayer() {
    val model = LocalEvents.current ?: return
    var active by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        active = true
        onPauseOrDispose { active = false }
    }
    LaunchedEffect(active, model) {
        while (active) {
            model.tick()
            delay(30_000L)
        }
    }
    if (!active || !model.enabled) return
    val kind = model.live.holidayEffect() ?: return
    val period = if (kind == "fireworks") HolidayFireworks.PERIOD_SECONDS else HolidayMotion.PERIOD_SECONDS
    val context = LocalContext.current
    val compact = remember(context) {
        val memory = context.getSystemService(ActivityManager::class.java)
        memory == null || compactHoliday(memory.isLowRamDevice, memory.memoryClass, Runtime.getRuntime().availableProcessors())
    }
    val phase = if (compact) compactHolidayPhase(period) else {
        rememberInfiniteTransition(label = "holiday").animateFloat(0f, period.toFloat(),
            infiniteRepeatable(tween(period * 1000, easing = LinearEasing)), label = "cycle")
    }
    val scene = remember(kind, compact) { HolidayScene(kind, compact = compact) }
    Canvas(Modifier.fillMaxSize().graphicsLayer()) {
        scene.draw(this, phase.value)
    }
}

internal fun compactHoliday(lowRam: Boolean, heapMb: Int, cores: Int): Boolean =
    lowRam || heapMb <= 128 || (heapMb <= 256 && cores <= 4)

@Composable
private fun compactHolidayPhase(period: Int): State<Float> {
    val phase = remember(period) { mutableFloatStateOf(0f) }
    LaunchedEffect(period) {
        val duration = coroutineContext[MotionDurationScale]
        var previous = withFrameMillis { it }
        while (true) {
            val scale = duration?.scaleFactor ?: 1f
            if (scale <= 0f) {
                snapshotFlow { duration?.scaleFactor ?: 1f }.first { it > 0f }
                previous = withFrameMillis { it }
            } else {
                delay(32L)
                val now = withFrameMillis { it }
                phase.floatValue = (phase.floatValue + (now - previous) / (1000f * scale)) % period
                previous = now
            }
        }
    }
    return phase
}
