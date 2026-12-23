package com.github.avbox.osc.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.page.HistoryRow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h760dp-xhdpi", application = TestApplication::class)
class HistoryEpisodeTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()

    private fun show(item: VodInfo, count: Int?) {
        compose.setContent {
            MaterialTheme {
                HistoryRow(item, totalEpisodes = count, playedPercent = null,
                    nowMs = remember { mutableLongStateOf(0L) }, editMode = false, selected = false,
                    onClick = {}, onLongClick = {})
            }
        }
    }

    @Test fun partialLineDisplaysActualEpisodeAndPublishedTotal() {
        show(VodInfo(playIndex = 5, playNote = "第171集", note = "更新至172集"), 7)
        compose.onNodeWithText(compose.activity.getString(R.string.history_episode_num, 171)).assertIsDisplayed()
        compose.onNodeWithText(compose.activity.getString(R.string.history_episode_progress, 171, 172)).assertIsDisplayed()
    }

    @Test fun unknownTotalDoesNotTurnEpisode171IntoEpisode7Of7() {
        show(VodInfo(playIndex = 1, reverseSort = true, playNote = "EP171"), 7)
        compose.onNodeWithText(compose.activity.getString(R.string.history_episode_num, 171)).assertIsDisplayed()
        compose.onNodeWithText(compose.activity.getString(R.string.history_episode_progress, 7, 7)).assertDoesNotExist()
    }

    @Test fun reverseSortUsesEpisodeLabelForProgress() {
        show(VodInfo(playIndex = 1, reverseSort = true, playNote = "EP09"), 10)
        compose.onNodeWithText(compose.activity.getString(R.string.history_episode_progress, 9, 10)).assertIsDisplayed()
    }
}
