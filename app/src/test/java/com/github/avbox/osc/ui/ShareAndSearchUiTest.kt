package com.github.avbox.osc.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.ShareRow
import com.github.avbox.osc.bean.ShareStatus
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.components.SearchFieldContent
import com.github.avbox.osc.ui.theme.AVBoxTypography
import com.github.avbox.osc.ui.theme.DefaultPaletteStyle
import com.materialkolor.dynamicColorScheme
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h760dp-xhdpi", application = TestApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShareAndSearchUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()
    private fun text(id: Int) = compose.onNodeWithText(compose.activity.getString(id))

    private fun capture(name: String) {
        val dest = System.getenv("CATTV_UI_SCREENSHOT_DIR") ?: return
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        File(dest, name + ".png").outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test fun exactEmptyActionAndChipChangeMode() {
        val exact = mutableStateOf(true)
        val running = mutableStateOf(true)
        compose.setContent {
            val colors = dynamicColorScheme(seedColor = androidx.compose.ui.graphics.Color(0xFF515E8E), isDark = false, style = DefaultPaletteStyle)
            MaterialTheme(colorScheme = colors, typography = AVBoxTypography) {
                Surface(Modifier.fillMaxSize(), color = colors.surfaceContainerLow) {
                    Column(Modifier.padding(16.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SearchFieldContent(
                                query = "新聊斋", onQueryChange = {}, onSearch = {}, modifier = Modifier.weight(1f),
                                hint = androidx.compose.ui.res.stringResource(R.string.search_field_hint),
                                surface = Modifier.background(colors.surfaceContainerHigh, CircleShape), trailing = null,
                            )
                            SearchModeButton(exact.value) { exact.value = it }
                        }
                        if (exact.value) NoExactResults("新聊斋", 5, 0.dp, running.value) { exact.value = false }
                    }
                }
            }
        }
        text(R.string.search_mode_exact).assertIsDisplayed()
        compose.onNodeWithText(compose.activity.getString(R.string.search_checking_exact, "新聊斋")).assertIsDisplayed()
        compose.onNodeWithText(compose.activity.getString(R.string.search_show_broad_results, 5)).assertIsDisplayed()
        compose.runOnIdle { running.value = false }
        capture("search-mode")
        compose.onNodeWithText(compose.activity.getString(R.string.search_show_broad_results, 5)).performClick()
        text(R.string.search_mode_broad).assertIsDisplayed().performClick()
        text(R.string.search_mode_exact).assertIsDisplayed()
    }

    @Test fun inputRejectsUnknownLinksAndRecognizesMoreThanOneProvider() {
        var size = 0
        compose.setContent {
            MaterialTheme { ShareCheckPanel(emptyList(), emptyList(), {}, { size = it.size }, {}) }
        }
        val field = compose.onNode(hasSetTextAction())
        field.performTextInput("https://example.org/video")
        text(R.string.share_check_start).performClick()
        text(R.string.share_check_invalid).assertIsDisplayed()
        field.performTextReplacement("https://pan.quark.cn/s/abcd https://www.alipan.com/s/efgh")
        text(R.string.share_check_start).performClick()
        compose.runOnIdle { assertEquals(2, size) }
    }

    @Test fun rowsRemainReadableAndSupportIndividualRetry() {
        val entries = ShareCandidates.manual("https://pan.quark.cn/s/abc123 https://www.alipan.com/s/def456 https://115.com/s/xyz789")
        val rows = entries.zip(listOf(ShareStatus.REACHABLE, ShareStatus.PASSWORD, ShareStatus.EXPIRED)) { e, s -> ShareRow(e, s) }
        var retried = ""
        compose.setContent {
            val colors = dynamicColorScheme(seedColor = androidx.compose.ui.graphics.Color(0xFF515E8E), isDark = false, style = DefaultPaletteStyle)
            MaterialTheme(colorScheme = colors, typography = AVBoxTypography) {
                Surface(Modifier.fillMaxSize(), color = colors.surfaceContainerLow) {
                    ShareCheckPanel(entries, rows, {}, {}, { retried = it.link.code })
                }
            }
        }
        text(R.string.share_check_reachable).assertIsDisplayed()
        text(R.string.share_check_password).assertIsDisplayed()
        text(R.string.share_check_expired).assertIsDisplayed()
        capture("share-check")
        compose.onAllNodesWithText(compose.activity.getString(R.string.common_retry))[1].performClick()
        compose.runOnIdle { assertEquals("xyz789", retried) }
    }
}
