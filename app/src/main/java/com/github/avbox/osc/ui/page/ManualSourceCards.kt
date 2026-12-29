package com.github.avbox.osc.ui.page

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AllInclusive
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.BubbleChart
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.FilterDrama
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.avbox.osc.bean.MovieSort
import com.github.avbox.osc.ui.components.PressableCard

internal fun LazyListScope.manualSourceCards(
    categories: List<MovieSort.SortData>,
    availableWidth: Dp,
    startInset: Dp,
    onOpen: (MovieSort.SortData) -> Unit,
) {
    if (categories.isEmpty()) return
    val inset = Modifier.padding(start = startInset + 16.dp, end = 16.dp, bottom = 12.dp)
    val first = categories.first()
    val settings = first.name.orEmpty().filter(Char::isLetter) in setOf("综合设置", "綜合設置", "綜合設定")
    if (settings) {
        item(key = "panel-settings") {
            PanelSettings(first.name.orEmpty(), inset) { onOpen(first) }
        }
    }
    val columns = ((availableWidth - 20.dp) / 150.dp).toInt().coerceIn(1, 5)
    val entries = if (settings) categories.drop(1) else categories
    items((entries.size + columns - 1) / columns, key = { "panel-row:$it" }) { row ->
        Row(inset.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            repeat(columns) { column ->
                val sort = entries.getOrNull(row * columns + column)
                if (sort == null) Spacer(Modifier.weight(1f))
                else PanelCategory(sort.name.orEmpty(), Modifier.weight(1f)) { onOpen(sort) }
            }
        }
    }
}

@Composable
private fun PanelSettings(label: String, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    PressableCard(onClick, modifier.fillMaxWidth(), shape) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 108.dp)
                .background(Brush.linearGradient(listOf(Color(0xFF233779), Color(0xFF5364BD), Color(0xFF8976CF))))
                .padding(horizontal = 18.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.Tune, null, Modifier.size(24.dp), tint = Color.White.copy(.84f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleLarge,
                        color = Color.White, fontWeight = FontWeight.SemiBold)
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Color.White)
                }
            }
            Box(Modifier.size(120.dp, 90.dp), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Cloud, null, Modifier.offset(x = 24.dp, y = (-10).dp).size(70.dp),
                    tint = Color(0xFFAED8FF).copy(.52f))
                Icon(Icons.Rounded.Cloud, null, Modifier.offset(x = (-9).dp, y = 5.dp).size(86.dp),
                    tint = Color(0xFFEEF5FF))
                Icon(Icons.Rounded.AutoAwesome, null, Modifier.align(Alignment.TopStart).padding(top = 6.dp)
                    .size(22.dp), tint = Color(0xFFFFE7B7))
            }
        }
    }
}

private data class PanelMark(val color: Color, val icon: ImageVector? = null, val initials: String = "")

private fun panelMark(label: String): PanelMark {
    val name = label.filter(Char::isLetterOrDigit).replace('網', '网').replace('雲', '云').replace('盤', '盘')
    return when {
        "夸克" in name || "誇克" in name -> PanelMark(Color(0xFF427BFF), initials = "Q")
        name.startsWith("UC", ignoreCase = true) -> PanelMark(Color(0xFFFF7E29), initials = "UC")
        "百度" in name -> PanelMark(Color(0xFF516BFB), Icons.Rounded.Pets)
        "移动" in name || "移動" in name -> PanelMark(Color(0xFF16AFB5), Icons.Rounded.AllInclusive)
        "迅雷" in name -> PanelMark(Color(0xFF249AEF), Icons.Rounded.Bolt)
        "光鸭" in name || "光鴨" in name -> PanelMark(Color(0xFFFFAA2A), Icons.Rounded.LightMode)
        name.startsWith("123") || name.startsWith("115") -> PanelMark(
            if (name.startsWith("123")) Color(0xFF7360EE) else Color(0xFF3086E6), initials = name.take(3))
        "天翼" in name -> PanelMark(Color(0xFFE96B52), Icons.Rounded.FilterDrama)
        "阿里" in name -> PanelMark(Color(0xFF8061F4), Icons.Rounded.BubbleChart)
        "网盘" in name || "云盘" in name -> PanelMark(Color(0xFF487FE1), Icons.Rounded.Cloud)
        else -> PanelMark(Color(0xFF6582B7), Icons.Rounded.Folder)
    }
}

@Composable
private fun PanelCategory(label: String, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    val ink = MaterialTheme.colorScheme.onSurface
    val mark = remember(label) { panelMark(label) }
    val accent = mark.color
    val base = if (ink.luminance() > .5f) Color(0xFF1C1E26) else Color.White
    PressableCard(onClick, modifier, shape) {
        Column(
            Modifier.fillMaxWidth().background(base)
                .background(Brush.linearGradient(listOf(accent.copy(.14f), Color.Transparent)))
                .border(1.dp, ink.copy(.065f), shape)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(34.dp).background(accent, RoundedCornerShape(11.dp)).clearAndSetSemantics {},
                    contentAlignment = Alignment.Center) {
                    if (mark.icon != null) Icon(mark.icon, null, Modifier.size(22.dp), tint = Color.White)
                    else Text(mark.initials, color = Color.White, maxLines = 1, fontWeight = FontWeight.Black,
                        fontSize = when (mark.initials.length) { 1 -> 22.sp; 2 -> 15.sp; else -> 13.sp })
                }
                Spacer(Modifier.weight(1f))
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp),
                    tint = ink.copy(.45f))
            }
            Text(label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
