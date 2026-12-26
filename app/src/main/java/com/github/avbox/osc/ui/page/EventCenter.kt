package com.github.avbox.osc.ui.page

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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.avbox.osc.R
import kotlinx.coroutines.delay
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
                Text(stringResource(R.string.event_fx), Modifier.weight(1f))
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
    val kind = model.live.firstOrNull { it.effect in listOf("snow", "fireworks", "petals", "redpacket", "meteor", "lantern", "bubbles", "fireflies", "paws") }?.effect ?: return
    val phase = rememberInfiniteTransition(label = "holiday").animateFloat(0f, 1f,
        infiniteRepeatable(tween(36000, easing = LinearEasing)), label = "cycle")
    val crystal = remember {
        Path().apply {
            repeat(6) { arm ->
                val a = arm * PI.toFloat() / 3
                val axis = Offset(cos(a), sin(a))
                val side = Offset(-axis.y, axis.x)
                fun segment(start: Offset, end: Offset) {
                    moveTo(start.x, start.y)
                    lineTo(end.x, end.y)
                }
                segment(Offset.Zero, axis * 10f)
                for (sign in listOf(-1f, 1f)) {
                    segment(axis * 6f, axis * 8.4f + side * (sign * 2.5f))
                    segment(axis * 4f, axis * 5.6f + side * (sign * 2.1f))
                    segment(axis * 3f, axis * 2.25f + side * (sign * 1.299f))
                }
            }
        }
    }
    val petal = remember {
        Path().apply {
            moveTo(0f, 10f)
            cubicTo(-12f, 0f, -7f, -13f, 0f, -6f)
            cubicTo(7f, -13f, 12f, 0f, 0f, 10f)
            close()
        }
    }
    val stroke = remember { Stroke(1.25f, cap = StrokeCap.Round) }
    Canvas(Modifier.fillMaxSize()) {
        val t = phase.value
        if (kind == "meteor") {
            repeat(6) { i ->
                val u = (t * 9 + i * .618f) % 1f
                if (u < .4f) {
                    val v = u / .4f
                    val end = Offset(size.width * ((i * .37f) % .8f + .26f) - size.minDimension * v * .52f,
                        size.height * (.035f + .09f * (i % 3) + v * .26f))
                    val tail = end + Offset(78.dp.toPx(), -44.dp.toPx())
                    val light = Color(0xffb3ebff).copy(alpha = sin(v * 3.14159f))
                    drawLine(Brush.linearGradient(listOf(Color.Transparent, light), tail, end), tail, end, 1.6.dp.toPx())
                    drawCircle(light, 2.dp.toPx(), end)
                }
            }
            return@Canvas
        }
        if (kind in listOf("lantern", "bubbles", "fireflies", "paws")) {
            repeat(if (kind == "fireflies") 26 else 12) { i ->
                val u = (t * (2 + i % 3) + i * .618f) % 1f
                val wave = u * 12.566f + i
                val x = size.width * ((i * .38197f + .06f) % 1f) + sin(wave) * 16.dp.toPx()
                val y = size.height * (.58f - u * .58f)
                val opacity = sin(u * 3.14159f) * .84f
                val s = (.58f + i % 4 * .14f).dp.toPx()
                withTransform({
                    translate(x, y)
                    rotate(sin(wave) * 14, Offset.Zero)
                    scale(s, s, Offset.Zero)
                }) {
                    when (kind) {
                        "lantern" -> {
                            val gold = Color(0xffffce66).copy(alpha = opacity)
                            drawLine(gold, Offset(0f,7f), Offset(0f,16f), 1.8f)
                            drawOval(Color(0xffff4334).copy(alpha = opacity), Offset(-10f,-9f), Size(20f,18f))
                            drawOval(gold, Offset(-5f,-9f), Size(10f,18f), style = stroke)
                            for (h in listOf(-9f,9f)) drawLine(gold, Offset(-4f,h), Offset(4f,h), 2f)
                        }
                        "bubbles" -> {
                            drawCircle(Color(0x36a7eaff), 10f, Offset.Zero, opacity)
                            drawCircle(Color(0xffabecff), 10f, Offset.Zero, opacity, style = stroke)
                            drawArc(Color.White, 204f, 50f, false, Offset(-7f,-7f), Size(14f,14f), opacity, Stroke(2f))
                            drawArc(Color(0xffffacd9), 32f, 64f, false, Offset(-9f,-9f), Size(18f,18f), opacity, stroke)
                        }
                        "fireflies" -> {
                            val glow = opacity * (.55f + .44f * sin(wave * 3))
                            drawCircle(Brush.radialGradient(listOf(Color(0xffffea78),Color.Transparent), Offset.Zero, 12f), 12f, Offset.Zero, glow)
                            drawCircle(Color(0xfffffcd4), 2f, Offset.Zero, glow)
                        }
                        else -> {
                            val paw = Color(0xffffc0cb).copy(alpha = opacity)
                            drawOval(paw, Offset(-6f,0f), Size(12f,9f))
                            repeat(4) { j -> drawCircle(paw, 2f, Offset(j * 5f - 7.5f, if (j in 1..2) -5f else -2f)) }
                        }
                    }
                }
            }
            return@Canvas
        }

        if (kind == "fireworks") {
            repeat(3) { b ->
                val age = (t * 7 + b / 3f) % 1f
                val origin = Offset(size.width * (.19f + b * .31f), size.height * (if (b == 1) .17f else .29f))
                val tint = when (b) { 0 -> Color(0xffffcc72); 1 -> Color(0xff99eaff); else -> Color(0xffff99bc) }
                val radius = min(92.dp.toPx(), size.minDimension * .21f)
                if (age < .22f) {
                    val head = origin + Offset(0f, radius * (1 - age / .22f))
                    drawLine(tint, head, head + Offset(0f, radius * .13f), 1.dp.toPx())
                    drawCircle(Color.White, 1.4.dp.toPx(), head)
                } else {
                    val u = (age - .22f) / .78f
                    repeat(26) { j ->
                        val angle = j * .241661f + b
                        val ray = Offset(cos(angle), sin(angle)) * (radius * (.6f + j % 4 * .13f))
                        fun point(v: Float) = origin + ray * (v * (2 - v)) + Offset(0f, radius * .53f * v * v)
                        val end = point(u)
                        drawLine(tint.copy(alpha = .7f * (1-u)), point(max(0f, u-.09f)), end, 1.dp.toPx(), StrokeCap.Round)
                        drawCircle(Color.White.copy(alpha = 1-u), 1.1.dp.toPx(), end)
                    }
                }
            }
            return@Canvas
        }
        val count = when (kind) { "snow" -> 34; "petals" -> 22; else -> 11 }
        repeat(count) { i ->
            val depth = (i * .7236f) % 1f
            val f = (t * (2 + (depth * 3).toInt()) + i * .618f) % 1f
            val wave = f * 6.283f + i
            val x = size.width * ((i * .387f + .05f) % 1f) + (sin(wave) * 17 + sin(wave * 2.3f) * 6).dp.toPx()
            val y = size.height * .68f * f - 18.dp.toPx()
            val alpha = (.36f + depth * .55f) * ((1-f) * 3f).coerceIn(0f, 1f)
            val s = (.45f + depth * .62f).dp.toPx()
            withTransform({
                translate(x, y)
                rotate(if (kind == "redpacket") 24 * sin(wave) else i * 37f + f * (if (i % 2 == 0) 155f else -110f), Offset.Zero)
                scale(if (kind == "petals") s * (.2f + .8f * abs(cos(wave * 2))) else s, s, Offset.Zero)
            }) {
                when (kind) {
                    "snow" -> drawPath(crystal, Color(0xffecfaff), alpha, style = stroke)
                    "petals" -> {
                        drawPath(petal, if (i % 2 == 0) Color(0xffffafc7) else Color(0xffffdfe8), alpha)
                        drawLine(Color.White.copy(alpha = alpha * .65f), Offset(0f, 8f), Offset(0f, -2f), .9f)
                    }
                    else -> {
                        val gold = Color(0xffffd47c).copy(alpha = alpha)
                        drawRoundRect(Color(0xffed3649).copy(alpha = alpha), Offset(-7f,-10f), Size(14f,20f), CornerRadius(2f))
                        drawLine(gold, Offset(-7f,-6f), Offset(0f,-2f), 1f)
                        drawLine(gold, Offset(7f,-6f), Offset(0f,-2f), 1f)
                        drawCircle(gold, 2.4f, Offset(0f,-2f))
                    }
                }
            }
        }
    }
}
