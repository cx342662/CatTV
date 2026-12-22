package com.github.avbox.osc.ui

import android.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.testing.TestApplication
import kotlin.math.abs
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "zh-rCN-sw800dp-w1200dp-h800dp-land-mdpi", application = TestApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TabletDetailFadeTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()

    @Test fun posterAndShadeFadeContinuouslyIntoBrightAndDarkEpisodeBackdrops() {
        val light = mutableStateOf(true)
        val whiteText = mutableStateOf(true)
        compose.setContent {
            Box(Modifier.fillMaxSize().background(if (light.value) ComposeColor.White else ComposeColor.Black)) {
                TabletDetailShade(whiteText.value)
                Box(Modifier.fillMaxWidth().height(560.dp)
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .detailArtworkFade(tablet = true, split = true, whiteText = whiteText.value)
                    .background(if (light.value) ComposeColor.Black else ComposeColor.White))
            }
        }
        for (bright in listOf(true, false)) for (white in listOf(true, false)) {
            compose.runOnIdle {
                light.value = bright
                whiteText.value = white
            }
            val image = compose.onRoot().captureToImage().asAndroidBitmap()
            for (x in listOf(20, image.width / 2, image.width - 20)) {
                fun red(row: Int) = Color.red(image.getPixel(x, row))
                assertTrue(if (bright) red(100) < 5 else red(100) > 250)
                assertTrue(if (white) red(560) <= 117 else red(560) >= 138)
                if (bright != white) assertTrue(if (bright) red(560) > 250 else red(560) < 5)
                for (y in 542..566) {
                    assertTrue("x=$x, y=$y: ${red(y)} to ${red(y + 1)}", abs(red(y) - red(y + 1)) <= 3)
                }
            }
        }
    }
}
