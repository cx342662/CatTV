package com.github.avbox.osc.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.TmdbDetail
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.ui.components.isRatingNote
import com.github.avbox.osc.util.RatingDisplaySettings
import java.util.Locale

internal val DetailRatingGold = Color(0xFFFFC647)

private val typeSeparators = Regex("[,，、/|;；]+")
private val mediaTags = listOf(
    Regex("""(?i)(?<![a-z0-9.])\d+(?:\.\d+)?\s*[GM]i?B(?![a-z0-9])"""),
    Regex("""(?i)(?<![a-z0-9])(?:[48]K|(?:480|720|1080|1440|2160|4320)p)(?![a-z0-9])"""),
    Regex("""(?i)(?<![a-z0-9])(?:Dolby\s*Vision|HDR10\+?|HDR|SDR|HLG)(?![a-z0-9])"""),
    Regex("""(?i)(?<![a-z0-9])(?:HEVC|AVC|H\.?26[45]|AV1|VP9)(?![a-z0-9])"""),
)

internal fun detailFields(detail: TmdbDetail?, info: VodInfo): List<String> {
    val date = detail?.releaseDate?.trim()?.takeIf(String::isNotEmpty)?.replace('-', '/')
        ?: info.year.takeIf { it > 0 }?.toString()
    val genres = detail?.genres.orEmpty().filter(String::isNotBlank).ifEmpty {
        info.type.orEmpty().split(typeSeparators).map(String::trim).filter(String::isNotEmpty)
    }
    return listOfNotNull(
        date,
        info.area?.trim()?.takeIf(String::isNotEmpty),
        genres.distinct().take(2).joinToString(",").takeIf(String::isNotEmpty),
    )
}

internal fun detailMediaTags(episode: String?, flag: String?): List<String> =
    mediaTags.mapNotNull { pattern ->
        val matches = pattern.findAll(episode.orEmpty()).ifEmpty { pattern.findAll(flag.orEmpty()) }
        matches.map { it.value }.distinctBy { it.uppercase(Locale.ROOT) }.singleOrNull()
    }

@Composable
private fun runtimeLabel(minutes: Int): String {
    val hours = minutes / 60
    val rest = minutes % 60
    return when {
        hours == 0 -> stringResource(R.string.detail_runtime_minutes, rest)
        rest == 0 -> stringResource(R.string.detail_runtime_hours, hours)
        else -> stringResource(R.string.detail_runtime_hours_minutes, hours, rest)
    }
}

@Composable
internal fun DetailMetadata(
    info: VodInfo,
    detail: TmdbDetail?,
    ratings: Map<String, Double>,
    ink: Color,
    startAligned: Boolean,
) {
    val fields = remember(detail, info.year, info.area, info.type) { detailFields(detail, info) }
    val episode = info.seriesMap?.get(info.playFlag)?.getOrNull(info.playIndex)?.name
    val tags = remember(episode, info.playFlag) { detailMediaTags(episode, info.playFlag) }
    val runtime = detail?.runtimeMinutes?.takeIf { it > 0 }?.let { runtimeLabel(it) }
    val note = info.note?.trim()?.takeIf {
        detail?.genres.isNullOrEmpty() && it.isNotEmpty() && !isRatingNote(it) && it !in fields && it !in tags
    }
    val secondary = (listOfNotNull(runtime) + tags + listOfNotNull(note)).joinToString("  ·  ")
    val score = listOf("tmdb", "douban", "imdb").firstNotNullOfOrNull { platform ->
        val raw = ratings[platform]?.takeIf { RatingDisplaySettings.visible(platform) }
        if (platform == "tmdb") tmdbDisplayScore(raw) else raw?.takeIf { it > 0 && it <= 10 }
    }
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = if (startAligned) Alignment.Start else Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        DetailWrappingRow(
            startAligned, dividerColor = ink, dividerCount = fields.size + if (score == null) 0 else 1,
        ) {
            if (score != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Icon(painterResource(R.drawable.ic_tab_collect_filled), null, Modifier.size(13.dp), tint = DetailRatingGold)
                    DetailField(String.format(Locale.ROOT, "%.1f", score), ink)
                }
            }
            fields.forEach {
                DetailField(it, ink)
            }
            AgeCertificationBadge(detail, ink)
        }
        if (secondary.isNotBlank()) {
            Text(
                secondary, color = ink.copy(alpha = .8f), fontSize = 11.sp, lineHeight = 15.sp,
                fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, letterSpacing = 0.sp,
                textAlign = if (startAligned) TextAlign.Start else TextAlign.Center,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DetailField(text: String, ink: Color) {
    Text(
        text, color = ink, fontSize = 12.sp, lineHeight = 17.sp, letterSpacing = 0.sp,
        fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal,
        maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

@Composable
internal fun DetailWrappingRow(
    startAligned: Boolean,
    modifier: Modifier = Modifier,
    dividerColor: Color = Color.Unspecified,
    dividerCount: Int = 0,
    content: @Composable () -> Unit,
) {
    val dividers = @Composable {
        repeat(dividerCount) {
            Spacer(Modifier.size(.65.dp, 10.dp).background(dividerColor.copy(alpha = .62f)))
        }
    }
    Layout(contents = listOf(content, dividers), modifier = modifier.fillMaxWidth()) { (nodes, rules), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val fields = nodes.map { it.measure(loose) }
        val separators = rules.map { it.measure(loose) }
        val width = constraints.maxWidth
        val gap = when {
            dividerCount > 0 -> if (width < 350.dp.roundToPx()) 12.dp else 18.dp
            startAligned -> 14.dp
            else -> 10.dp
        }.roundToPx()
        fun length(line: IntRange) = line.sumOf { fields[it].width } + (line.last - line.first) * gap

        val lines = mutableListOf<IntRange>()
        var start = 0
        while (start < fields.size) {
            var end = start
            while (end < fields.lastIndex && length(start..end + 1) <= width) end++
            lines += start..end
            start = end + 1
        }
        if (lines.size > 1) {
            val last = lines.lastIndex
            val previous = lines[last - 1]
            val midpoint = (previous.first + fields.lastIndex) / 2
            var cut = previous.last
            while (cut > midpoint && length(cut..fields.lastIndex) <= width) cut--
            lines[last - 1] = previous.first..cut
            lines[last] = cut + 1..fields.lastIndex
        }

        val heights = lines.map { line -> line.maxOf { fields[it].height } }
        val spacing = 3.dp.roundToPx()
        layout(width, heights.sum() + spacing * (lines.size - 1).coerceAtLeast(0)) {
            var y = 0
            lines.forEachIndexed { index, line ->
                val h = heights[index]
                var x = if (startAligned) 0 else (width - length(line)) / 2
                for (i in line) {
                    val field = fields[i]
                    field.placeRelative(x, y + (h - field.height) / 2)
                    x += field.width
                    if (i < line.last) {
                        separators.getOrNull(i)?.let { rule ->
                            rule.placeRelative(x + (gap - rule.width) / 2, y + (h - rule.height) / 2)
                        }
                        x += gap
                    }
                }
                y += h + spacing
            }
        }
    }
}
