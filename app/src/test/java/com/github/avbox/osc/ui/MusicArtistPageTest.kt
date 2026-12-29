package com.github.avbox.osc.ui

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.R
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.theme.AVBoxTypography
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(
    sdk = [35], application = TestApplication::class, qualifiers = "zh-rCN-w360dp-h800dp-port-xhdpi",
    shadows = [DetailDefaults::class], instrumentedPackages = ["com.github.avbox.osc.util"],
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MusicArtistPageTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()

    private val tracks = listOf(
        "晨雾邮局 - 海边手记", "纸上潮汐 - 海边手记", "港口的猫 - 蓝色清晨",
        "半格月光 - 入夜以后", "借一盏渔火 - 入夜以后", "南岸来信 - 岛屿之间",
    )
    private var selected by mutableIntStateOf(1)
    private var line by mutableIntStateOf(0)
    private var collected by mutableStateOf(false)
    private var loading by mutableStateOf(false)
    private var played = false
    private var cast = false
    private var closed = false

    private fun render(lines: List<String> = emptyList()) {
        compose.setContent {
            MaterialTheme(typography = AVBoxTypography) {
                MusicArtistPage(
                    artist = "林序", artwork = "",
                    bio = "独立唱作人。用木吉他和旅行途中的录音，写下海边的日常。",
                    tracks = tracks, currentIndex = selected, collected = collected,
                    onBack = { closed = true }, onPlay = { played = true }, onSelect = { selected = it },
                    onToggleCollect = { collected = !collected }, onCast = { cast = true },
                    lines = lines, lineIndex = line, onLine = { line = it },
                    loading = loading, playing = true, artworkPreview = painterResource(R.drawable.card_sample_p6),
                )
            }
        }
        compose.waitForIdle()
    }

    private fun button(res: Int) = compose.onNodeWithContentDescription(compose.activity.getString(res))

    @Test fun artistPageShowsTracksAndRoutesPlaybackActions() {
        render()
        compose.onNodeWithText("林序").assertIsDisplayed()
        compose.onNodeWithText("纸上潮汐").assertIsDisplayed().assertIsSelected()
        System.getenv("CATTV_UI_SCREENSHOT_DIR")?.let { directory ->
            val image = compose.onRoot().captureToImage().asAndroidBitmap()
            File(directory, "music-artist-detail.png").apply { parentFile?.mkdirs() }.outputStream().use {
                assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        compose.onNodeWithText(compose.activity.getString(R.string.common_play)).performClick()
        button(R.string.common_collect).performClick()
        button(R.string.detail_uncollect).assertIsDisplayed()
        button(R.string.common_cast).performClick()
        compose.onNodeWithText("晨雾邮局").performClick()
        compose.runOnIdle {
            assertTrue(played && cast && collected)
            assertEquals(0, selected)
        }
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h640dp-port-xhdpi")
    fun searchAndReverseUseOriginalIndicesOnSmallPhones() {
        render(listOf("无损", "标准"))
        compose.onNodeWithText("标准").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, line) }
        button(R.string.detail_order_desc).performClick()
        compose.onNodeWithText("南岸来信").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(tracks.lastIndex, selected) }
        button(R.string.common_search).performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("入夜以后")
        compose.onNodeWithText("南岸来信").assertDoesNotExist()
        compose.onNodeWithText("半格月光").performClick()
        compose.runOnIdle { assertEquals(3, selected) }
        button(R.string.common_back).performClick()
        button(R.string.common_search).assertIsDisplayed()
        compose.runOnIdle { assertTrue(!closed) }
    }

    @Test fun loadingDoesNotExposeStaleTracksAndBackStillWorks() {
        loading = true
        render()
        compose.onNodeWithText("晨雾邮局").assertDoesNotExist()
        button(R.string.common_back).assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(closed) }
    }
}
