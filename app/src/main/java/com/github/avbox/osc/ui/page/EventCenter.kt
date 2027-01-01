package com.github.avbox.osc.ui.page

import android.app.ActivityManager
import androidx.compose.ui.MotionDurationScale
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.github.avbox.osc.ui.HomeCanvas
import com.github.avbox.osc.ui.components.HomeBackdrop
import kotlinx.coroutines.launch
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
    CompositionLocalProvider(LocalEvents provides model) {
        content()
        if (model.centerOpen) BulletinSettings(model)
    }
}

@Composable
internal fun BulletinStrip(capsuleWidth: androidx.compose.ui.unit.Dp = 172.dp) {
    val model = LocalEvents.current ?: return
    val items = model.visible
    if (items.isEmpty()) return
    var index by remember(items) { mutableIntStateOf(0) }
    var active by remember(items) { mutableIntStateOf(0) }
    val current = items[active]
    var detail by remember { mutableStateOf<Bulletin?>(null) }
    val lightInk = LocalContentColor.current.luminance() > .5f
    val ink = if (lightInk) Color(0xFFF9F7F3) else LocalContentColor.current
    val shade = if (lightInk) Color.Black.copy(alpha = .78f) else Color.White.copy(alpha = .55f)
    val fade = 12.dp
    val density = androidx.compose.ui.platform.LocalDensity.current
    val pan = remember(items) { Animatable(0f) }
    Row(
        Modifier.widthIn(max = 212.dp).heightIn(min = 34.dp)
            .clickable(interactionSource = null, indication = null) { detail = current },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_bulletin), null, Modifier.size(16.dp).drawWithContent {
            drawContent()
            // Share the marquee clock so the wave also stops when the banner is paused.
            val pulse = (1f - cos(2f * PI.toFloat() * pan.value / 74.dp.toPx())) * .5f
            val radius = (4f + pulse * .65f).dp.toPx()
            drawArc(ink, -39f, 78f, false,
                topLeft = Offset(size.width - 3.dp.toPx(), center.y - radius),
                size = Size(radius * 2, radius * 2), alpha = .25f + pulse * .65f,
                style = Stroke(1.1.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
        }, tint = ink)
        val style = LocalTextStyle.current.copy(
            color = ink, fontSize = 13.sp, lineHeight = 19.sp,
            letterSpacing = .35.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
            shadow = androidx.compose.ui.graphics.Shadow(shade, Offset(0f, .7f * density.density), 2.2f * density.density)
        )
        val measurer = androidx.compose.ui.text.rememberTextMeasurer()
        val layouts = remember(items, measurer, style) {
            items.map { measurer.measure(androidx.compose.ui.text.AnnotatedString(
                it.title.lines().joinToString(" ") { part -> part.trim() }
            ), style = style, softWrap = false) }
        }
        val height = with(density) { layouts.maxOf { it.size.height }.toDp() + 4.dp }
        var windowWidth by remember { mutableIntStateOf(0) }
        var running by remember { mutableStateOf(false) }
        LifecycleResumeEffect(Unit) {
            running = true
            onPauseOrDispose { running = false }
        }
        val steps = remember(layouts, windowWidth, density) {
            layouts.map { max(windowWidth.toFloat(), it.size.width + 36f * density.density) }
        }
        LaunchedEffect(steps, detail, running, model.centerOpen) {
            if (!running || detail != null || windowWidth == 0 || model.centerOpen) return@LaunchedEffect
            val motion = coroutineContext[MotionDurationScale]?.scaleFactor != 0f
            while (true) {
                if (motion) {
                    // Keep even a single short headline moving, with the next copy entering at the right edge.
                    val distance = steps[index]
                    val duration = ((distance - pan.value) * 1000f / (24.65f * density.density)).roundToInt()
                    pan.animateTo(distance, tween(duration.coerceAtLeast(1), easing = LinearEasing)) {
                        if (value >= layouts[index].size.width + with(density) { fade.toPx() }) active = (index + 1) % items.size
                    }
                } else {
                    pan.snapTo(0f)
                    delay(items[index].seconds * 1000L)
                }
                index = (index + 1) % items.size
                active = index
                pan.snapTo(0f)
            }
        }
        Canvas(Modifier.weight(1f, fill = false).padding(horizontal = 4.dp)
            .width((capsuleWidth - 24.dp).coerceIn(86.dp, 188.dp)).height(height)
            .onSizeChanged { windowWidth = it.width }
            .semantics { contentDescription = current.title }
            .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }) {
            val edge = min(fade.toPx(), size.width * .22f)
            fun drawHeadline(n: Int, x: Float) {
                val layout = layouts[n]
                drawText(layout, topLeft = Offset(x, (size.height - layout.size.height) / 2f))
            }
            val x = edge - pan.value
            drawHeadline(index, x)
            if (x + steps[index] < size.width) drawHeadline((index + 1) % items.size, x + steps[index])
            val mask = androidx.compose.ui.graphics.BlendMode.DstIn
            drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.White), 0f, edge),
                size = Size(edge, size.height), blendMode = mask)
            drawRect(Brush.horizontalGradient(listOf(Color.White, Color.Transparent), size.width - edge, size.width),
                topLeft = Offset(size.width - edge, 0f), size = Size(edge, size.height), blendMode = mask)
        }
    }
    detail?.let { item -> BulletinDialog(item) { model.read(item); detail = null } }
}

@Composable
internal fun BulletinDialog(item: Bulletin, close: () -> Unit) {
    val model = LocalEvents.current ?: return
    val tone = remember(item) {
        val seed = HomeBackdrop.seedOf(HomeCanvas.poster) ?: HomeCanvas.surface.toArgb()
        Color(HomeBackdrop.categoryColor(seed, true))
    }
    val accent = Color(0xFFFFD599)
    val entrance = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var leaving by remember { mutableStateOf(false) }
    fun finish(action: () -> Unit = {}) {
        if (leaving) return
        leaving = true
        scope.launch {
            entrance.animateTo(0f, tween(165))
            close()
            action()
        }
    }
    Dialog(onDismissRequest = { finish() }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = androidx.compose.ui.platform.LocalView.current
        LaunchedEffect(view) {
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                val window = (view.parent as? DialogWindowProvider)?.window
                if (window != null && window.windowManager.isCrossWindowBlurEnabled) {
                    window.addFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                    window.attributes = window.attributes.apply { blurBehindRadius = 22 }
                }
            }
            entrance.animateTo(1f, spring(dampingRatio = .82f, stiffness = 440f))
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.fillMaxSize().clickable(interactionSource = null, indication = null) { finish() })
            Column(
                Modifier.widthIn(max = 560.dp).fillMaxWidth().statusBarsPadding()
                    .graphicsLayer { translationY = (1f - entrance.value) * size.height }
                    .background(Brush.verticalGradient(listOf(tone.copy(alpha = .96f), androidx.compose.ui.graphics.lerp(tone, Color.Black, .55f))), RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .navigationBarsPadding().verticalScroll(rememberScrollState()).padding(22.dp, 16.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    coil3.compose.AsyncImage(R.drawable.cat_announcer, null, imageLoader = IconFeed.images(LocalContext.current), modifier = Modifier.size(48.dp))
                    Text(stringResource(R.string.event_heading), Modifier.padding(start = 8.dp), color = accent, style = MaterialTheme.typography.labelMedium)
                }
                Text(item.title, Modifier.padding(top = 10.dp), color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                item.image?.let {
                    coil3.compose.AsyncImage(it, null, imageLoader = IconFeed.images(LocalContext.current),
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(max = 240.dp))
                }
                if (item.body.isNotBlank()) Text(item.body, Modifier.padding(top = 10.dp), color = Color.White.copy(alpha = .82f), fontSize = 15.sp, lineHeight = 24.sp)
                Row(Modifier.fillMaxWidth().padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button({ finish { model.dismiss(item) } }, Modifier.weight(1f).heightIn(min = 46.dp),
                        colors = ButtonDefaults.buttonColors(Color.White.copy(alpha = .11f), Color.White),
                        contentPadding = PaddingValues(8.dp)) { Text(stringResource(R.string.event_mute)) }
                    Button({ finish() }, Modifier.weight(1f).heightIn(min = 46.dp),
                        colors = ButtonDefaults.buttonColors(Color.White, Color(0xFF191A1C)),
                        contentPadding = PaddingValues(8.dp)) { Text(stringResource(R.string.event_ok)) }
                }
                TextButton({ finish { model.showCenter(true) } }, Modifier.align(Alignment.CenterHorizontally)) {
                    Text(androidx.compose.ui.text.buildAnnotatedString {
                        append(stringResource(R.string.event_switch_hint))
                        pushStyle(androidx.compose.ui.text.SpanStyle(color = accent, fontWeight = FontWeight.Medium))
                        append("  " + stringResource(R.string.tab_mine) + "  ›  " + stringResource(R.string.event_center))
                        pop()
                    }, color = Color.White.copy(alpha = .74f), fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
internal fun EventCenter() {
    val model = LocalEvents.current ?: return
    TextButton({ model.showCenter(true) }) { Text(stringResource(R.string.event_center)) }
}

@Composable
private fun BulletinSettings(model: EventViewModel) {
    var selected by remember { mutableStateOf<Bulletin?>(null) }
    val title = stringResource(R.string.event_center)
    selected?.let { item -> BulletinDialog(item) { model.read(item); selected = null }; return }
    AlertDialog(onDismissRequest = { model.showCenter(false) }, title = { Text(title) }, text = {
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
    }, confirmButton = { TextButton({ model.showCenter(false) }) { Text(stringResource(R.string.common_done)) } },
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
    val limited = remember(context) {
        val memory = context.getSystemService(ActivityManager::class.java)
        memory == null || compactHoliday(memory.isLowRamDevice, memory.memoryClass, Runtime.getRuntime().availableProcessors())
    }
    val compact = limited || androidx.compose.runtime.produceState(
        com.github.avbox.osc.util.PlaybackPressure.constrained(), context
    ) {
        while (true) {
            kotlinx.coroutines.delay(3000L)
            value = com.github.avbox.osc.util.PlaybackPressure.constrained()
        }
    }.value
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
