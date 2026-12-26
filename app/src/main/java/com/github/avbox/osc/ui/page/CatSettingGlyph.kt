package com.github.avbox.osc.ui.page

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

private val tiles = listOf(
    0xFF397BF6 to "M3 8L6 3L10 6H14L18 3L21 8V17Q21 21 17 21H7Q3 21 3 17Z M10 10L15 13L10 16Z",
    0xFFF04E5D to "M3 7H21V20H3Z M8 3L12 7L16 3 M7 12V15 M12 10V17 M17 12V15",
    0xFF10AA99 to "M3 5H21V19H3Z M3 10H21 M7 5L10 10 M14 5L17 10 M8 15H15",
    0xFF27B86B to "M5 4Q3 4 3 6V18Q3 20 5 20H19Q21 20 21 18V6Q21 4 19 4Z M10 8L16 12L10 16Z",
    0xFFEE8B28 to "M3 7H8 M13 7H21 M3 17H12 M17 17H21 M8 5H13V9H8Z M12 15H17V19H12Z",
    0xFFDA468F to "M3 5H21V19H3Z M6 11H9 M13 11H18 M6 15H13 M16 15H18",
    0xFF8654E7 to "M12 2Q5 10 5 14A7 7 0 1 0 19 14Q19 10 12 2Z M9 14Q9 17 12 17",
    0xFFE35499 to "M3 3H10V10H3Z M14 3H21V10H14Z M3 14H10V21H3Z M14 17H21 M17.5 14V21",
    0xFF4786E8 to "M4 10Q6 2 15 4L20 8 M20 4V9H15 M20 14Q18 22 9 20L4 16 M4 20V15H9",
    0xFF0BA6AE to "M2 8Q12 0 22 8 M5 12Q12 6 19 12 M8 16Q12 12 16 16 M11 20H13",
    0xFFE86C45 to "M3 6H21 M9 3H15 M6 6L7 21H17L18 6 M10 10V17 M14 10V17",
    0xFF6679D9 to "M8 5L2 12L8 19 M16 5L22 12L16 19 M14 3L10 21",
    0xFF708296 to "M12 2A10 10 0 1 1 11.99 2Z M12 11V17 M12 7V8",
    0xFF447CE8 to "M4 12H20",
    0xFF527CED to "M3 5H21V18H3Z M9 21H15 M7 13L10 10L13 13L17 9",
    0xFFEF9B27 to "M12 2L15 9L22 10L17 15L18 22L12 18L6 22L7 15L2 10L9 9Z",
    0xFF3983C8 to "M6 4H18Q21 4 21 7V14Q21 17 18 17H11L6 21V17Q3 17 3 14V7Q3 4 6 4Z M8 9H16 M8 13H13",
    0xFF20A79B to "M3 4H10V11H3Z M14 4H21V11H14Z M3 15H10V22H3Z M17.5 14L22 18.5L17.5 23L13 18.5Z",
    0xFF4B86E3 to "M4 9A8.5 8.5 0 1 1 4 15 M4 4V9H9 M12 7V17 M8.5 13.5L12 17L15.5 13.5",
    0xFF37AB69 to "M12 2L22 12L12 22L2 12Z M10 8.5V15.5L15.5 12Z",
    0xFF488BE9 to "M7 18H17.5A4.5 4.5 0 0 0 18 9A6.5 6.5 0 0 0 5.5 9.5A4.4 4.4 0 0 0 7 18Z M9 14H15"
)

@Composable
internal fun CatSettingGlyph(id: Int) {
    val (tone, data) = tiles[id]
    val path = remember(data) { PathParser().parsePathString(data).toPath() }
    Canvas(Modifier.size(32.dp).background(Color(tone), RoundedCornerShape(9.dp)).padding(5.dp)) {
        scale(size.width / 24f, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            drawPath(path, Color.White, style = Stroke(1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
