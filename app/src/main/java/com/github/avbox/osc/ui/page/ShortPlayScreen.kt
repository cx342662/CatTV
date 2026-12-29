// 原始路径: app/src/main/java/com/github/avbox/osc/ui/ShortPlayActivity.kt

package com.github.avbox.osc.ui.page

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.content.pm.ActivityInfo
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.util.DramaCoverCache
import com.github.avbox.osc.util.ShortPlayFrameStore
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random
import androidx.media3.ui.PlayerView
import androidx.compose.material3.TextButton
private const val SWIPE_WARM_RATIO = 0.03f
internal data class ShortPlayCategoryItem(
    val tid: String,
    val name: String,
    /** 第一个分类直接用进页面时带过来的推荐队列，不用再请求一次。 */
    val fromQueue: Boolean = false,
)
private const val SWIPE_COMMIT_RATIO = 0.10f

/** 快速一拨（px/s）：位移不够比例也认，避免短促上滑白滑。 */
private const val SWIPE_FLING_VELOCITY = 900f

/** 快速判定时最低位移（屏高比例）：完全没动的抖动不能被当成换部。 */
private const val SWIPE_FLING_MIN_RATIO = 0.035f
private const val EPISODE_SHEET_CLOSE_TIMEOUT_MS = 480L
internal data class ShortPlayUiState(
    val title: String = "",
    val episode: Int = 0,
    val episodeCount: Int = 0,
    val desc: String = "",
    val playing: Boolean = false,
    val buffering: Boolean = true,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val collected: Boolean = false,
    val ready: Boolean = false,
    /**
     * 首次起播的顶帧封面：本页还没出过画面时铺在播放器上，盖住全新 black surface，
     * 首帧一到就撤。只在「从没出过画面」时用，换部仍走留上一帧那套，不会闪。
     */
    val coverUrl: String = "",
    /**
     * 换部 / 首次起播：新一部的画面还没出来。
     *
     * 只用来把状态轮询加密（90ms 一探，出画面就回 180ms），界面上不再据此铺任何遮挡——
     * 留着的上一帧由首帧直接顶掉，盖封面 / 压黑都会闪。
     */
    val frameBlank: Boolean = false,
    /**
     * 换部瞬间贴在播放器上的「目标部真实首帧」本地路径。
     *
     * 换部时内核保留上一部最后一帧（避免黑屏），但从首部切走时那一帧和后面的内容差得远，
     * 用户看到的就是「先闪一下上一部的画面」。这里在换部那一刻把目标部自己的首帧铺上去：
     * 它与落位后播出的第一帧是同一张，等于画面直接接上，不再经过上一部。
     * 没抓到首帧就是空串，仍走留上一帧那套（铺海报会闪，不如不留）。
     */
    val switchFramePath: String = "",
    /** 换部静音期：这段时间不画页面自己的加载条，避免刚滑过来就闪一下。 */
    val quiet: Boolean = false,
    /** 起播失败的原因（解析失败、没有播放地址等）。空串表示正常，不空就出重试面板。 */
    val error: String = "",
)

@Composable
internal fun ShortPlayEpisodeSheet(
    titles: List<String>,
    current: Int,
    vodName: String,
    cover: String,
    desc: String,
    collected: Boolean,
    onToggleCollect: () -> Unit,
    closeRequest: Int,
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val pageSize = 30
    val pageCount = ((titles.size - 1) / pageSize + 1).coerceAtLeast(1)
    var tab by remember { mutableIntStateOf(1) }
    // 默认翻到当前集所在的那一段，别让人一进来还得自己找
    var page by remember { mutableIntStateOf((current.coerceAtLeast(0)) / pageSize) }
    // 横屏（全屏观看那一层）里，面板改成从右侧滑出的一整列；
    // 竖屏仍然是底部这块。两种形态共用同一份内容，只是容器不同
    val wide = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    // 向上展出：整块从屏幕下沿滑进来，遮罩同步淡入（横屏是从右边滑进来）
    val slide = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    // 收起动画只跑一次：点空白、点叉、选集、返回键走的都是同一条下滑通道
    var closing by remember { mutableStateOf(false) }
    fun requestClose() {
        if (closing) return
        closing = true
        scope.launch {
            // finally 兜底：收起动画可能被入场动画、跟手回弹或重组打断（Animatable 互相抢占），
            // 一旦被打断就再也走不到 onDismiss，面板会以「透明遮罩」的形态永久留在最上层，
            // 把后面的每一次点击都吃掉——全屏选完集后「点屏幕没反应」就是这么来的。
            try {
                slide.animateTo(1f, animationSpec = tween(220, easing = FastOutSlowInEasing))
            } finally {
                onDismiss()
            }
        }
    }
    LaunchedEffect(Unit) {
        slide.animateTo(0f, animationSpec = tween(280, easing = FastOutSlowInEasing))
    }
    // 收起动画的硬超时。
    //
    // animateTo 靠 Compose 的帧时钟推进，转屏、重挂、页面退到后台都可能把它冻住，
    // 协程一挂住，上面的 finally 就永远等不到。这层是全屏遮罩，只要它留在最上层，
    // 之后每一次点击都会被它吃掉——「横屏选完集点屏幕没反应、返回键也退不出全屏」
    // 就是这么来的。所以 closing 超过这个时长还没摘掉，就直接收。
    LaunchedEffect(closing) {
        if (!closing) return@LaunchedEffect
        delay(EPISODE_SHEET_CLOSE_TIMEOUT_MS)
        onDismiss()
    }
    // 返回键不直接摘面板，而是递增这个信号，由这里走同一套下滑动画。
    // 只对「打开之后新增的」信号响应：上次关闭用过的值不能一进来就把新面板又关掉
    val seenCloseReq = remember { mutableIntStateOf(closeRequest) }
    LaunchedEffect(closeRequest) {
        if (closeRequest != seenCloseReq.intValue) {
            seenCloseReq.intValue = closeRequest
            requestClose()
        }
    }
    // 跟手下滑关面板：挂在整块面板的竖向滚动上。
    // 内容滚到顶了还继续往下拉，剩下的位移就交给面板 —— 于是面板上任何位置都能下滑收起，
    // 也不会和里面的列表抢手势（列表还能滚的时候优先让列表滚）
    var sheetHeightPx by remember { mutableFloatStateOf(1f) }
    // 收起的灵敏度：拉过一成六就认这一下，或者手指一甩（够快）也直接走，不必真拖到小半屏
    val dismissRatio = 0.16f
    val dismissFlingPx = with(LocalDensity.current) { 240.dp.toPx() }
    val dismissNested = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y == 0f) return Offset.Zero
                // 面板已经被拉下来一截：无论朝哪边都先推面板，别让内容跟着滚
                if (slide.value <= 0f) return Offset.Zero
                scope.launch {
                    slide.snapTo((slide.value + available.y / sheetHeightPx).coerceIn(0f, 1f))
                }
                return Offset(0f, available.y)
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (source != NestedScrollSource.UserInput || closing) return Offset.Zero
                // 只往下跟：到顶就停，不许把面板往上顶
                if (available.y <= 0f) return Offset.Zero
                scope.launch {
                    slide.snapTo((slide.value + available.y / sheetHeightPx).coerceIn(0f, 1f))
                }
                return Offset(0f, available.y)
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (slide.value <= 0.01f) return Velocity.Zero
                // 距离够、或者往下甩得够快，都算「要收」
                if (slide.value > dismissRatio || available.y > dismissFlingPx) {
                    requestClose()
                } else {
                    slide.animateTo(0f, animationSpec = tween(160, easing = FastOutSlowInEasing))
                }
                return Velocity.Zero
            }
        }
    }
    // 底部按钮不在滚动区里，单独给一份同样的拖拽通道
    val dismissDrag = Modifier.pointerInput(Unit) {
        detectVerticalDragGestures(
            onDragEnd = {
                if (slide.value > dismissRatio) {
                    requestClose()
                } else {
                    scope.launch { slide.animateTo(0f, tween(160, easing = FastOutSlowInEasing)) }
                }
            },
            onDragCancel = {
                scope.launch { slide.animateTo(0f, tween(160, easing = FastOutSlowInEasing)) }
            },
        ) { _, dragAmount ->
            // 只往下跟：到顶就停，不许把面板往上顶
            if (dragAmount > 0f || slide.value > 0f) {
                scope.launch {
                    slide.snapTo((slide.value + dragAmount / sheetHeightPx).coerceIn(0f, 1f))
                }
            }
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { requestClose() },
            ),
    ) {
        // 遮罩单独一层：滑入时只改这一层的透明度，不去重组整棵面板
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = 1f - slide.value }
                .background(Color.Black.copy(alpha = if (wide) 0.34f else 0.5f)),
        )
        // 横屏面板宽度：屏宽的四成六，夹在 320~460dp 之间，左边始终留出画面
        val sideWidth = (maxWidth * 0.46f).coerceIn(320.dp, 460.dp)
        Column(
            modifier = if (wide) {
                Modifier
                    .align(Alignment.CenterEnd)
                    .width(sideWidth)
                    .fillMaxHeight()
                    // 从右边滑进来 / 往右滑走
                    .graphicsLayer { translationX = slide.value * size.width }
                    .clip(RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp))
                    .background(SheetBackground)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
            } else {
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .heightIn(max = maxHeight * 0.82f)
                    .graphicsLayer { translationY = slide.value * size.height }
                    .onSizeChanged { sheetHeightPx = it.height.toFloat().coerceAtLeast(1f) }
                    .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                    .background(SheetBackground)
                    // 吃掉内部点击，别点一下就关了
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .navigationBarsPadding()
            },
        ) {
            // 整块内容统一滚动：滚到顶还往下拉，就由 dismissNested 接管去收面板。
            // 横屏是右侧竖列，没有「下滑收起」这回事，只留正常滚动
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .then(if (wide) Modifier else Modifier.nestedScroll(dismissNested))
                    .verticalScroll(rememberScrollState()),
            ) {
                // 抓手：视觉还是那道小横条，按住整条也能往下拖（拖拽由外层滚动接管）。
                // 横屏面板是贴边的一列，不需要这条「可以往下拉」的暗示
                if (!wide) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp, bottom = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 38.dp, height = 4.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.26f)),
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .padding(start = 16.dp, end = 8.dp, top = 8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 52.dp, height = 70.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .border(
                                1.dp,
                                Color.White.copy(alpha = 0.10f),
                                RoundedCornerShape(10.dp),
                            ),
                    ) {
                        if (cover.isNotEmpty()) {
                            DramaCover(url = cover, modifier = Modifier.fillMaxSize())
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = vodName,
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = if (titles.isEmpty()) {
                                    ""
                                } else {
                                    stringResource(R.string.short_play_season_line, titles.size)
                                },
                                color = Color.White.copy(alpha = 0.5f),
                                fontSize = 12.sp,
                            )
                            if (titles.isNotEmpty() && current in titles.indices) {
                                Text(
                                    text = " · ",
                                    color = Color.White.copy(alpha = 0.3f),
                                    fontSize = 12.sp,
                                )
                                Text(
                                    text = stringResource(R.string.short_play_watch_line, current + 1),
                                    color = MaterialTheme.colorScheme.primary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .clickable { requestClose() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = stringResource(R.string.short_source_pick_cancel),
                            tint = Color.White.copy(alpha = 0.6f),
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }
                // 页签：选中加粗 + 主色短横，和参考图一致
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
                ) {
                    listOf(
                        R.string.short_play_tab_intro to 0,
                        R.string.short_play_episodes to 1,
                    ).forEach { (labelRes, index) ->
                        val selected = tab == index
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .clickable { tab = index }
                                .padding(end = 24.dp, top = 4.dp, bottom = 4.dp),
                        ) {
                            Text(
                                text = stringResource(labelRes),
                                color = if (selected) Color.White else Color.White.copy(alpha = 0.5f),
                                fontSize = 15.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            )
                            Spacer(Modifier.height(6.dp))
                            Box(
                                modifier = Modifier
                                    .width(21.dp)
                                    .height(3.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (selected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            Color.Transparent
                                        },
                                    ),
                            )
                        }
                    }
                }
                // 页签和内容之间一道细分隔线，面板看起来才有层次
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                        .height(0.5.dp)
                        .background(Color.White.copy(alpha = 0.08f)),
                )

                if (tab == 0) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 240.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = desc.ifEmpty { stringResource(R.string.short_play_intro_empty) },
                            color = Color.White.copy(alpha = if (desc.isEmpty()) 0.42f else 0.78f),
                            fontSize = 13.sp,
                            lineHeight = 20.sp,
                        )
                    }
                } else {
                    if (pageCount > 1) {
                        // 分页胶囊一排排不下就横向滑：右边露出半颗，提示后面还有
                        val chipState = rememberLazyListState()
                        LaunchedEffect(page) {
                            chipState.animateScrollToItem(page.coerceIn(0, pageCount - 1))
                        }
                        LazyRow(
                            state = chipState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp),
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(pageCount) { p ->
                                val selected = p == page
                                val from = p * pageSize + 1
                                val to = ((p + 1) * pageSize).coerceAtMost(titles.size)
                                // 分页改成胶囊：选中的那一颗垫一层白，点起来才有「档位」感
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(
                                            if (selected) {
                                                Color.White.copy(alpha = 0.14f)
                                            } else {
                                                Color.Transparent
                                            },
                                        )
                                        .clickable { page = p }
                                        .padding(horizontal = 12.dp, vertical = 5.dp),
                                ) {
                                    Text(
                                        text = if (to > from) "$from-$to" else "$from",
                                        color = if (selected) Color.White else Color.White.copy(alpha = 0.45f),
                                        fontSize = 13.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    )
                                }
                            }
                        }
                    }
                    // 竖屏六列；横屏格子缩一半，列数翻倍成八列。
                    // 不用会自己滚的网格，手势统一交给外层面板，下滑收起才处处生效
                    val columns = if (wide) 8 else 6
                    val cellGap = if (wide) 6.dp else 8.dp
                    val cellShape = RoundedCornerShape(if (wide) 7.dp else 10.dp)
                    val start = page * pageSize
                    val end = (start + pageSize).coerceAtMost(titles.size)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(cellGap),
                    ) {
                        (start until end).chunked(columns).forEach { rowIndexes ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(cellGap),
                            ) {
                                rowIndexes.forEach { index ->
                                    val selected = index == current
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .aspectRatio(1f)
                                            .clip(cellShape)
                                            .background(
                                                if (selected) {
                                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                                                } else {
                                                    Color.White.copy(alpha = 0.07f)
                                                },
                                            )
                                            // 正在播的那一格描一道主色边，扫一眼就能找到
                                            .then(
                                                if (selected) {
                                                    Modifier.border(
                                                        1.dp,
                                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                                                        cellShape,
                                                    )
                                                } else {
                                                    Modifier
                                                },
                                            )
                                            // 先起播、面板随后滑下去：两条线并行，不等动画播完才换集
                                            .clickable {
                                                onPick(index)
                                                requestClose()
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = (index + 1).toString(),
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                Color.White.copy(alpha = 0.9f)
                                            },
                                            fontSize = if (wide) 12.sp else 14.sp,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                        )
                                        if (selected) {
                                            // 正在播的那一集右上角点一颗播放标记，和参考图的小喇叭同位
                                            Icon(
                                                imageVector = Icons.Filled.PlayArrow,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .padding(top = 3.dp, end = 3.dp)
                                                    .size(if (wide) 10.dp else 12.dp),
                                            )
                                        }
                                    }
                                }
                                // 最后一行不满一整行时补空位，格子才不会被拉宽
                                repeat(columns - rowIndexes.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }


            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 14.dp)
                    .height(46.dp)
                    .clip(RoundedCornerShape(23.dp))
                    // 主色从左到右微微压暗，比一整块平色耐看
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                MaterialTheme.colorScheme.primary,
                                MaterialTheme.colorScheme.primary.copy(
                                    red = MaterialTheme.colorScheme.primary.red * 0.78f,
                                    green = MaterialTheme.colorScheme.primary.green * 0.78f,
                                    blue = MaterialTheme.colorScheme.primary.blue * 0.78f,
                                ),
                            ),
                        ),
                    )
                    // 按钮不在滚动区里，单独给一条下滑收起的通道（横屏侧栏没有下滑收起）
                    .then(if (wide) Modifier else dismissDrag)
                    .clickable { onToggleCollect() },
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Filled.Star,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary.copy(
                            alpha = if (collected) 1f else 0.72f,
                        ),
                        modifier = Modifier.size(17.dp),
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = stringResource(
                            if (collected) R.string.short_play_collected else R.string.short_play_collect,
                        ),
                        color = MaterialTheme.colorScheme.onPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ShortPlayScreen(
    container: PlayerView?,
    state: ShortPlayUiState,
    categories: List<ShortPlayCategoryItem>,
    category: ShortPlayCategoryItem?,
    categoryLoading: Boolean,
    onClose: () -> Unit,
    onTogglePlay: () -> Unit,
    onCategoryChange: (ShortPlayCategoryItem) -> Unit,
    onNext: () -> Unit,
    onRetry: () -> Unit,
    onPrevious: () -> Unit,
    /** 手指还没松就把那一部预热起来：详情 + 首集直链在归位前上路，松手后不用白等。 */
    onWarm: (Movie.Video?) -> Unit,
    onWatchFull: () -> Unit,
    onOpenEpisodes: () -> Unit,
    onExitFullMode: () -> Unit,
    playSpeed: Float,
    onSpeedClick: () -> Unit,
    clearScreen: Boolean,
    onToggleClear: () -> Unit,


    onOpenDetail: () -> Unit,
    fullMode: Boolean,
    picking: Boolean,
    /** 右上角菜单：打开选源面板换一个短剧数据源（不动正在播的这一集，确认后才重新起播）。 */
    onOpenSourcePanel: () -> Unit,
    onCollect: () -> Unit,


    currentVideo: Movie.Video?,
    nextVideo: Movie.Video?,
    previousVideo: Movie.Video?,
    /** 当前短剧源：滑动预览层按「源 + id」去找预抓好的真实首帧。 */
    sourceKey: String?,
    storageMissing: Boolean,
    onGrantStorage: () -> Unit,
    fullPlayer: Boolean,
    landscapeVideo: Boolean,
    /** 当前片源宽高比（宽 / 高），0 表示还没拿到：用来算画面下沿落在哪。 */
    videoAspect: Float,
    onEnterLandscape: () -> Unit,
    onSeek: (Long) -> Unit,
    onCategoryBarHeight: (Int) -> Unit,
) {
    // 短剧页的浮层（分类 / 片名 / 点我看全集 / 集数 / 进度）一律常驻，不做自动淡出
    val density = LocalDensity.current
    val tap by androidx.compose.runtime.rememberUpdatedState(onTogglePlay)
    val swipeThreshold = with(density) { 64.dp.toPx() }
    val scope = rememberCoroutineScope()

    /**
     * 跟手位移（px）。负数表示手指往上推，整页跟着上移。
     *
     * 写进 graphicsLayer 的 block 里读，重组会被跳过，只有渲染层失效，跟手不掉帧。
     */
    var shiftY by remember { mutableFloatStateOf(0f) }

    /**
     * 跟手的横向位移：左右滑换类目时整页跟着挪一点，松手回正。
     *
     * 不像上下换部那样有预览层——类目换了要重新拉列表，内容对不上，
     * 所以只给一点阻尼位移当触感反馈。
     */
    var shiftX by remember { mutableFloatStateOf(0f) }

    /**
     * 换部归位前顶住的那一层内容。
     *
     * 提交一滑动之后 currentVideo 立刻变成新的，预览层的 [nextVideo] 就顺势变成再下一部——
     * 归位前页面上露的正是预览层，内容会被换成别人的封面，看着就是闪一下。
     * 所以提交时把「顶上来的那一部」钉住，等归位完成再放开。
     */
    var settleNext by remember { mutableStateOf<Movie.Video?>(null) }
    var settlePrev by remember { mutableStateOf<Movie.Video?>(null) }

    /**
     * 换部已经开始、但这一层还压在视野里（正在往屏外推）。
     *
     * 这期间不能铺「目标部首帧」遮罩：内容在松手那一刻就换了，遮罩一上来整屏立刻变成
     * 下一部的第一张图，滑动那一下等于没有了。等归位（shiftY 回 0）再交给遮罩。
     */
    var holdSwitchMask by remember { mutableStateOf(false) }

    /**
     * 短剧长按倍速：按住屏幕临时切 3x，松手恢复本剧配置档位。
     * 只作用于当前播放器（见 PlayContainer.dockSetSpeedTemp），不写配置，
     * 所以换集 / 退出重进倍速仍跟着这部剧原本的档位走。
     */
    var speedBoosting by remember { mutableStateOf(false) }
    var speedBeforeBoost by remember { mutableFloatStateOf(1f) }
    // 类目栏底边到屏幕顶的距离（px）：长按倍速提示贴到它下面
    var categoryBarPx by remember { mutableIntStateOf(0) }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(NightBackdrop),
    ) {
        val heightPx = with(density) { maxHeight.toPx() }
        // 滑过这么多就认这一下是「换部」，否则回弹
        val commitThreshold = heightPx * SWIPE_COMMIT_RATIO
        val flingMin = heightPx * SWIPE_FLING_MIN_RATIO
        val settle = spring<Float>(dampingRatio = 0.9f, stiffness = 460f)
        val widthPx = with(density) { maxWidth.toPx() }

        fun settleBack() {
            scope.launch {
                animate(shiftY, 0f, animationSpec = settle) { value, _ -> shiftY = value }
            }
        }

        fun settleBackX() {
            scope.launch {
                animate(shiftX, 0f, animationSpec = settle) { value, _ -> shiftX = value }
            }
        }

        /** 左右滑换类目：往左看下一个，往右看上一个；到头就停在原地。 */
        fun switchCategory(step: Int) {
            if (categories.isEmpty()) return
            val now = categories.indexOfFirst { it.tid == category?.tid }
            val base = if (now >= 0) now else 0
            val next = (base + step).coerceIn(0, categories.size - 1)
            if (next == base) return
            onCategoryChange(categories[next])
        }

        // 下一部：贴在当前层正下方，手指往上推时跟上来
        val incomingNext = settleNext ?: nextVideo
        if (incomingNext != null) {
            NextDramaLayer(
                video = incomingNext,
                label = stringResource(
                    if (fullMode) R.string.short_play_swipe_next_episode else R.string.short_play_swipe_next,
                ),
                sourceKey = sourceKey,
                shiftProvider = { shiftY },
                heightPx = heightPx,
                modifier = Modifier.graphicsLayer { translationY = heightPx + shiftY },
            )
        }

        // 上一部：贴在当前层正上方，手指往下拉时从顶上滑进来。
        // 和上滑完全对称——之前下滑是「先回弹再换」，看着像没跟手
        val incomingPrev = settlePrev ?: previousVideo
        if (incomingPrev != null) {
            PrevDramaLayer(
                video = incomingPrev,
                label = stringResource(
                    if (fullMode) R.string.short_play_swipe_prev_episode else R.string.short_play_swipe_prev,
                ),
                sourceKey = sourceKey,
                shiftProvider = { shiftY },
                heightPx = heightPx,
                modifier = Modifier.graphicsLayer { translationY = -heightPx + shiftY },
            )
        }

        // 当前层：画面和所有浮层是一整块，跟手一起走
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationY = shiftY
                    // 横滑换类目时整块跟着横移一小截
                    translationX = shiftX
                }
                .background(Color.Black)
                .clipToBounds(),
        ) {
            if (container != null) {
                AndroidView(
                    factory = { container },
                    modifier = Modifier.fillMaxSize(),
                )
            }

            // 首次进入时 surface 是全新的黑，铺封面顶住（首帧一出就撤）。
            // 换部时优先铺「目标部真实首帧」：它和落位后播的第一帧是同一张，画面直接接上，
            // 不会先闪一下上一部——从首部切走时那一闪最明显。没抓到首帧就什么都不铺，
            // 仍走留上一帧那套（海报与视频构图不同，铺上去反而更跳）。
            if (!state.ready && state.error.isEmpty()) {
                if (state.switchFramePath.isNotEmpty()) {
                    var switchFrame by remember(state.switchFramePath) {
                        mutableStateOf<android.graphics.Bitmap?>(null)
                    }
                    // 解码不需要等归位：滑动换部时这一层还在往屏外推，图先备好，
                    // 归位那一帧直接就有——否则归位瞬间还得等十几毫秒解图，
                    // 那一下露出来的正是上一部的残帧
                    LaunchedEffect(state.switchFramePath) {
                        switchFrame = withContext(Dispatchers.IO) {
                            ShortPlayFrameStore.decode(state.switchFramePath)
                        }
                    }
                    if (!holdSwitchMask) switchFrame?.let { frame ->
                        DramaFrameFill(frame, modifier = Modifier.fillMaxSize())
                    }
                } else if (state.coverUrl.isNotEmpty() && !holdSwitchMask) {
                    DramaCover(url = state.coverUrl, modifier = Modifier.fillMaxSize())
                }
            }
        }

        // 手势层：单击显示/隐藏浮层，上下跟手换部，左右滑动换类目。
        // 全集模式下整层让开：控件层有自己的手势（音量 / 亮度 / 进度），叠一起会打架
        if (!fullPlayer) Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        // 长按临时 3x：只作用于当前播放器，不写配置；松手恢复本剧配置档位。
                        // 单击（onTap）照旧是显示/隐藏浮层，两者互斥不打架。
                        onLongPress = {
                            speedBeforeBoost = container?.player?.playbackParameters?.speed ?: 1f
                            container?.player?.setPlaybackSpeed(3f)
                            speedBoosting = true
                        },
                        onPress = {
                            // 等手指抬起（长按被拖成滑动换部时这里会返回 false，同样要恢复）
                            tryAwaitRelease()
                            if (speedBoosting) {
                                speedBoosting = false
                                container?.player?.setPlaybackSpeed(speedBeforeBoost)
                            }
                        },
                        onTap = { tap() },
                    )
                }
                .pointerInput(nextVideo, previousVideo, heightPx, categories, category) {
                    var dx = 0f
                    var dy = 0f
                    // 一旦判定成纵向，这一下就全归换部手势；判成横向就全归换类目
                    var vertical = false
                    var horizontal = false
                    // 这一下已经预热过的那一部：每个移动事件都会走到这里，别重复问源站
                    var warmedId: String? = null
                    // 快速一拨也要能换部：光看位移的话，手指快甩一下反而滑不够距离
                    val tracker = VelocityTracker()
                    detectDragGestures(
                        onDragStart = {
                            dx = 0f
                            dy = 0f
                            vertical = false
                            horizontal = false
                            warmedId = null
                            tracker.resetTracking()
                        },
                        onDragEnd = {
                            val finalDx = dx
                            val finalDy = dy
                            val wasVertical = vertical
                            val wasHorizontal = horizontal
                            val velocityY = runCatching { tracker.calculateVelocity().y }.getOrDefault(0f)
                            val velocityX = runCatching { tracker.calculateVelocity().x }.getOrDefault(0f)
                            dx = 0f
                            dy = 0f
                            vertical = false
                            horizontal = false
                            val upward = finalDy < 0f
                            // 两条都认：滑够 10% 屏高，或者甩得够快（位移有个下限，防抖）
                            val commit = abs(finalDy) >= commitThreshold ||
                                (abs(velocityY) >= SWIPE_FLING_VELOCITY && abs(finalDy) >= flingMin)
                            when {
                                // 左右滑：换类目，往左是下一个、往右是上一个，页面随后回正
                                wasHorizontal -> {
                                    val step = when {
                                        finalDx < -swipeThreshold || velocityX < -SWIPE_FLING_VELOCITY -> 1
                                        finalDx > swipeThreshold || velocityX > SWIPE_FLING_VELOCITY -> -1
                                        else -> 0
                                    }
                                    if (step != 0) switchCategory(step)
                                    settleBackX()
                                }

                                !wasVertical || !commit -> settleBack()

                                upward && nextVideo == null -> {
                                    // 队尾没有下一部可以顶上来（补页是异步的），
                                    // 这时候把页面推出去只会露出空层，就地回弹再由 onNext 收尾
                                    settleBack()
                                    onNext()
                                }

                                upward -> {
                                    // 认下这一滑：顺着手指的方向把页面推到顶，**同时就把内容换掉**。
                                    // 换内容不能等推到底：跨剧要重建内核、解复用、解出首帧，三四百
                                    // 毫秒都耗在这，全压到落位之后就是「滑完停一下才起播」。
                                    // 此刻这一层已经被推到屏外（下面露的是这一部的真实首帧），
                                    // 而且 stopPlaybackKeepPlayer 会把上一部最后一帧留住不黑，
                                    // 所以推的过程里换内容，用户看不见。
                                    // 千万别先 settleBack()——那样会看到页面弹回原处，
                                    // 然后才蹦出下一部，像是「滑了个寂寞」。
                                    val incoming = nextVideo
                                    // 先把预览层钉住（这时队列还没翻页），再换内容：
                                    // 反过来预览层会瞬间变成再下一部，推的这半屏就闪了
                                    settleNext = incoming
                                    // 这一层还在视野里：先别铺目标部首帧，否则松手瞬间整屏硬切成一张图
                                    holdSwitchMask = true
                                    onNext()
                                    scope.launch {
                                        animate(
                                            initialValue = shiftY,
                                            targetValue = -heightPx,
                                            animationSpec = tween(
                                                durationMillis = SWITCH_SLIDE_MS,
                                                easing = FastOutSlowInEasing,
                                            ),
                                        ) { value, _ -> shiftY = value }
                                        // 归位：这时新一部通常已经出了首帧，画面直接接着走；
                                        // 还差几十毫秒就由目标部首帧遮罩顶着，和落位后播的是同一张
                                        shiftY = 0f
                                        holdSwitchMask = false
                                        settleNext = null
                                    }
                                }

                                previousVideo == null -> settleBack()

                                else -> {
                                    // 下滑和上滑完全对称：先把当前层推到底，露出上面的上一部，
                                    // 再换内容、原地归位。换内容同样在松手那一刻做，
                                    // 推的这 200 多毫秒留给内核准备。
                                    val incoming = previousVideo
                                    settlePrev = incoming
                                    holdSwitchMask = true
                                    onPrevious()
                                    scope.launch {
                                        animate(
                                            initialValue = shiftY,
                                            targetValue = heightPx,
                                            animationSpec = tween(
                                                durationMillis = SWITCH_SLIDE_MS,
                                                easing = FastOutSlowInEasing,
                                            ),
                                        ) { value, _ -> shiftY = value }
                                        shiftY = 0f
                                        holdSwitchMask = false
                                        settlePrev = null
                                    }
                                }
                            }
                        },
                        onDragCancel = {
                            settleBack()
                            settleBackX()
                        },
                    ) { change, drag ->
                        dx += drag.x
                        dy += drag.y
                        tracker.addPosition(change.uptimeMillis, change.position)
                        if (!vertical && !horizontal) {
                            if (abs(dy) > abs(dx) + DRAG_SLOP) {
                                vertical = true
                            } else if (abs(dx) > abs(dy) + DRAG_SLOP) {
                                horizontal = true
                            }
                        }
                        if (vertical) {
                            // 上下都实打实跟手：上推看见下一部，下拉看见上一部；
                            // 只有那一侧真的没内容（队首 / 队尾）时才给阻尼，像拉到尽头
                            val raw = if (dy < 0f) {
                                if (nextVideo == null) dy * 0.28f else dy
                            } else {
                                if (previousVideo == null) dy * 0.28f else dy
                            }
                            shiftY = raw.coerceIn(-heightPx, heightPx)
                            // 手指还没松就先动手：把要顶上来的那一部的详情 + 首集直链
                            // 提前拉起来，松手到归位这几百毫秒里它已经在路上
                            //（warmClick 自带 10 秒去重，滑回去再滑过来不会重复打源站）
                            if (abs(dy) >= heightPx * SWIPE_WARM_RATIO) {
                                val warmTarget = if (dy < 0f) nextVideo else previousVideo
                                val warmId = warmTarget?.id.orEmpty()
                                if (warmId.isNotEmpty() && warmId != warmedId) {
                                    warmedId = warmId
                                    onWarm(warmTarget)
                                }
                            }
                            change.consume()
                        } else if (horizontal) {
                            // 横滑只挪一小截当反馈：类目换完要重新拉列表，画面跟不上，
                            // 挪太多反而显得空
                            val limit = widthPx * 0.34f
                            shiftX = (dx * 0.42f).coerceIn(-limit, limit)
                            change.consume()
                        }
                    }
                },
        )

        // 长按倍速提示：贴着类目栏下方显示，纯文字无底衬，松手即消失。
        // 不加任何手势修饰符，触摸照常穿透到下面的换部 / 单击层。
        if (!fullPlayer && speedBoosting) {
            Text(
                text = stringResource(R.string.short_play_boost_hint, "3x"),
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = with(density) { categoryBarPx.toDp() } + 6.dp),
            )
        }

        // 没给「所有文件访问权」时，本地脚本读不出来，只在顶上挂一条可点的提醒；
        // 不弹窗、不挡画面，用户选择去授权就跳系统页，回来会自动重试当前源。
        AnimatedVisibility(
            visible = storageMissing && !picking && !fullPlayer && !clearScreen,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(160)),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            val warnColor = Color(0xFFFFB65C)
            val shape = RoundedCornerShape(13.dp)
            Row(
                modifier = Modifier
                    .statusBarsPadding()
                    .padding(top = 54.dp, start = 16.dp, end = 16.dp)
                    .clip(shape)
                    .background(Color(0xF0181512))
                    .border(1.dp, warnColor.copy(alpha = 0.42f), shape)
                    .clickable { onGrantStorage() }
                    .padding(start = 12.dp, end = 12.dp, top = 9.dp, bottom = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painterResource(R.drawable.ic_warning),
                    contentDescription = null,
                    tint = warnColor,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.short_play_storage_banner),
                    color = Color.White.copy(alpha = 0.88f),
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    maxLines = 2,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = stringResource(R.string.short_source_storage_action),
                    color = warnColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        if (!fullPlayer) {
        // 可点浮层单独一层，压在手势层之上。
        //
        // 之前它们和画面同层，整块被手势层的单击检测吞掉——按「点我看全集」只会
        // 触发播放/暂停，按钮本身根本没收到点击。现在画面在下、手势在中间、按钮在上，
        // 点按钮走按钮，点空白才落到手势层。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { translationY = shiftY },
        ) {

            // 起播失败：中间给一张可点的卡片，说清原因，并给「重试 / 换一部」两条出路。
            // 之前这里只有黑屏，看起来像卡死，用户只能靠退出再进
            AnimatedVisibility(
                visible = state.error.isNotEmpty() && !fullPlayer,
                enter = fadeIn(tween(180)),
                exit = fadeOut(tween(150)),
                modifier = Modifier.align(Alignment.Center),
            ) {
                val cardShape = RoundedCornerShape(18.dp)
                Column(
                    modifier = Modifier
                        .padding(horizontal = 30.dp)
                        .clip(cardShape)
                        .background(Color(0xF0181614))
                        .border(1.dp, Color.White.copy(alpha = 0.10f), cardShape)
                        .padding(horizontal = 20.dp, vertical = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = stringResource(if (currentVideo == null) R.string.short_play_title else R.string.short_play_play_failed),
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = state.error,
                        color = Color.White.copy(alpha = 0.62f),
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(18.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val btnShape = RoundedCornerShape(10.dp)
                        Text(
                            text = stringResource(if (nextVideo == null) R.string.short_switch_site else R.string.short_play_next_drama),
                            color = Color.White.copy(alpha = 0.86f),
                            fontSize = 13.sp,
                            modifier = Modifier
                                .clip(btnShape)
                                .border(1.dp, Color.White.copy(alpha = 0.22f), btnShape)
                                .clickable { if (nextVideo == null) onOpenSourcePanel() else onNext() }
                                .padding(horizontal = 18.dp, vertical = 9.dp),
                        )
                        Text(
                            text = stringResource(R.string.short_play_retry),
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(btnShape)
                                .background(MaterialTheme.colorScheme.primary)
                                .clickable { onRetry() }
                                .padding(horizontal = 22.dp, vertical = 9.dp),
                        )
                    }
                }
            }

            // 暂停时中间给一个大播放键（清屏时连它也收起来）
            AnimatedVisibility(
                visible = !clearScreen && !state.playing && state.ready && !state.buffering && state.error.isEmpty(),
                enter = fadeIn(tween(160)),
                exit = fadeOut(tween(160)),
                modifier = Modifier.align(Alignment.Center),
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.42f))
                        .clickable { onTogglePlay() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.PlayArrow,
                        contentDescription = stringResource(R.string.short_play_play),
                        tint = Color.White,
                        modifier = Modifier.size(34.dp),
                    )
                }
            }

            // 进全集模式时类目栏向上淡出收起，退出全集模式再落下来
            AnimatedVisibility(
                visible = !clearScreen && !fullMode,
                enter = slideInVertically(tween(260, easing = FastOutSlowInEasing)) { -it / 3 } + fadeIn(tween(200)),
                exit = slideOutVertically(tween(260, easing = FastOutSlowInEasing)) { -it / 3 } + fadeOut(tween(200)),
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Black.copy(alpha = 0.62f), Color.Transparent),
                            ),
                        )
                        .statusBarsPadding()
                        // 高度含状态栏内边距和上下 8dp，正好是类目栏底边到屏幕顶的距离
                        .onGloballyPositioned {
                            onCategoryBarHeight(it.size.height)
                            categoryBarPx = it.size.height
                        },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            // 左右各让出一个按钮宽度：右侧是菜单，左侧对称占位，
                            // 类目在整屏上仍然是居中的。
                            // top 取 18dp：类目字号放大到 18sp 后整行更高，同时整体下移一点，
                            // 类目和右上角菜单共用这一行、垂直居中，一起下移保持同一水平线。
                            .padding(start = 12.dp, end = 10.dp, top = 18.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.IconButton(onClick = onClose, modifier = Modifier.size(MENU_TOUCH_DP.dp)) {
                            Icon(Icons.Filled.ArrowBack, stringResource(R.string.short_play_back), tint = Color.White)
                        }
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.Center,
                        ) {
                            ShortPlayCategoryBar(
                                items = categories,
                                current = category,
                                onChange = onCategoryChange,
                            )
                        }
                        // 右上角菜单：换短剧数据源。
                        // 和类目共用这一行（垂直居中），不再单独浮在顶上 —— 之前类目带 6dp 下移，
                        // 按钮按整块居中，看着就比类目高一截。这里去掉类目的 offset，两边同一套布局。
                        // 只有三个白点，不画圆底 / 不画阴影，点按区域仍给足 36dp
                        Box(
                            modifier = Modifier
                                .size(MENU_TOUCH_DP.dp)
                                // 菜单图标视觉下移 1.5dp，和类目栏那 3dp 一起微调两者对齐
                                .offset(y = 1.5.dp)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) { onOpenSourcePanel() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_more_vert),
                                contentDescription = stringResource(R.string.short_source_pick_title),
                                tint = Color.White,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }

            // 全集模式顶栏：左上返回（退回刷剧流），右上倍速。
            // 清屏时连它一起藏起来，只留底部那条
            AnimatedVisibility(
                visible = fullMode && !clearScreen && !fullPlayer,
                enter = slideInVertically(tween(260, easing = FastOutSlowInEasing)) { -it / 2 } + fadeIn(tween(200)),
                exit = slideOutVertically(tween(220, easing = FastOutSlowInEasing)) { -it / 2 } + fadeOut(tween(180)),
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent),
                            ),
                        )
                        .statusBarsPadding()
                        .padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 16.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.36f))
                            .clickable { onExitFullMode() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.short_play_back),
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Box(
                        modifier = Modifier
                            .height(32.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color.Black.copy(alpha = 0.36f))
                            .clickable { onSpeedClick() }
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.short_play_speed) + " " + formatSpeed(playSpeed),
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            // 底部信息层同样常驻，播放中也不再淡出
            var panelHeight by remember { mutableIntStateOf(0) }
            AnimatedVisibility(
                visible = currentVideo != null,
                enter = fadeIn(tween(160)),
                exit = fadeOut(tween(160)),
                modifier = Modifier.align(Alignment.BottomCenter).onSizeChanged { panelHeight = it.height },
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f)),
                            ),
                        )
                        .navigationBarsPadding()
                        .padding(start = 18.dp, end = 18.dp, top = 40.dp, bottom = 18.dp),
                ) {
                    // 清屏：标题 / 集数 / 简介 / 进度条整段收起，只留底部的「选集 + 清屏」条
                    if (!clearScreen) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = state.title.ifEmpty { stringResource(R.string.short_play_title) },
                            color = Color.White,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(12.dp))
                        TextButton(onClick = onCollect) {
                            Text(stringResource(if (state.collected) R.string.short_play_collected else R.string.short_play_collect), color = Color.White)
                        }
                    }
                    Spacer(Modifier.height(9.dp))
                    // 集数后面跟一条出口：这颗钮原来挤在标题右侧的工具列里，一颗「详」字谁也看不出能点
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(R.string.short_play_episode_only, state.episode),
                            color = Color.White.copy(alpha = 0.72f),
                            fontSize = 13.sp,
                        )
                        Spacer(Modifier.width(10.dp))
                        ShortPlayDetailEntry(onClick = onOpenDetail)
                    }
                    if (state.desc.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = state.desc,
                            color = Color.White.copy(alpha = 0.6f),
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    // 进度条可拖：按住跟着手指走、松手才 seek。
                    // 播放器自己每帧都在刷位置，拖动期间用 seekFraction 顶住，条子才不会被拽回去
                    var barWidthPx by remember { mutableFloatStateOf(1f) }
                    var seeking by remember { mutableStateOf(false) }
                    var seekFraction by remember { mutableFloatStateOf(0f) }
                    val liveFraction = if (state.durationMs > 0L) {
                        (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    val shownFraction = if (seeking) seekFraction else liveFraction
                    val shownPosition = if (seeking) {
                        (seekFraction * state.durationMs.toFloat()).toLong()
                    } else {
                        state.positionMs
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = formatShortTime(shownPosition),
                            color = if (seeking) Color.White else Color.White.copy(alpha = 0.66f),
                            fontSize = 11.sp,
                        )
                        Spacer(Modifier.width(10.dp))
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                // 视觉只有 3dp，摸的地方给到 24dp，不然根本按不住
                                .height(24.dp)
                                .onSizeChanged { barWidthPx = it.width.toFloat().coerceAtLeast(1f) }
                                .pointerInput(state.durationMs) {
                                    if (state.durationMs <= 0L) return@pointerInput
                                    detectHorizontalDragGestures(
                                        onDragStart = { offset ->
                                            seeking = true
                                            seekFraction = (offset.x / barWidthPx).coerceIn(0f, 1f)
                                        },
                                        onDragEnd = {
                                            onSeek((seekFraction * state.durationMs.toFloat()).toLong())
                                            seeking = false
                                        },
                                        onDragCancel = { seeking = false },
                                    ) { change, dragAmount ->
                                        seekFraction = (seekFraction + dragAmount / barWidthPx)
                                            .coerceIn(0f, 1f)
                                        change.consume()
                                    }
                                },
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(if (seeking) 5.dp else 3.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(Color.White.copy(alpha = 0.24f)),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(shownFraction)
                                        .fillMaxHeight()
                                        .background(
                                            if (seeking) MaterialTheme.colorScheme.primary else Color.White,
                                        ),
                                )
                            }
                            // 拖动时冒一颗小圆点，落点看得清
                            if (seeking) {
                                Box(
                                    modifier = Modifier
                                        .offset {
                                            IntOffset((shownFraction * barWidthPx).roundToInt(), 0)
                                        }
                                        .offset(x = (-5).dp)
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary),
                                )
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = formatShortTime(state.durationMs),
                            color = Color.White.copy(alpha = 0.66f),
                            fontSize = 11.sp,
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    }
                    // 「观看完整短剧」→「选集条」：整条从底部顶上来，不是硬换
                    AnimatedContent(
                        targetState = fullMode,
                        transitionSpec = {
                            (
                                slideInVertically(
                                    tween(300, easing = FastOutSlowInEasing),
                                ) { it } + fadeIn(tween(220))
                                )
                                .togetherWith(fadeOut(tween(130)))
                        },
                        label = "fullBar",
                    ) { full ->
                        if (full) {
                            ShortPlayEpisodeBar(
                                episodeCount = state.episodeCount,
                                clearScreen = clearScreen,
                                onEpisodes = onOpenEpisodes,
                                onToggleClear = onToggleClear,
                            )
                        } else {
                            ShortPlayWatchFullBar(
                                episodeCount = state.episodeCount,
                                clearScreen = clearScreen,
                                onToggleClear = onToggleClear,
                                onClick = onWatchFull,
                            )
                        }
                    }
                }
            }

            if (landscapeVideo && !clearScreen && state.error.isEmpty() && videoAspect > 1f) {
                val frameBottomPx = (heightPx + widthPx / videoAspect) / 2f
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .offset {
                            val center = (heightPx - 48.dp.toPx()) / 2f
                            val panelTop = heightPx - panelHeight + 40.dp.toPx()
                            val limit = minOf(panelTop, heightPx) - 48.dp.toPx()
                            val top = minOf(frameBottomPx + 1.dp.toPx(), maxOf(center, limit))
                            IntOffset(0, top.coerceAtLeast(0f).roundToInt())
                        }
                        .clickable(onClick = onEnterLandscape)
                        .padding(vertical = 9.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .height(30.dp)
                            .clip(RoundedCornerShape(15.dp))
                            .background(Color.Black.copy(alpha = 0.5f))
                            .padding(horizontal = 12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Fullscreen,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.short_play_full_watch),
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

}
private const val SWITCH_SLIDE_MS = 220
private const val MENU_TOUCH_DP = 36
private const val PREVIEW_BOTTOM_SCRIM_DP = 260
private const val FRAME_PREVIEW_TRIES = 10
private const val FRAME_PREVIEW_INTERVAL_MS = 220L
/** 纵向判定的容差：手指斜着划时别一会儿横一会儿竖。 */
private const val DRAG_SLOP = 6f

/** 跟手换部时露出来的底色：比纯黑浅一点，看得出「后面还有一层」。 */
private val NightBackdrop = Color(0xFF0D0D10)

/** 选集面板的底色：比页面黑底再亮一档，和画面分得开又不跳。 */
private val SheetBackground = Color(0xFF101014)

/**
 * 下一部的预告层：封面 + 剧名 + 一句提示。
 *
 * 它一直待在当前层正下方，只有手指往上推才露出来；上滑越界时用户看到的就是这一层，
 * 等真正切过去、画面出来，它就把位置让给正片。
 */
@Composable
private fun NextDramaLayer(
    video: Movie.Video,
    label: String,
    sourceKey: String?,
    shiftProvider: () -> Float,
    heightPx: Float,
    modifier: Modifier = Modifier,
) {
    DramaPreviewLayer(
        video = video,
        label = label,
        sourceKey = sourceKey,
        shiftProvider = shiftProvider,
        heightPx = heightPx,
        modifier = modifier,
    )
}

/** 上一部的预告层：和 [NextDramaLayer] 对称，贴在上方，手指下拉时滑进来。 */
@Composable
private fun PrevDramaLayer(
    video: Movie.Video,
    label: String,
    sourceKey: String?,
    shiftProvider: () -> Float,
    heightPx: Float,
    modifier: Modifier = Modifier,
) {
    DramaPreviewLayer(
        video = video,
        label = label,
        sourceKey = sourceKey,
        shiftProvider = shiftProvider,
        heightPx = heightPx,
        modifier = modifier,
    )
}

/**
 * 一帧短剧画面：**按片源自己的比例**摆，外面垫一层压暗的同帧铺满。
 *
 * 以前预览层和换部遮罩都用 ContentScale.Crop 铺满整屏：16:9 的横屏短剧被放大裁掉两侧，
 * 看着就是「全屏拉伸」；等内核报出真实尺寸，画面又缩回中间那一条 16:9，于是每次换部都要
 * 经历一次「拉伸 → 恢复比例」。这里改成：
 *
 * - 背景层：同一帧 Crop 铺满 + 压暗，近似播放页横屏时那圈黑边虚化（真做模糊要整屏逐帧重算，
 *   滑动时反而掉帧）；
 * - 前景层：Fit 居中，起播后视频落的就是这块矩形。
 *
 * 这样滑动中、归位、起播三个时刻画面矩形完全一致，不再有比例跳变。
 */
@Composable
private fun DramaFrameFill(
    bitmap: android.graphics.Bitmap,
    modifier: Modifier = Modifier,
) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    Box(modifier) {
        Image(
            bitmap = image,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = 0.34f },
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.32f)),
        )
        Image(
            bitmap = image,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/**
 * 短剧封面图层：只从 [DramaCoverCache] 同步取图来画。
 *
 * 之前用 AsyncImage，换 URL 的那一帧是空的（请求还在排），加上全局 crossfade 从 0 透明度淡入，
 * 屏幕上就是一黑一暗——这就是「封面闪一下」的来源。这里改成：
 * 组合期直接查内存池，命中就当场画；没命中先接着画上一张，解码完再换，任何一帧都有图。
 */
@Composable
private fun DramaCover(
    url: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current.applicationContext
    // 组合期同步查一次：命中时第一帧就是对的图，不用等异步回调
    val cached = remember(url) { DramaCoverCache.peek(url) }
    var bitmap by remember(url) { mutableStateOf(cached) }
    // 换图期间先顶着上一张，宁可慢半拍也不让屏幕空一下
    val lastDrawn = remember { mutableStateOf(cached) }
    SideEffect { bitmap?.let { lastDrawn.value = it } }
    LaunchedEffect(url) {
        if (bitmap == null) bitmap = DramaCoverCache.load(context, url)
    }
    val drawable = bitmap ?: lastDrawn.value
    Box(modifier = modifier) {
        if (drawable != null) {
            Image(
                bitmap = drawable,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = 0.92f },
            )
        }
        // 与正式层 / 预览层统一的压暗，三层深浅一致才不会「闪一下」
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.28f)),
        )
    }
}

/**
 * 换部时露出来的那一层：封面 + 剧名。
 *
 * 这一层唯一的职责是「和正式层长得一模一样」：推到底、归位的那一刻，屏幕上这张图会被
 * 正式层原样接过去，两边的压暗、渐变范围、标题位置只要差一点，观感就是「闪了一下」。
 * 所以这里用的封面来自同一份内存池（同一张位图），渐变也只铺正式层真正有渐变的那两条，
 * 不再整屏压一道，否则归位时画面会突然亮一截。
 */
@Composable
private fun DramaPreviewLayer(
    video: Movie.Video,
    label: String,
    sourceKey: String?,
    shiftProvider: () -> Float,
    heightPx: Float,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize().background(NightBackdrop)) {
        // 优先贴「这一部的真实第一帧」：它和落位后播的画面是同一张，
        // 滑动过程中看着就已经是播放页，而不是另一张竖版海报。
        // 没抓到（刚滑到还没预热到）才退回封面，保证任何一帧都有图。
        val context = LocalContext.current.applicationContext
        val frameKey = sourceKey ?: video.sourceKey
        // 预热是异步抓帧的，手往往比抓帧快：先同步试一次（多数是内存命中），
        // 没抓到就在滑动这一两百毫秒里继续追几次，抓到立刻换上。
        // 不能只在组合期算一次——那时候文件还没落盘，之后写好了也不会刷新，
        // 用户看到的就是「基本都是封面」。
        var frame by remember(video.id, frameKey) {
            mutableStateOf(
                runCatching { ShortPlayFrameStore.cachedBitmap(context, frameKey, video.id) }
                    .getOrNull(),
            )
        }
        LaunchedEffect(video.id, frameKey) {
            if (frame != null) return@LaunchedEffect
            repeat(FRAME_PREVIEW_TRIES) {
                delay(FRAME_PREVIEW_INTERVAL_MS)
                val hit = withContext(Dispatchers.IO) {
                    runCatching { ShortPlayFrameStore.cachedBitmap(context, frameKey, video.id) }
                        .getOrNull()
                }
                if (hit != null) {
                    frame = hit
                    return@LaunchedEffect
                }
            }
        }
        val previewFrame = frame
        if (previewFrame != null) {
            DramaFrameFill(previewFrame, modifier = Modifier.fillMaxSize())
        } else {
            val pic = video.pic.orEmpty()
            if (pic.isNotEmpty()) {
                // 走同一份封面内存池：归位后正式层拿到的就是这张已经解好的图，
                // 两边贴的是同一张位图，换层那一帧才对得上
                DramaCover(url = pic, modifier = Modifier.fillMaxSize())
            }
        }
        // 顶部：对齐正式层分类栏那条压暗
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(96.dp)
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = 0.62f), Color.Transparent),
                    ),
                ),
        )
        // 底部：对齐正式层底部信息块那条压暗，只铺到该铺的高度
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(PREVIEW_BOTTOM_SCRIM_DP.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f)),
                    ),
                ),
        )
        // 剧名位置照抄正式层那块标题（底部往上留出信息块的高度），
        // 归位时标题不会从上面「跳」到下面
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .navigationBarsPadding()
                .padding(start = 18.dp, end = 18.dp, bottom = 104.dp)
                .graphicsLayer {
                    // 滑到一半以上文字才完全显出来；归位瞬间它和正式层标题几乎同位同字，
                    // 交接时看不出换过
                    val pushed = if (heightPx <= 0f) 1f else abs(shiftProvider()) / heightPx
                    alpha = (pushed * 2.2f).coerceIn(0f, 1f)
                },
        ) {
            Text(
                text = label,
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = video.name.orEmpty(),
                color = Color.White,
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 顶部这排分类，选中项加粗并在下面带一条小横线。 */
@Composable
private fun ShortPlayCategoryBar(
    items: List<ShortPlayCategoryItem>,
    current: ShortPlayCategoryItem?,
    onChange: (ShortPlayCategoryItem) -> Unit,
) {
    if (items.isEmpty()) return
    val scroll = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(current, items) {
        val index = items.indexOf(current)
        if (index >= 0) {
            val layout = scroll.layoutInfo
            val visible = layout.visibleItemsInfo.firstOrNull { it.index == index }
            if (visible == null || visible.offset < 0 || visible.offset + visible.size > layout.viewportEndOffset) {
                scroll.animateScrollToItem(index)
            }
        }
    }
    LazyRow(state = scroll, verticalAlignment = Alignment.CenterVertically) {
        items(items.size) { index ->
            val item = items[index]
            val selected = item == current
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.clickable { onChange(item) }.padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(item.name, color = Color.White.copy(alpha = if (selected) 1f else 0.74f),
                    fontSize = 16.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1)
                Spacer(Modifier.height(5.dp))
                Box(Modifier.width(16.dp).height(2.dp)
                    .background(if (selected) Color.White else Color.Transparent, CircleShape))
            }
        }
    }
}
/** 底部两条入口的底色：比画面亮一点、带透明度，压在短剧画面上也读得清。 */
private val ShortEntryBarColor = Color(0xC42C2C36)

/**
 * 图1 的入口：「观看完整短剧 · 更新至60集」。
 *
 * 短剧模式平时刷的是片段流，这条是「我要看这一部的正片」的入口；
 * 点了不跳页，只把这条换成选集条（见 [ShortPlayEpisodeBar]）。
 */
@Composable
private fun ShortPlayWatchFullBar(
    episodeCount: Int,
    clearScreen: Boolean,
    onToggleClear: () -> Unit,
    onClick: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f)
                .height(50.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(ShortEntryBarColor)
                .clickable { onClick() }
                .padding(start = 13.dp, end = 8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(25.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(Color.White),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = Color(0xFF17171B),
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = if (episodeCount > 0) {
                    stringResource(R.string.short_play_watch_full_updated, episodeCount)
                } else {
                    stringResource(R.string.short_play_watch_full)
                },
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.9f),
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        // 清屏钮：刷剧模式和全集模式共用同一颗，位置都固定在条尾（也就是右下角）
        ShortPlayClearButton(clearScreen = clearScreen, onToggleClear = onToggleClear)
    }
}

/** 图2 的入口：「选集 · 更新至60集」+ 右侧清屏按钮。 */
@Composable
private fun ShortPlayEpisodeBar(
    episodeCount: Int,
    clearScreen: Boolean,
    onEpisodes: () -> Unit,
    onToggleClear: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f)
                .height(50.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(ShortEntryBarColor)
                .clickable { onEpisodes() }
                .padding(start = 16.dp, end = 10.dp),
        ) {
            Text(
                text = if (episodeCount > 0) {
                    stringResource(R.string.short_play_episodes_updated, episodeCount)
                } else {
                    stringResource(R.string.short_play_episodes)
                },
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.Filled.KeyboardArrowUp,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.9f),
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        ShortPlayClearButton(clearScreen = clearScreen, onToggleClear = onToggleClear)
    }
}

/**
 * 集数后面那颗「进详情页观看」：离开短剧模式，去看这一部的详情页。
 *
 * 原来只是标题旁一颗描边方框里的「详」字，混在工具列里根本看不出是能点的；
 * 换成带箭头的小胶囊、配一档暖金，才像一条出口。
 */
@Composable
private fun ShortPlayDetailEntry(onClick: () -> Unit) {
    // 短剧层没有主题色（整页压在视频上，多用白），这里自配一档暖金，
    // 和直播页那套金是同一个家族，但只在文字和细边上出现，不会抢画面
    val gold = Color(0xFFFFC46B)
    val shape = RoundedCornerShape(percent = 50)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(gold.copy(alpha = 0.15f))
            .border(1.dp, gold.copy(alpha = 0.58f), shape)
            .clickable(onClick = onClick)
            .padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.short_play_detail_watch),
            color = gold,
            fontSize = 12.5.sp,
            lineHeight = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
        Spacer(Modifier.width(2.dp))
        Icon(
            imageVector = Icons.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = gold,
            modifier = Modifier.size(14.dp),
        )
    }
}

/** 弹幕开关：短剧页自己那一套，和播放器面板里那颗互不影响。 */
@Composable
private fun ShortPlayDanmuButton(
    on: Boolean,
    onToggle: () -> Unit,
) {
    // 照 B 站那种弹幕图标的样子：圆角描边方框里放一个「弹」字（原来是气泡 + 三行线，太小看不清）。
    // 关闭时边框和字一起压暗，再压一道斜杠——深色画面上只调暗，看着像按钮没生效。
    val tint = if (on) Color.White else Color.White.copy(alpha = 0.42f)
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable { onToggle() },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .border(1.6.dp, tint, RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "弹",
                color = tint,
                fontSize = 15.sp,
                lineHeight = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
        if (!on) {
            Box(
                modifier = Modifier
                    .width(27.dp)
                    .height(1.6.dp)
                    .graphicsLayer { rotationZ = -45f }
                    .background(Color.White.copy(alpha = 0.72f), RoundedCornerShape(1.dp)),
            )
        }
    }
}

/**
 * 条尾那颗清屏钮。
 *
 * 只留底部这一条 + 这颗钮，标题 / 分类栏 / 进度这些浮层全部藏起来，再点一下恢复原样；
 * 清屏中按钮常亮，免得黑漆漆里找不到回来的路。
 * 刷剧模式（「观看完整短剧」条）和全集模式（「选集」条）都用它，两边的右下角长得一样。
 */
@Composable
private fun ShortPlayClearButton(
    clearScreen: Boolean,
    onToggleClear: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(50.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (clearScreen) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
                } else {
                    ShortEntryBarColor
                },
            )
            .clickable { onToggleClear() },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.short_play_clear_screen),
            color = if (clearScreen) MaterialTheme.colorScheme.primary else Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun ShortPlayAction(
    label: String,
    onClick: () -> Unit,
    iconRes: Int? = null,
    iconVector: androidx.compose.ui.graphics.vector.ImageVector? = null,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.36f))
                .clickable { onClick() },
            contentAlignment = Alignment.Center,
        ) {
            if (iconVector != null) {
                Icon(
                    imageVector = iconVector,
                    contentDescription = label,
                    tint = Color.White,
                    modifier = Modifier.size(22.dp),
                )
            } else if (iconRes != null) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = label,
                    tint = Color.White,
                    modifier = Modifier.size(21.dp),
                )
            }
        }
        Spacer(Modifier.height(5.dp))
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.82f),
            fontSize = 10.sp,
        )
    }
}

private fun formatShortTime(ms: Long): String {
    if (ms <= 0L) return "00:00"
    val total = ms / 1000
    val minute = total / 60
    val second = total % 60
    return if (minute >= 60) {
        val hour = minute / 60
        "%d:%02d:%02d".format(hour, minute % 60, second)
    } else {
        "%02d:%02d".format(minute, second)
    }
}

/** 倍速文案：整数不带小数点（1x、2x），带档的保留两位（1.25x）。 */
private fun formatSpeed(speed: Float): String {
    val whole = speed.toInt()
    return if (speed == whole.toFloat()) "${whole}x" else "${speed}x"
}

/** 短剧全集模式的倍速档位：循环顺序，和全屏控件层的档位同一套。 */
internal val SPEED_OPTIONS = floatArrayOf(1.0f, 1.25f, 1.5f, 2.0f, 3.0f)
