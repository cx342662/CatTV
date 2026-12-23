package com.github.avbox.osc.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.TmdbSearchHit
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.components.SheetHostScaffold
import com.github.avbox.osc.ui.theme.AVBoxTypography
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-port-xhdpi", application = TestApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DetailContrastTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()
    private val show = TmdbSearchHit(285625, "tv", "小城良方", "小城良方", 2026, "")
    private fun label(id: Int) = compose.activity.getString(id)

    @Test fun whitePosterCaptionsOnLightTheme() = checkSheet(dark = false, whiteText = true)
    @Test fun blackPosterCaptionsOnDarkTheme() = checkSheet(dark = true, whiteText = false)

    @Test fun lightSources() = checkSources(lightColorScheme(), Color.White)
    @Test fun darkSources() = checkSources(darkColorScheme(), Color.Black)

    private fun checkSources(scheme: ColorScheme, inherited: Color) {
        val source = com.github.avbox.osc.bean.SourceBean().apply { key = "test"; name = "Sample 4K" }
        val model = com.github.avbox.osc.api.SearchSourcesState.Ui(listOf(source), emptySet())
        compose.setContent {
            MaterialTheme(colorScheme = scheme) {
                androidx.compose.runtime.CompositionLocalProvider(LocalContentColor provides inherited) {
                    SearchSourcePreferences(model, {}, {})
                }
            }
        }
        compose.waitForIdle()
        val bitmap = compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
        for (text in listOf(label(R.string.search_sources_menu), "Sample 4K")) {
            assertLegible(bitmap, compose.onNodeWithText(text, useUnmergedTree = true), text)
        }
    }

    private fun checkSheet(dark: Boolean, whiteText: Boolean) {
        val scheme = if (dark) darkColorScheme() else lightColorScheme()
        var caption: Color? = null
        var nestedScheme: ColorScheme? = null
        compose.setContent {
            MaterialTheme(colorScheme = scheme, typography = AVBoxTypography) {
                SheetHostScaffold {
                    Box(Modifier.fillMaxSize().background(if (whiteText) Color.DarkGray else Color.LightGray)) {
                        DetailPosterList(rememberLazyListState(), false, whiteText) {
                            item {
                                val ink = LocalContentColor.current
                                val child = MaterialTheme.colorScheme
                                SideEffect { caption = ink; nestedScheme = child }
                                Text("海报文字")
                            }
                        }
                        TitleMatchDialogContent("sample", show.title, show.year, show, true, { listOf(show) }, {}, {})
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(900)
        compose.waitForIdle()
        assertEquals(if (whiteText) Color.White else Color.Black, caption)
        val nested = requireNotNull(nestedScheme)
        assertEquals(scheme.onSurface, nested.onSurface)
        assertEquals(scheme.onSurfaceVariant, nested.onSurfaceVariant)
        assertEquals(scheme.onPrimaryContainer, nested.onPrimaryContainer)
        assertEquals(scheme.onSecondaryContainer, nested.onSecondaryContainer)
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        System.getenv("CATTV_UI_SCREENSHOT_DIR")?.let { dir ->
            File(File(dir).apply { mkdirs() }, if (dark) "match-dark.png" else "match-light.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        for (text in listOf(
            label(R.string.tablet_match_title), label(R.string.tablet_match_find),
            compose.activity.getString(R.string.tablet_match_selected, show.title), "TMDB #285625",
            label(R.string.tablet_match_auto), label(R.string.tablet_match_confirm),
        )) {
            assertLegible(bitmap, compose.onNodeWithText(text, substring = true, useUnmergedTree = true), text)
        }
        val title = compose.onNode(hasText(show.title) and hasAnyAncestor(isSelected()), useUnmergedTree = true)
        assertLegible(bitmap, title, "result")
        val field = compose.onNodeWithTag("match-query")
        assertLegible(bitmap, field, "input", skipLeadingIcon = true)
        field.performClick()
        assertLegible(compose.onRoot().captureToImage().asAndroidBitmap(), field, "focused input", skipLeadingIcon = true)
        field.performTextClearance()
        compose.onNodeWithText(label(R.string.tablet_match_confirm)).assertIsNotEnabled()
        val empty = compose.onRoot().captureToImage().asAndroidBitmap()
        assertLegible(empty, compose.onNodeWithText(label(R.string.tablet_match_hint), useUnmergedTree = true), "hint")
        assertLegible(empty, compose.onNodeWithText(label(R.string.tablet_match_confirm), useUnmergedTree = true), "disabled")
    }

    // Sample the rendered glyphs against the most frequent background pixel inside each text node.
    private fun assertLegible(bitmap: Bitmap, node: SemanticsNodeInteraction, name: String, skipLeadingIcon: Boolean = false) {
        val bounds = node.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val inset = if (skipLeadingIcon) (52 * compose.density.density).toInt() else 0
        val counts = mutableMapOf<Int, Int>()
        for (y in bounds.top.toInt() until bounds.bottom.toInt()) {
            for (x in bounds.left.toInt() + inset until bounds.right.toInt()) {
                val pixel = bitmap.getPixel(x, y)
                counts[pixel] = counts.getOrDefault(pixel, 0) + 1
            }
        }
        val background = Color(counts.maxBy { it.value }.key).luminance() + .05f
        val visible = counts.entries.sumOf { (argb, count) ->
            val ink = Color(argb).luminance() + .05f
            if (maxOf(ink, background) / minOf(ink, background) >= 4.5f) count else 0
        }
        assertTrue("$name had only $visible readable pixels", visible >= 12)
    }
}
