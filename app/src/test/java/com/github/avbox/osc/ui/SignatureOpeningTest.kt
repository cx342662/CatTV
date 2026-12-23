package com.github.avbox.osc.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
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
        for (style in OpeningStyle.entries.filter { it.id in 8..12 }) {
            compose.runOnIdle { selection.value = style; progress.floatValue = 0f }
            for (i in 0..1) assertEquals(style.name, 0f, revealed(i), .001f)
            compose.runOnIdle { progress.floatValue = .43f }
            for (i in 0..1) {
                val fraction = revealed(i)
                assertTrue("$style window $i: $fraction", fraction in 0.04f..0.95f)
            }
            compose.runOnIdle { progress.floatValue = 1f }
            for (i in 0..1) assertEquals(style.name, 1f, revealed(i), 0f)
        }
    }
}
