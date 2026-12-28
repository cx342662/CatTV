package com.github.avbox.osc.ui.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.down
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.up
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.ComposeTestActivity
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = TestApplication::class)
class SheetButtonHoldTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()

    @Test
    fun refreshingCallbacksKeepsHoldUntilRelease() {
        val revision = mutableStateOf(1)
        val presses = mutableListOf<Pair<Int, Boolean>>()
        val taps = mutableListOf<Int>()
        compose.setContent {
            val current = revision.value
            SheetButton(
                text = "Compare",
                onClick = { taps += current },
                onPressChange = { presses += current to it },
                modifier = Modifier.testTag("compare"),
            )
        }
        val button = compose.onNodeWithTag("compare")
        button.performTouchInput { down(center) }
        compose.runOnIdle { revision.value = 2 }
        compose.runOnIdle { assertEquals(listOf(1 to true), presses) }
        button.performTouchInput { up() }
        compose.runOnIdle {
            assertEquals(listOf(1 to true, 2 to false), presses)
            assertEquals(listOf(2), taps)
        }
    }

    @Test
    fun removingButtonReleasesHoldWithoutTap() {
        val visible = mutableStateOf(true)
        val presses = mutableListOf<Boolean>()
        var taps = 0
        compose.setContent {
            Box(Modifier.fillMaxSize()) {
                if (visible.value) {
                    SheetButton(
                        text = "Compare",
                        onClick = { taps++ },
                        onPressChange = { presses += it },
                        modifier = Modifier.testTag("compare"),
                    )
                }
            }
        }
        compose.onNodeWithTag("compare").performTouchInput { down(center) }
        compose.runOnIdle { visible.value = false }
        compose.runOnIdle { assertEquals(listOf(true, false), presses) }
        compose.onRoot().performTouchInput { up() }
        compose.runOnIdle { assertEquals(0, taps) }
    }
}
