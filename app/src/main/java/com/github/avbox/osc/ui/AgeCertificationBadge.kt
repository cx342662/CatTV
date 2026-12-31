package com.github.avbox.osc.ui

import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.avbox.osc.util.AgeCert
import com.github.avbox.osc.util.KV

internal object AgeBadgeSettings {
    var mode by mutableStateOf(KV.get("age_rating_mode_mobile", "TW").let { if (it in listOf("US", "TW", "OFF")) it else "TW" })
        private set
    fun select(value: String) {
        if (KV.put("age_rating_mode_mobile", value)) mode = value
    }
}

internal fun ratingFallback(values: Map<String, String>, ageHint: Int?, genres: List<String>): Int? {
    val explicit18 = values.values.any { it.trim().uppercase() in setOf("18+", "18", "R18+", "R18", "限制級", "限制级") }
    val global = values.entries.firstNotNullOfOrNull { (region, raw) ->
        AgeCert.globalLevel(raw, region, raw.startsWith("TV-")).takeIf { it in 0..4 }
    }
    val level = if (explicit18) 4 else global ?: ageHint ?: genres.maxOfOrNull {
        when (it) {
            "恐怖" -> 3
            "犯罪", "悬疑", "惊悚", "动作", "战争" -> 2
            "真人秀", "真人实境秀", "家庭", "纪录片", "喜剧", "剧情", "Reality" -> 1
            else -> -1
        }
    }
    return level?.takeIf { it in 0..4 }
}

@Composable
internal fun AgeCertificationBadge(detail: com.github.avbox.osc.bean.TmdbDetail?, color: Color, modifier: Modifier = Modifier) {
    val mode = AgeBadgeSettings.mode
    if (mode == "OFF" || detail == null) return
    val values = detail.certifications.orEmpty()
    val us = values["US"]?.let { AgeCert.us(it, it.startsWith("TV-")) }
    val tw = AgeCert.tw(values["TW"])
    val direct = if (mode == "TW") tw != null else us != null
    val shape = RoundedCornerShape(3.dp)
    val inset = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
    val band = if (direct) null else ratingFallback(values, detail.ageHint, detail.genres)
    if (!direct && band == null) return
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (mode == "TW") {
            val label = tw ?: AgeCert.band(band ?: return) ?: return
            Row(Modifier.height(IntrinsicSize.Min).clip(shape)) {
                Box(Modifier.fillMaxHeight().background(Color(label[2].toLong(16))).then(inset),
                    contentAlignment = Alignment.Center) {
                    Text(label[0], color = Color.White, fontWeight = FontWeight.Bold,
                        fontSize = 10.sp, lineHeight = 13.sp, maxLines = 1)
                }
                Box(Modifier.fillMaxHeight().background(Color.White).then(inset),
                    contentAlignment = Alignment.Center) {
                    Text(label[1], color = Color(0xFF101010), fontWeight = FontWeight.Bold,
                        fontSize = 10.sp, lineHeight = 13.sp, maxLines = 1)
                }
            }
        } else {
            val label = us ?: if (band == 4) "18+" else listOf("G", "PG", "PG-13", "R", "NC-17")[band ?: return]
            Text(label, Modifier.border(0.7.dp, color, shape).then(inset), color = color,
                fontSize = 10.sp, lineHeight = 13.sp, maxLines = 1)
        }
    }
}
