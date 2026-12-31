package com.github.avbox.osc.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.asImage
import coil3.toBitmap
import com.github.avbox.osc.sync.LanArt
import com.github.avbox.osc.api.TmdbPoster
import com.github.avbox.osc.bean.*
import com.github.avbox.osc.ui.page.jumpToSourcePicker
import com.github.avbox.osc.util.TmdbImages
import kotlinx.coroutines.*

private val actorSurface = Color(0xFF332F2D)

@Composable
internal fun ActorTimeline(member: TmdbCastMember, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var retry by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var person by remember(member) { mutableStateOf<TmdbPerson?>(null) }
    LaunchedEffect(member, retry) {
        loading = true
        try {
            person = withContext(Dispatchers.IO) {
                val id = member.id.takeIf { it > 0 } ?: TmdbPoster.personId(member.name)
                id?.let { TmdbPoster.resolvePerson(it) }
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { person = null }
        finally { loading = false }
    }
    val works = person?.works.orEmpty()
    val posters = remember(works) { works.map { it.poster }.filter { it.isNotBlank() }.distinct().take(12) }
    var expanded by remember { mutableStateOf(false) }
    var filters by remember { mutableStateOf(false) }
    var type by remember { mutableStateOf("全部") }
    var role by remember { mutableStateOf("全部") }
    val timeline = remember(works, type, role) {
        works.filter { (type == "全部" || type == it.type) && (role == "全部" || role == it.department) }
            .distinctBy { it.type to it.id }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = actorSurface, contentColor = Color.White) {
            Box(Modifier.fillMaxSize()) {
                LazyColumn(Modifier.fillMaxSize().navigationBarsPadding(), contentPadding = PaddingValues(bottom = 32.dp)) {
                    item {
                        Box(Modifier.fillMaxWidth().height(336.dp)) {
                            if (posters.isNotEmpty()) CreditWall(posters)
                            val path = person?.profilePath?.ifBlank { member.profilePath } ?: member.profilePath
                            Box(Modifier.align(Alignment.BottomCenter).size(96.dp).clip(CircleShape).background(Color.DarkGray), contentAlignment = Alignment.Center) {
                                Text(member.name.take(1), style = MaterialTheme.typography.headlineMedium)
                                if (path.isNotBlank()) AsyncImage(TmdbImages.profileUrl(path), member.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            }
                        }
                        Column(Modifier.fillMaxWidth().padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(person?.name?.ifBlank { member.name } ?: member.name, style = MaterialTheme.typography.headlineMedium)
                            if (loading) CircularProgressIndicator(Modifier.size(24.dp), color = Color.White)
                            else if (works.isNotEmpty()) Text("${timeline.size} 部作品", style = MaterialTheme.typography.titleMedium)
                            Text(listOfNotNull("演员", person?.birthday, person?.placeOfBirth).filter { it.isNotBlank() }.joinToString(" · "), color = Color.LightGray)
                            val bio = person?.biography.orEmpty()
                            if (bio.isNotBlank()) {
                                Text(bio, Modifier.fillMaxWidth(), maxLines = if (expanded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis)
                                Text(if (expanded) "收起" else "展开简介", Modifier.align(Alignment.Start).clickable { expanded = !expanded }.padding(vertical = 6.dp), color = Color.LightGray)
                            }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("作品时间线", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                                if (works.isNotEmpty()) Text("筛选", Modifier.clip(CircleShape).background(Color.White.copy(.11f)).clickable { filters = !filters }.padding(12.dp))
                            }
                            if (filters) {
                                ActorChoices(listOf("全部", "电影", "剧集"), when(type) { "tv" -> "剧集"; "movie" -> "电影"; else -> "全部" }) {
                                    type = when(it) { "电影" -> "movie"; "剧集" -> "tv"; else -> "全部" }
                                }
                                ActorChoices(listOf("全部") + works.map { it.department }.distinct(), role) { role = it }
                            }
                            if (!loading && timeline.isEmpty()) {
                                Text("暂无匹配作品")
                                if (works.isEmpty()) {
                                    TextButton(onClick = { retry++ }) { Text("重新加载", color = Color.White) }
                                    TextButton(onClick = { context.jumpToSourcePicker(member.name) }) { Text("搜索演员作品", color = Color.White) }
                                }
                            }
                        }
                    }
                    items(timeline, key = { it.type + it.id }) { work ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp)) {
                            Column(Modifier.width(56.dp).padding(top = 10.dp)) {
                                Text(work.date.take(4).ifBlank { "待定" }, style = MaterialTheme.typography.titleMedium)
                                work.date.split("-").getOrNull(1)?.let { Text(it + "月", color = Color.LightGray) }
                            }
                            Row(Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(Color.White.copy(.09f))
                                .clickable { context.jumpToSourcePicker(work.title) }.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Box(Modifier.size(64.dp).clip(CircleShape).background(Color.DarkGray), contentAlignment = Alignment.Center) {
                                    Text(work.title.take(1))
                                    if (work.poster.isNotBlank()) AsyncImage(sharedPoster(work.poster), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(work.title, style = MaterialTheme.typography.titleMedium)
                                    Text(if (work.type == "movie") "电影" else "电视剧", color = Color.LightGray)
                                    Text(if (work.department == "演员" && work.role.isNotBlank()) "饰演 " + work.role else work.department)
                                    if (work.score > 0) Text("TMDB %.1f".format(work.score), color = Color(0xFF93E2C9))
                                }
                            }
                        }
                    }
                }
                Text("‹", Modifier.statusBarsPadding().padding(14.dp).clip(CircleShape).background(Color.Black.copy(.48f)).clickable { onDismiss() }.padding(horizontal = 18.dp, vertical = 4.dp), style = MaterialTheme.typography.headlineLarge)
            }
        }
    }
}

@Composable
private fun ActorChoices(options: List<String>, selected: String, choose: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { value ->
            Text(value, Modifier.clip(CircleShape).background(if (value == selected) Color.White else Color.White.copy(.12f))
                .clickable { choose(value) }.padding(horizontal = 14.dp, vertical = 10.dp), color = if (value == selected) Color.Black else Color.White)
        }
    }
}

@Composable
private fun sharedPoster(path: String): Any {
    val url = TmdbImages.imageUrl(path, false)
    if (!com.github.avbox.osc.sync.LanAuto.linked()) return url
    val context = androidx.compose.ui.platform.LocalContext.current
    return androidx.compose.runtime.remember(context, url) {
        ImageRequest.Builder(context).data(url).allowHardware(false).apply {
            LanArt.preview(path)?.let { placeholder(it.asImage()) }
            listener(onSuccess = { _, result -> LanArt.offer(path, result.image.toBitmap()) })
        }.build()
    }
}

@Composable
private fun CreditWall(paths: List<String>) {
    val motion = rememberInfiniteTransition(label = "演员海报墙")
    val offset by motion.animateFloat(0f, 1f, infiniteRepeatable(tween(23000, easing = LinearEasing), RepeatMode.Reverse), label = "海报移动")
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
        val columns = (maxWidth / 110.dp).toInt().coerceIn(3, 12)
        val step = maxWidth / columns
        val rows = (500.dp / (step * 1.5f)).toInt() + 2
        Box(Modifier.fillMaxSize().graphicsLayer { rotationZ = -10f; translationY = -offset * 68.dp.toPx() }) {
            for (col in 0 until columns + 2) for (row in 0 until rows) {
                val path = paths[(col + row * columns) % paths.size]
                AsyncImage(sharedPoster(path), null,
                    Modifier.offset(step * (col - 1), step * (1.5f * row - .85f + .32f * (col % 2)))
                        .size(step, step * 1.5f).padding(5.dp).clip(RoundedCornerShape(13.dp)), contentScale = ContentScale.Crop)
            }
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(.2f), Color.Transparent, actorSurface))))
    }
}
