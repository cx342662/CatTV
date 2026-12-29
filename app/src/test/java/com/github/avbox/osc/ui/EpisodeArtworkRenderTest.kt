package com.github.avbox.osc.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.asImage
import com.github.avbox.osc.testing.TestApplication
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = TestApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EpisodeArtworkRenderTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()

    @Test fun lateHeroImageReplacesMissingMovieArtwork() {
        val entry = DetailEntryPreview(null)
        val poster = Bitmap.createBitmap(24, 36, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.MAGENTA)
        }.asImage()
        compose.setContent {
            CompositionLocalProvider(LocalDetailEntry provides entry) {
                Box(Modifier.size(160.dp, 90.dp).testTag("movie")) {
                    EpisodeThumbnail(null, "file:///missing-movie-cover.jpg", null, 160.dp)
                }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { entry.displayed(poster) }
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        val node = compose.onNodeWithTag("movie")
        compose.waitUntil(timeoutMillis = 3000) {
            val card = node.captureToImage().asAndroidBitmap()
            card.getPixel(card.width / 2, card.height / 2) == Color.MAGENTA
        }
        assertEquals(poster, entry.image)
    }
}
