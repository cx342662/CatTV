package com.github.avbox.osc.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.bean.Movie

@Composable
internal fun CardDeck(videos: List<Movie.Video>, portrait: Boolean, onClick: (Movie.Video) -> Unit, onLongClick: (Movie.Video) -> Unit, onActiveVideo: (Movie.Video) -> Unit) {
    if (videos.isEmpty()) return
    val loop = portrait && videos.size > 1
    val initialPage = if (loop) (Int.MAX_VALUE / 2 / videos.size) * videos.size else 0
    val pager = rememberPagerState(initialPage = initialPage, pageCount = { if (loop) Int.MAX_VALUE else videos.size })
    LaunchedEffect(pager.settledPage, videos) { videos.getOrNull(pager.settledPage % videos.size)?.let(onActiveVideo) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = (if (portrait) minOf(maxWidth * .62f, 220.dp) else maxWidth * .78f) * LocalCardPresentation.current.scale
        val horizontalInset = (maxWidth - width) / 2
        val imageHeight = if (portrait) width * 1.5f else width * 9f / 16f
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            HorizontalPager(pager, pageSize = PageSize.Fixed(width), contentPadding = PaddingValues(horizontal = horizontalInset), flingBehavior = PagerDefaults.flingBehavior(pager, pagerSnapDistance = PagerSnapDistance.atMost(1)), modifier = Modifier.fillMaxWidth(), pageSpacing = if (portrait) 14.dp else 20.dp) { page ->
                val video = videos.getOrNull(page % videos.size) ?: return@HorizontalPager
                Box(Modifier.fillMaxWidth().graphicsLayer {
                    val distance = kotlin.math.abs(pager.currentPage - page + pager.currentPageOffsetFraction).coerceIn(0f, 1f)
                    scaleX = 1f - distance * .10f
                    scaleY = 1f - distance * .10f
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0f)
                    alpha = 1f - distance * .18f
                }, contentAlignment = Alignment.TopCenter) {
                    VodCard(video, { onClick(video) }, { onLongClick(video) }, Modifier.width(width), if (portrait) VodCardStyle.Portrait else VodCardStyle.Landscape)
                }
            }
        }
    }
}
