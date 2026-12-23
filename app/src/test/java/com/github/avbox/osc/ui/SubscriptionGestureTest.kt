package com.github.avbox.osc.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.R
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.page.ResourceRow
import com.github.avbox.osc.ui.page.SubscribeCard
import com.github.avbox.osc.ui.page.SubscribeSource
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = TestApplication::class)
class SubscriptionGestureTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()

    @Test fun longPressOpensEditableSubscription() {
        val editing = androidx.compose.runtime.mutableStateOf(false)
        compose.setContent {
            com.github.avbox.osc.ui.components.SheetHostScaffold {
                SubscribeCard(SubscribeSource("Demo", "https://example.org"), "", null, probing = false,
                    onRetest = {}, active = false, disabled = false, manageMode = false,
                    selected = false, onClick = { error("unexpected switch") },
                    onLongClick = { editing.value = true }, onCheckedChange = {})
                if (editing.value) com.github.avbox.osc.ui.page.AddSubscribeDialog(
                    localVm = null, pickerSurface = { it }, initialIcon = null, onPython = null, title = "Edit subscription", urlSupportingText = "",
                    initialName = "Demo", initialUrl = "https://example.org", onDismiss = { editing.value = false },
                    onDelete = {}, onSave = { _, _, _ -> }, onPickFile = {})
            }
        }
        compose.onNodeWithText("Demo").performTouchInput { longClick() }
        compose.onNodeWithText("Edit subscription").assertIsDisplayed()
        compose.onAllNodes(hasSetTextAction())[0].performTextReplacement("Updated")
        compose.onNodeWithText("Updated").assertExists()
    }

    @Test fun interfaceLongPressEditsWithoutSwitching() {
        var edits = 0
        var switches = 0
        compose.setContent {
            ResourceRow("Demo", false, "21 ms", null, edit = { edits++ }, small = false) { switches++ }
        }
        val row = compose.onNodeWithText("Demo")
        row.performTouchInput { longClick() }
        compose.runOnIdle {
            assertEquals(1, edits)
            assertEquals(0, switches)
        }
        row.performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, switches) }
    }

    @Test fun probeTextAlsoAcceptsLongPress() {
        var edits = 0
        compose.setContent {
            SubscribeCard(SubscribeSource("Demo", "https://example.org"), "", null, probing = true,
                onRetest = { error("unexpected retest") }, active = false, disabled = false, manageMode = false,
                selected = false, onClick = { error("unexpected switch") }, onLongClick = { edits++ },
                onCheckedChange = {})
        }
        compose.onNodeWithText(compose.activity.getString(R.string.config_probe_loading))
            .performTouchInput { longClick() }
        compose.runOnIdle { assertEquals(1, edits) }
    }
}
