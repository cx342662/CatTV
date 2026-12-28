package com.github.avbox.osc.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.avbox.osc.R
import java.util.Locale
import kotlin.math.roundToInt

private enum class RatingBadge(
    val source: String,
    val label: String,
    val colors: List<Color> = emptyList(),
    val labelColor: Color = Color.Black,
) {
    IMDb("imdb", "IMDb", listOf(Color(0xFFFFDE55), Color(0xFFF5C518))),
    TMDB("tmdb", "TMDB", listOf(Color(0xFF90CEA1), Color(0xFF01B4E4))),
    Douban("douban", "", listOf(Color(0xFF08BA29), Color(0xFF04A625)), Color.White),
    Trakt("trakt", "✓", listOf(Color(0xFFED315B), Color(0xFF983CB7)), Color.White),
    Tomatoes("tomatoes", "🍅"),
    Audience("popcorn", "🍿"),
    Metacritic("metacritic", "MC", listOf(Color(0xFF80D537), Color(0xFF4CB320)), Color.White),
    ;

    fun formatted(value: Double): String? = when (this) {
        IMDb, TMDB, Douban -> value.takeIf { it > 0 && it <= 10 }?.let { String.format(Locale.US, "%.1f", it) }
        Trakt -> String.format(Locale.US, "%.1f", value / 10)
        Tomatoes, Audience -> "${value.roundToInt()}%"
        Metacritic -> value.roundToInt().toString()
    }
}

@Composable
internal fun DetailRatingBadges(
    ratings: Map<String, Double>,
    numberColor: Color,
    alwaysShowDouban: Boolean = false,
    compact: Boolean = false,
    startAligned: Boolean = false,
    detailPage: Boolean = false,
) {
    val unavailable = stringResource(R.string.detail_rating_unavailable)
    val display = com.github.avbox.osc.util.RatingDisplaySettings
    val badges = RatingBadge.entries.filter { display.visible(it.source) }.sortedBy { display.order.indexOf(it.source) }.mapNotNull { badge ->
        val raw = ratings[badge.source]
        val number = (if (badge == RatingBadge.TMDB) tmdbDisplayScore(raw) else raw)?.let(badge::formatted)
        if (number != null) badge to number
        else if (alwaysShowDouban && badge == RatingBadge.Douban) badge to unavailable
        else null
    }
    if (badges.isEmpty()) return
    val items = @Composable {
        for ((badge, number) in badges) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(if (detailPage) 3.dp else 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RatingSymbol(badge.source, compact || detailPage, detailPage)
                Text(
                    text = number,
                    color = numberColor,
                    fontWeight = if (detailPage) FontWeight.Normal else if (compact) FontWeight.Medium else FontWeight.Bold,
                    style = MaterialTheme.typography.titleSmall,
                    fontSize = if (detailPage) 10.sp else if (compact) 12.sp else 13.sp,
                    lineHeight = if (detailPage) 14.sp else if (compact) 15.sp else 16.sp,
                )
            }
        }
    }
    val row = Modifier.fillMaxWidth().padding(vertical = 3.dp)
    if (detailPage) {
        DetailWrappingRow(startAligned, modifier = row, content = items)
    } else {
        FlowRow(
            modifier = row,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 7.dp else 9.dp, if (startAligned) Alignment.Start else Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(3.dp),
            maxItemsInEachRow = 5,
        ) { items() }
    }
}

@Composable
internal fun RatingSymbol(source: String, compact: Boolean = false, detailPage: Boolean = false) {
    val badge = RatingBadge.entries.first { it.source == source }
    val scale = com.github.avbox.osc.util.RatingDisplaySettings.percent / 100f * if (detailPage) .84f else 1f
    val labelModifier = if (badge.colors.isEmpty()) Modifier else Modifier
        .background(
            Brush.horizontalGradient(badge.colors),
            if (badge == RatingBadge.Trakt) CircleShape else RoundedCornerShape((4 * scale).dp),
        )
        .padding(horizontal = (4 * scale).dp, vertical = scale.dp)
    val sourceName = if (badge == RatingBadge.Douban) stringResource(R.string.detail_douban_rating) else null
    Text(
        text = if (badge == RatingBadge.Douban) stringResource(R.string.detail_douban_short) else badge.label,
        color = badge.labelColor,
        fontWeight = FontWeight.Bold,
        style = MaterialTheme.typography.labelSmall,
        fontSize = (if (badge.colors.isEmpty()) { if (compact) 11.sp else 13.sp } else { if (compact) 9.sp else 10.sp }) * scale,
        lineHeight = 13.sp * scale,
        letterSpacing = 0.sp,
        modifier = if (sourceName == null) labelModifier else labelModifier.semantics { contentDescription = sourceName },
    )
}

internal fun tmdbDisplayScore(raw: Double?): Double? = when {
    raw == null || !raw.isFinite() || raw <= 0 || raw > 100 -> null
    raw > 10 -> raw / 10.0
    else -> raw
}
