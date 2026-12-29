package com.github.avbox.osc.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.asAndroidBitmap
import com.github.avbox.osc.ui.page.CatSettingsHub
import com.github.avbox.osc.ui.page.UpdatePanel
import com.github.avbox.osc.ui.components.SettingsGroup
import com.github.avbox.osc.ui.theme.*
import com.github.avbox.osc.util.UpdateChecks
import com.github.avbox.osc.util.CatTvUpdater
import com.github.avbox.osc.util.UpdateTransfer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.R
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.page.CinemaLayoutDraft
import com.github.avbox.osc.ui.page.DragSortRow
import com.github.avbox.osc.ui.player.CinemaAction
import com.github.avbox.osc.ui.player.cinemaRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h760dp-xhdpi", application = TestApplication::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class ControlSortingTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()

    private fun capture(name: String) {
        val dir = System.getenv("CATTV_UI_SCREENSHOT_DIR") ?: return
        compose.waitForIdle()
        java.io.File(dir, "$name.png").outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test fun updatePageFollowsThemeAndPersistsChannel() {
        val app = compose.activity.applicationContext
        val next = !UpdateChecks(app).preview
        val dark = mutableStateOf(false)
        compose.setContent {
            val colors = com.materialkolor.dynamicColorScheme(seedColor = androidx.compose.ui.graphics.Color(0xFF008577),
                isDark = dark.value, style = DefaultPaletteStyle)
            androidx.compose.material3.MaterialTheme(if (dark.value) colors.toPureBlack() else colors,
                typography = AVBoxTypography) {
                Surface { CatSettingsHub("Test", 0.dp, 0.dp) { _, _ -> error("unexpected section") } }
            }
        }
        compose.onNodeWithText(app.getString(R.string.upd_title)).performScrollTo().performClick()
        compose.onNodeWithText(app.getString(R.string.upd_check)).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.upd_off)).assertIsDisplayed()
        capture("updates-light")
        compose.onNodeWithText(app.getString(R.string.upd_channel)).performClick()
        val choice = app.getString(if (next) R.string.upd_beta else R.string.upd_stable)
        compose.onNode(hasText(choice) and hasAnyAncestor(isPopup())).performClick()
        compose.onNodeWithText(choice).assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(next, UpdateChecks(app).preview)
            dark.value = true
        }
        capture("updates-dark")
        compose.onNodeWithText(app.getString(R.string.upd_auto)).assertIsDisplayed()
        app.getSharedPreferences("mobile_updates", 0).edit().clear().commit()
    }

    @Test fun startupChangelogAppearsOnceAndDoesNotEnableAutomaticChecks() {
        val app = compose.activity
        val checks = UpdateChecks(app)
        val active = mutableStateOf(true)
        compose.setContent {
            if (active.value) com.github.avbox.osc.ui.page.StartupUpdatePrompt()
        }
        compose.onNodeWithText(app.getString(R.string.release_log_versions)).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.common_done)).performClick()
        compose.runOnIdle { active.value = false }
        compose.runOnIdle { active.value = true }
        compose.onNode(isDialog()).assertDoesNotExist()
        assertEquals(false, UpdateChecks(app).needsChangelog())
        assertEquals(false, checks.automatic)
    }

    @Test fun cachedBackgroundOfferIsOnlyPromptedOncePerApk() {
        val checks = UpdateChecks(compose.activity)
        val info = CatTvUpdater.UpdateInfo("1.4.6",
            "https://github.com/cx342662/CatTV/releases/download/v1.4.6/cattv.apk", "aa".repeat(32), 80123123L)
        kotlinx.coroutines.runBlocking { checks.check { info } }
        assertNull(checks.pendingOffer())
        checks.setAutomatic(true)
        assertEquals(info, checks.pendingOffer())
        checks.markOffered(info)
        assertNull(UpdateChecks(compose.activity).pendingOffer())
        val newer = info.copy(versionName = "1.4.7", assetUrl = info.assetUrl.replace("1.4.6", "1.4.7"))
        kotlinx.coroutines.runBlocking { checks.check { newer } }
        assertEquals(newer, checks.pendingOffer())
    }

    @Test fun installedChangelogWorksOfflineFromTheUpdatePage() {
        val app = compose.activity
        compose.setContent {
            androidx.compose.material3.MaterialTheme {
                Surface { CatSettingsHub("Test", 0.dp, 0.dp) { _, _ -> error("wrong page") } }
            }
        }
        compose.onNodeWithText(app.getString(R.string.upd_title)).performScrollTo().performClick()
        compose.onNodeWithText(app.getString(R.string.release_log_title)).performScrollTo().performClick()
        val log = hasAnyAncestor(isDialog())
        compose.onNode(log and hasText(app.getString(R.string.release_log_versions))).assertIsDisplayed()
        val runtime = compose.onNodeWithText(app.getString(R.string.release_log_node))
        if (com.github.avbox.osc.BuildConfig.BUNDLED_NODE) runtime.assertIsDisplayed() else runtime.assertDoesNotExist()
        val first = app.resources.getStringArray(R.array.release_log_features).first()
        compose.onNodeWithText(first).assertIsDisplayed()
        System.getenv("CATTV_UI_SCREENSHOT_DIR")?.let { dir ->
            java.io.File(dir, "changelog.png").outputStream().use {
                compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
                    .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        val last = app.resources.getStringArray(R.array.release_log_fixes).last()
        compose.onNodeWithText(last).performScrollTo().assertIsDisplayed()
        compose.onNode(log and hasText(app.getString(R.string.common_done))).performClick()
        compose.onNode(isDialog()).assertDoesNotExist()
        compose.onNodeWithText(app.getString(R.string.upd_check)).assertExists()
    }

    @Test fun reopeningSettingsShowsTheCachedBuildAndOnePrimaryAction() {
        val app = compose.activity
        val checks = UpdateChecks(app)
        val info = CatTvUpdater.UpdateInfo("1.4.4",
            "https://github.com/cx342662/CatTV/releases/download/test/CatTV-1.4.4-243-ARM64-Test.apk",
            "aa".repeat(32), 80123123L, "示例更新说明", preview = true, buildNumber = 243)
        kotlinx.coroutines.runBlocking { checks.check { info } }
        compose.setContent {
            val colors = com.materialkolor.dynamicColorScheme(seedColor = androidx.compose.ui.graphics.Color(0xFF586897),
                isDark = false, style = DefaultPaletteStyle)
            androidx.compose.material3.MaterialTheme(colors, typography = AVBoxTypography) {
                Surface(color = colors.surfaceContainer) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(app.getString(R.string.upd_title), style = AVBoxTypography.headlineSmall)
                        com.github.avbox.osc.ui.page.AppUpdateScreen { _, index -> listOf(675L, 321L, 412L)[index] }
                    }
                }
            }
        }
        compose.onNodeWithText(app.getString(R.string.upd_now)).assertIsDisplayed()
        compose.onNodeWithContentDescription(app.getString(R.string.upd_check)).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.upd_check)).assertDoesNotExist()
        compose.onNodeWithText(app.getString(R.string.upd_fastest), useUnmergedTree = true).assertExists()
        capture("updates-full")
        app.getSharedPreferences("mobile_updates", 0).edit().clear().commit()
    }

    @Test fun releasePanelPicksFastestSuccessfulRouteAndTracksBackgroundProgress() {
        val app = compose.activity
        val info = CatTvUpdater.UpdateInfo("1.4.5",
            "https://github.com/cx342662/CatTV/releases/download/v1.4.5/cattv.apk",
            "aa".repeat(32), 80123123L, "示例更新说明")
        val active = mutableStateOf<UpdateTransfer?>(null)
        val calls = mutableListOf<Int>()
        compose.setContent {
            val colors = com.materialkolor.dynamicColorScheme(seedColor = androidx.compose.ui.graphics.Color(0xFF008577),
                isDark = true, style = DefaultPaletteStyle)
            androidx.compose.material3.MaterialTheme(colors, typography = AVBoxTypography) {
                Surface {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                        SettingsGroup(app.getString(R.string.upd_title)) {
                            UpdatePanel(info, active.value) { _, index ->
                                calls += index
                                when (index) {
                                    0 -> 321L
                                    1 -> error("blocked")
                                    else -> 142L
                                }
                            }
                        }
                    }
                }
            }
        }
        compose.onNodeWithText(app.getString(R.string.upd_unavailable), useUnmergedTree = true).assertExists()
        val rec = compose.onNodeWithText(app.getString(R.string.upd_fastest), useUnmergedTree = true)
        rec.assertExists()
        val host = compose.onNodeWithText("gh-proxy.org", useUnmergedTree = true)
        assertEquals(host.fetchSemanticsNode().parent?.id, rec.fetchSemanticsNode().parent?.id)
        capture("updates-offer")
        compose.onNodeWithText(app.getString(R.string.upd_retest)).performClick()
        compose.runOnIdle {
            assertEquals(6, calls.size)
            active.value = UpdateTransfer(info, 2, CatTvUpdater.lines(info)[2], 43)
        }
        compose.onNodeWithText(app.getString(R.string.settings_update_download_progress, 43)).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.upd_now)).assertDoesNotExist()
        capture("updates-download")
    }

    @Test fun resourcesOfferEmbyWithoutMyDrives() {
        val app = compose.activity.applicationContext
        var opened = 0
        compose.setContent {
            Surface { CatSettingsHub("Test", 0.dp, 0.dp, openEmby = { opened++ }) { _, _ -> error("wrong section") } }
        }
        compose.onNodeWithText("我的网盘").assertDoesNotExist()
        compose.onNodeWithText(app.getString(R.string.media_server)).performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, opened) }
        compose.onNode(hasSetTextAction()).performTextReplacement("AList")
        compose.onNodeWithText("未找到相关设置").assertIsDisplayed()
    }

    @Test fun personalizationOpensIconLibraryWithSeparateCacheControl() {
        val app = compose.activity.applicationContext
        val feed = java.io.File(app.filesDir, "icon-feed.json")
        feed.writeText("""{"icons":[{"name":"Test","url":"http://127.0.0.1:1/test.png"}]}""")
        app.getSharedPreferences("icon-feed", 0).edit().putLong("checked", System.currentTimeMillis()).commit()
        compose.setContent {
            Surface { CatSettingsHub("Test", 0.dp, 0.dp) { _, _ -> error("unexpected settings section") } }
        }
        val title = app.getString(R.string.sub_icon_library)
        compose.onNodeWithText(title).performScrollTo().performClick()
        compose.onNodeWithText(app.getString(R.string.icon_search)).assertIsDisplayed()
        capture("icons-settings")
        compose.onNodeWithText(app.getString(R.string.icon_cache_clear)).performClick()
        compose.onNodeWithText(app.getString(R.string.icon_cache_note)).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.common_cancel)).performClick()
        assertEquals(true, feed.exists())
    }

    @Test fun dragAcrossDockCommitsOnceAndCancelPreservesPreviousOrder() {
        val order = mutableStateOf(listOf(0, 1, 4, 2, 3))
        var saves = 0
        var selected = -1
        compose.setContent {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                DragSortRow(order.value, Modifier.fillMaxWidth().height(60.dp).testTag("dock"), onMove = { from, to ->
                    saves++
                    order.value = order.value.toMutableList().apply { add(to, removeAt(from)) }
                }, onPick = { selected = it }) {
                    Text(it.toString(), Modifier.fillMaxSize().clickable { selected = it })
                }
                Spacer(Modifier.height(1200.dp))
            }
        }
        val dock = compose.onNodeWithTag("dock")
        dock.performTouchInput { swipe(centerLeft.copy(x = width * .1f), centerRight.copy(x = width * .92f), 450) }
        compose.runOnIdle {
            assertEquals(1, saves)
            assertEquals(0, selected)
            assertEquals(listOf(1, 4, 2, 3, 0), order.value)
        }
        dock.performTouchInput {
            down(center)
            moveTo(centerLeft)
            cancel()
        }
        compose.runOnIdle {
            assertEquals(1, saves)
            assertEquals(listOf(1, 4, 2, 3, 0), order.value)
        }
        dock.performTouchInput { swipe(centerRight.copy(x = width * .9f), centerLeft.copy(x = width * .1f), 450) }
        compose.runOnIdle { assertEquals(listOf(0, 1, 4, 2, 3), order.value) }
    }

    @Test fun playerPreviewReordersBeforeSaving() {
        var result: String? = null
        compose.setContent { Surface { CinemaLayoutDraft("", {}) { result = it } } }
        capture("cinema-controls")
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.common_cast)).performTouchInput {
            swipe(center, center.copy(x = center.x + width * 16f), 440)
        }
        compose.runOnIdle { assertNull(result) }
        compose.onNodeWithText(compose.activity.getString(R.string.common_save)).performClick()
        assertEquals(CinemaAction.Cast, cinemaRows(requireNotNull(result))[0].last())
    }

    @Test fun playerHandleCanCrossIntoAnEmptyRow() {
        val initial = "Cast||Pip,Danmu,Subtitle,Audio,Video,Speed,Timer,Episodes,More"
        var result: String? = null
        compose.setContent { CinemaLayoutDraft(initial, {}) { result = it } }
        val title = compose.activity.getString(R.string.common_cast)
        val handle = compose.activity.getString(R.string.discovery_drag, title)
        compose.onNodeWithContentDescription(handle).performTouchInput {
            swipe(center, center.copy(y = center.y + height * 1.25f), 460)
        }
        compose.runOnIdle { assertNull(result) }
        compose.onNodeWithText(compose.activity.getString(R.string.common_save)).performClick()
        val rows = cinemaRows(requireNotNull(result))
        assertEquals(emptyList<CinemaAction>(), rows[0])
        assertEquals(listOf(CinemaAction.Cast), rows[1])
        assertEquals(9, rows[2].size)
    }
}
