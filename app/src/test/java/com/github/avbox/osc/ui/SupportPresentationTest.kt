package com.github.avbox.osc.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.player.state.ParamsChoice
import com.github.avbox.osc.player.state.SelectDialogState
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.components.LocalCardPreviewMode
import com.github.avbox.osc.ui.components.localCardPreviewVideos
import com.github.avbox.osc.ui.player.PlayerAspectPanel
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w420dp-h933dp-xxhdpi", application = TestApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SupportPresentationTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()

    private fun capture(name: String) {
        val file = File("build/cattv-preview/$name.png")
        file.parentFile.mkdirs()
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun supportZoom() {
        compose.setContent { MaterialTheme {
            com.github.avbox.osc.ui.page.SupportPage(com.github.avbox.osc.R.drawable.cattv_wechat_support) {}
        } }
        compose.onNodeWithText("支持 CatTV").assertExists()
        capture("support")
        compose.onNodeWithContentDescription("微信赞赏码").performClick()
        compose.onNodeWithText("缩小").assertExists().performClick()
        compose.onNodeWithText("支持 CatTV").assertExists()
    }

    @Test fun comments() {
        for (kind in listOf("reviews", "interests")) {
            val sample = File("build/review-samples/$kind.json")
            if (sample.exists()) {
                val parsed = com.github.avbox.osc.api.parseReviews(sample.readText(), kind == "reviews")
                assertEquals(10, parsed.size)
                check(parsed.all { it.author.isNotBlank() && it.date.isNotBlank() })
            }
        }
        val rows = com.github.avbox.osc.api.parseReviews("""
            {"interests":[{"user":{"name":"小林"},"rating":{"value":4,"max":5},"create_time":"2026-12-15","comment":"示例短评","vote_count":23},{"comment":null}]}""", false)
        assertEquals(4, rows.single().stars)
        assertEquals("23", rows.single().votes)
        assertEquals("小林", rows.single().author)
        assertEquals(0, com.github.avbox.osc.api.parseReviews("{}", true).size)
        val reviews = com.github.avbox.osc.api.parseReviews("""
            {"reviews":[{"user":{"name":"南风"},"rating":{"value":5,"max":5},"create_time":"2026-12-15","title":"光影里的日常","id":"123","useful_count":39,"abstract":"示例影评 · 最喜欢片尾的长镜头。雨刚停，站台上的人都走了，只剩下屋檐滴水的声音。"}]}""", true)
        assertEquals("光影里的日常", reviews.single().title)
        assertEquals("https://movie.douban.com/review/123/", reviews.single().link)
        compose.setContent { MaterialTheme(colorScheme = androidx.compose.material3.darkColorScheme()) {
            androidx.compose.material3.Surface { ReviewCards(reviews + rows) {} }
        } }
        capture("reviews")
    }

    @Test @Config(qualifiers = "zh-rCN-w960dp-h540dp-land-television-mdpi")
    fun tvFocus() {
        compose.setContent { MaterialTheme(colorScheme = androidx.compose.material3.darkColorScheme()) {
            com.github.avbox.osc.ui.page.SupportPage(com.github.avbox.osc.R.drawable.cattv_wechat_support) {}
        } }
        val code = compose.onNodeWithContentDescription("微信赞赏码")
        code.assertIsFocused()
        capture("tv")
        code.performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionCenter) }
        compose.onNodeWithText("缩小").assertExists()
    }

    @Test @Config(qualifiers = "zh-rCN-w1024dp-h768dp-land-mdpi")
    fun tablet() {
        compose.setContent { MaterialTheme {
            com.github.avbox.osc.ui.page.SupportPage(com.github.avbox.osc.R.drawable.cattv_wechat_support) {}
        } }
        compose.onNodeWithText("微信扫码，自愿赞赏").assertIsDisplayed()
        capture("tablet")
    }

    @Test fun statement() {
        var accepted = false
        compose.setContent { MaterialTheme {
            com.github.avbox.osc.ui.page.DisclaimerDialog(required = true) { accepted = true }
        } }
        compose.onNodeWithText("6. 使用责任").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("确定").performClick()
        assertEquals(true, accepted)
    }

    private fun checkHeader(name: String, dark: Boolean) {
        compose.setContent {
            MaterialTheme(colorScheme = if (dark) androidx.compose.material3.darkColorScheme() else androidx.compose.material3.lightColorScheme()) {
                androidx.compose.material3.Surface {
                    com.github.avbox.osc.ui.page.CatSettingsHub("1.4.8 (290)", 0.dp, 0.dp) { _, _ -> }
                }
            }
        }
        val entry = compose.onNodeWithText("赞赏").assertIsDisplayed().assertHasClickAction()
        capture(name)
        entry.performClick()
        compose.onNodeWithContentDescription("微信赞赏码").assertIsDisplayed()
        compose.onNodeWithText("微信扫码，自愿赞赏").assertExists()
    }

    @Test fun supportAtTopOfSettings() = checkHeader("support-header", false)

    @Test @Config(qualifiers = "zh-rCN-w1024dp-h768dp-land-mdpi")
    fun supportOnTablet() = checkHeader("support-header-tablet", true)

    @Test fun packagedEntry() {
        compose.setContent { MaterialTheme { com.github.avbox.osc.ui.page.SupportEntry() } }
        compose.onNodeWithText("支持开发").performClick()
        compose.onNodeWithText("支持 CatTV").assertExists()
    }
}
