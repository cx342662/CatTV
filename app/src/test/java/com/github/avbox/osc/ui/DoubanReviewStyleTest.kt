package com.github.avbox.osc.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.bean.DoubanReview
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
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h280dp-xxhdpi", application = TestApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DoubanReviewStyleTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()

    @Test fun posterTextControlsCardContrast() {
        val white = mutableStateOf(true)
        val dark = mutableStateOf(false)
        val short = DoubanReview("小林", "2026-12-12", "23", 4, "", "喜欢结尾那个长镜头。", null)
        val long = short.copy(author = "南风", title = "光影里的日常", stars = 5, text = "雨刚停，站台上的人都走了，只剩下屋檐滴水的声音。")
        val unrated = short.copy(author = "光年", stars = null, text = "画面很美。")
        var opened: DoubanReview? = null
        compose.setContent {
            MaterialTheme(colorScheme = if (dark.value) darkColorScheme() else lightColorScheme(), typography = AVBoxTypography) {
                Box(Modifier.fillMaxSize().background(if (white.value) Color(0xFF370405) else Color(0xFFF7DEDA))) {
                    DetailPosterList(rememberLazyListState(), false, white.value) {
                        item { ReviewCards(listOf(short, long, unrated)) { opened = it } }
                    }
                }
            }
        }
        fun capture(name: String) {
            val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
            val file = File("build/cattv-preview/$name.png")
            file.parentFile.mkdirs()
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val pixel = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
            assertTrue(name, if (white.value) android.graphics.Color.green(pixel) < 100 else android.graphics.Color.green(pixel) > 170)
        }
        compose.onNodeWithText(short.text).assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(short, opened) }
        capture("lightTheme-whiteText")
        compose.runOnIdle { dark.value = true }
        capture("darkTheme-whiteText")
        compose.onNode(hasScrollToIndexAction() and hasParent(hasScrollToIndexAction())).performScrollToIndex(1)
        compose.onNodeWithText(long.title).assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(long, opened); white.value = false }
        capture("darkTheme-blackText")
        compose.runOnIdle { dark.value = false }
        capture("lightTheme-blackText")
        compose.onNode(hasScrollToIndexAction() and hasParent(hasScrollToIndexAction())).performScrollToIndex(2)
        compose.onNodeWithText(unrated.text).assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(unrated, opened) }
        capture("unrated")
    }
}
