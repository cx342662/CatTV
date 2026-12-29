package com.github.avbox.osc.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.avbox.osc.bean.Movie

enum class VodCardStyle { Overlay, Stacked, Wide, Portrait, Landscape }

@Composable
fun VodCard(
    video: Movie.Video,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: VodCardStyle = VodCardStyle.Overlay,
    compactGrid: Boolean = false,
    caption: Modifier = Modifier,
    reserveSecondTitleLine: Boolean = false,
) {
    if (compactGrid) {
        PressableCard(onClick = onClick, onLongClick = onLongClick, shape = RoundedCornerShape(7.dp), modifier = modifier) {
            Column(Modifier.fillMaxWidth().background(Color(0xFF394454))) {
                Box(Modifier.fillMaxWidth().aspectRatio(.75f)) {
                    SmallPoster(video)
                    val value = ratingBadgeText(video.note)
                    val label = when {
                        value.isNullOrBlank() -> "暂无评分"
                        value.toFloatOrNull() != null -> "评分 $value"
                        else -> value
                    }
                    Text(label, Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .86f))))
                        .padding(start = 2.dp, end = 2.dp, top = 14.dp, bottom = 4.dp),
                        color = Color.White, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, textAlign = TextAlign.Center)
                }
                Text(video.name.orEmpty(), caption.fillMaxWidth().padding(horizontal = 3.dp, vertical = 5.dp),
                    color = Color.White, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            }
        }
        return
    }
    if (style == VodCardStyle.Stacked || style == VodCardStyle.Portrait || style == VodCardStyle.Landscape) {
        Column(modifier = modifier) {
            PressableCard(
                onClick = onClick,
                onLongClick = onLongClick,
                shape = RoundedCornerShape(16.dp),
            ) {
                Box(modifier = Modifier.aspectRatio(if (style == VodCardStyle.Wide || style == VodCardStyle.Landscape) 16f / 9f else 2f / 3f)) {
                    SmallPoster(video)
                    val note = ratingBadgeText(video.note)
                    if (note != null) {
                        val score = note.toFloatOrNull()?.let { it > 0f && it <= 10f } == true
                        if (score) {
                            RatingBadge(video, Modifier.align(Alignment.TopEnd))
                        } else {
                            Text(
                                text = note,
                                style = MaterialTheme.typography.labelMedium,
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                color = Color.White,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.align(Alignment.BottomStart)
                                    .fillMaxWidth()
                                    .background(Color.Black.copy(alpha = .68f))
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }
            if (LocalCardPresentation.current.title) {
                val stacked = style == VodCardStyle.Stacked
                val lines = if (stacked) 2 else 1
                val typography = MaterialTheme.typography.titleSmall
                val titleStyle = if (stacked) typography.copy(fontSize = 13.sp, lineHeight = 18.sp)
                    else typography.copy(fontSize = 15.sp)
                val title = caption.fillMaxWidth().padding(top = 6.dp)
                Text(
                    text = video.name.orEmpty(),
                    style = titleStyle,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = lines,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = if (stacked) TextAlign.Center else TextAlign.Start,
                    modifier = if (stacked && reserveSecondTitleLine) {
                        val height = with(LocalDensity.current) { titleStyle.lineHeight.toDp() * lines }
                        title.height(height).wrapContentHeight(Alignment.Top, unbounded = true)
                    } else title,
                )
            }
            if (LocalCardPresentation.current.year && style != VodCardStyle.Stacked && video.year > 0) {
                Text(video.year.toString(), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF8E8E93),
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp))
            }
        }
        return
    }

    PressableCard(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
    ) {
        Box(modifier = Modifier.aspectRatio(if (style == VodCardStyle.Wide || style == VodCardStyle.Landscape) 16f / 9f else 2f / 3f)) {
            SmallPoster(video)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.45f to Color.Transparent,
                            1f to Color.Black.copy(alpha = 0.8f),
                        )
                    ),
            )
            RatingBadge(video, Modifier.align(Alignment.TopEnd))
            Column(modifier = Modifier.align(Alignment.BottomStart).padding(10.dp)) {
                if (LocalCardPresentation.current.title) Text(
                    text = video.name ?: "",
                    style = MaterialTheme.typography.titleLarge,
                    fontSize = 16.sp,
                    lineHeight = 22.sp,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = buildString {
                    if (LocalCardPresentation.current.year && video.year > 0) append(video.year)
                    if (!video.area.isNullOrBlank()) {
                        if (isNotEmpty()) append(" / ")
                        append(video.area)
                    }
                }
                if (meta.isNotEmpty()) {
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodyMedium,
                        fontSize = 12.sp,
                        color = Color.White.copy(alpha = 0.7f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun RatingBadge(video: Movie.Video, modifier: Modifier = Modifier) {
    val badge = ratingBadgeText(video.note) ?: return
    Text(
        text = badge,
        style = MaterialTheme.typography.labelMedium,
        color = Color.White,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .padding(5.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color.Black.copy(alpha = .68f))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

private val RATING_SCORE_REGEX = Regex("评分[:：]?\\s*(\\d+(?:\\.\\d+)?)") // i18n: keep(源备注评分提取)
private val RATING_SCORE_SUFFIX_REGEX = Regex("^(\\d+(?:\\.\\d+)?)\\s*分$") // i18n: keep(源备注评分提取)

internal fun ratingBadgeText(note: String?): String? {
    val scoreText = note?.trim().orEmpty()
    if (scoreText.isEmpty()) return null
    val scoreMatch = RATING_SCORE_REGEX.find(scoreText)
        ?: RATING_SCORE_SUFFIX_REGEX.find(scoreText)
    if (scoreMatch != null) {
        val num = scoreMatch.groupValues[1]
        return if (num.toFloatOrNull() == 0f) null else num
    }
    return scoreText.takeIf { it.toFloatOrNull() != 0f }
}

internal fun isRatingNote(note: String?): Boolean {
    val scoreText = note?.trim().orEmpty()
    if (scoreText.isEmpty()) return false
    if (scoreText.toFloatOrNull() != null) return true
    return ratingBadgeText(scoreText) != scoreText
}
