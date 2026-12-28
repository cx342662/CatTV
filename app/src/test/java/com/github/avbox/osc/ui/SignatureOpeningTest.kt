package com.github.avbox.osc.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.player.state.OpeningStyle
import com.github.avbox.osc.testing.TestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h760dp-xhdpi", application = TestApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SignatureOpeningTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()

    @Test fun samePosterMovesFromDetailToCenterAndExitsHorizontally() {
        val progress = mutableFloatStateOf(0f)
        val landscape = mutableStateOf(false)
        val cover = ColorPainter(Color.Red)
        compose.setContent {
            val width = if (landscape.value) 288.dp else 144.dp
            val height = if (landscape.value) 144.dp else 288.dp
            val edge = with(LocalDensity.current) { 144.dp.toPx() }
            Box(Modifier.size(width, height).testTag("stage").background(Color.Blue)) {
                Box(Modifier.fillMaxSize().discMotion({ progress.floatValue },
                    Rect(0f, 0f, edge, edge), cover, { 36f }))
            }
        }
        fun frame(t: Float, wide: Boolean) = run {
            compose.runOnIdle { progress.floatValue = t; landscape.value = wide }
            compose.onNodeWithTag("stage").captureToImage().asAndroidBitmap()
        }
        fun bounds(t: Float, wide: Boolean): Rect {
            val bitmap = frame(t, wide)
            var left = bitmap.width
            var right = 0
            var top = bitmap.height
            var bottom = 0
            for (x in 0 until bitmap.width step 2) for (y in 0 until bitmap.height step 2) {
                val pixel = bitmap.getPixel(x, y)
                if (android.graphics.Color.red(pixel) - android.graphics.Color.blue(pixel) > 120) {
                    left = minOf(left, x)
                    right = maxOf(right, x)
                    top = minOf(top, y)
                    bottom = maxOf(bottom, y)
                }
            }
            val edge = minOf(bitmap.width, bitmap.height).toFloat()
            return Rect(left / edge, top / edge, right / edge, bottom / edge)
        }
        val shrinking = bounds(.15f, false)
        assertEquals(.75f, shrinking.center.y, .03f)
        assertTrue(shrinking.width > .65f)
        val portrait = bounds(DiscHandoff, false)
        val rotated = bounds(DiscHandoff, true)
        assertEquals(1f, portrait.center.y, .02f)
        assertEquals(1f, rotated.center.x, .02f)
        assertEquals(.46f, portrait.width, .05f)
        assertEquals(portrait.width, rotated.width, .02f)
        val leaving = bounds(.82f, true)
        assertEquals(.50f, leaving.center.y, .02f)
        assertTrue(leaving.center.x in 0.25f..0.38f)
        assertEquals(rotated.width, leaving.width, .02f)
        val end = frame(1f, true)
        assertTrue(end.sameAs(frame(0f, true)))
    }

    @Test fun smallAndPortraitWindowsBothRevealTheOriginalVideo() {
        val selection = mutableStateOf(OpeningStyle.Cat)
        val progress = mutableFloatStateOf(0f)
        val video = Color(0xFF149791)
        compose.setContent {
            Column {
                listOf(248.dp to 118.dp, 210.dp to 408.dp).forEachIndexed { index, (w, h) ->
                    Box(Modifier.size(w, h).testTag(index.toString()).background(video)) {
                        Box(Modifier.fillMaxSize().filmMask(selection.value.id) { progress.floatValue }
                            .background(Color(0xFF402472)))
                    }
                }
            }
        }
        fun revealed(tag: Int): Float {
            val bitmap = compose.onNodeWithTag(tag.toString()).captureToImage().asAndroidBitmap()
            var sampled = 0
            var clear = 0
            for (x in 0 until bitmap.width step 5) for (y in 0 until bitmap.height step 5) {
                if (bitmap.getPixel(x, y) == 0xFF149791.toInt()) clear++
                sampled++
            }
            return clear.toFloat() / sampled
        }
        for (style in OpeningStyle.entries.filter { it.id in 8..12 || it.posterMotion }) {
            compose.runOnIdle { selection.value = style; progress.floatValue = 0f }
            for (i in 0..1) assertEquals(style.name, 0f, revealed(i), .001f)
            compose.runOnIdle { progress.floatValue = if (style == OpeningStyle.Disc) .77f else .43f }
            for (i in 0..1) {
                val fraction = revealed(i)
                val expected = if (style == OpeningStyle.Disc) 0.90f..0.996f else 0.04f..0.95f
                assertTrue("$style window $i: $fraction", fraction in expected)
            }
            compose.runOnIdle { progress.floatValue = 1f }
            for (i in 0..1) assertEquals(style.name, 1f, revealed(i), 0f)
        }
    }
}
