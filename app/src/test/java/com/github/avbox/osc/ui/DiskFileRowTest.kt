package com.github.avbox.osc.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.bean.DiskFileLabel
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.testing.TestApplication
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h760dp-xhdpi", application = TestApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DiskFileRowTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()

    private fun video(title: String, remark: String? = null) = Movie.Video().apply {
        name = title
        note = remark
    }

    @Test fun fileEpisodeIgnoresReleaseSpecsAndFolderOrder() {
        fun number(title: String) = DiskFileLabel.parse(title, null).episode
        val title = "长剧名.2026.S02E013.2160p.WEB-DL.H.265.5.1.mkv"
        assertEquals(2, DiskFileLabel.parse(title, null).season)
        assertEquals(13, number(title))
        assertEquals(24, number("蓝光版 [第二十四集] 4K.mp4"))
        assertEquals(3, number("剧名 EP.03 [1080P].mkv"))
        assertEquals(8, number("[字幕组] 剧名 [08] [1080p].mkv"))
        assertEquals(25, number("剧名 - 25 2160P.mp4"))
        assertEquals(17, number("17.MKV"))
        assertEquals(12, number("剧名12.mkv"))
        assertEquals(25, DiskFileLabel.parse("剧名.25.mkv", "更新至第36集").episode)
        assertNull(DiskFileLabel.parse("幕后花絮.mkv", "更新至第36集").episode)
        assertEquals(99, DiskFileLabel.parse("剧名", "第99集").episode)
        assertNull(number("电影名.2026.4K.H.265.5.1.mkv"))
        assertNull(number("2024.2160p.WEB-DL.10bit.HDR.x265.AAC.2.1.mkv"))
        assertNull(number("电影 2.mkv"))
        assertNull(number("电影.2.35GB.mp4"))
        assertTrue(isDiskFileList(listOf(video(title)), false))
        assertTrue(isDiskFileList(listOf(video("第09集")), true))
        assertFalse(isDiskFileList(listOf(video("普通剧名", "更新至第13集")), false))
        assertEquals(1, diskFileColumns(360))
        assertEquals(2, diskFileColumns(800))
        assertEquals(3, diskFileColumns(1280))
    }

    @Test fun phoneKeepsNumberVisibleAndExpandsWithoutPlaying() = renderList("phone")

    @Test
    @Config(qualifiers = "zh-rCN-w1200dp-h800dp-land-mdpi")
    fun tabletKeepsNumberVisibleAndExpandsWithoutPlaying() = renderList("tablet")

    private fun renderList(device: String) {
        val list = listOf(
            video("花絮与预告", "4K").apply { tag = "folder" },
            video("云初令.国语中字.无删减版.2026.超高清修复版.WEB-DL.2160p.HDR10.DDP5.1.H265.S01E03.mkv", "1.85 GB"),
            video("云初令.2026.EP04.2160p.WEB-DL.H265.mkv", "1.72 GB"),
            video("云初令 第五集 4K 国语中字.mp4", "1.64 GB"),
            video("云初令 - 06 [1080P].mkv", "932.5 MB"),
            video("云初令 [07] 双语字幕.mkv", "938.4 MB"),
            video("08.mp4", "810 MB"),
            video("制作特辑.2026.4K.H.265.mkv", "348 MB"),
        )
        var opened: Movie.Video? = null
        var held: Movie.Video? = null
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                    LazyVerticalGrid(GridCells.Fixed(diskFileColumns(maxWidth.value.toInt())),
                        contentPadding = PaddingValues(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(list) { video ->
                            DiskFileRow(video, { opened = video }, { held = video })
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("第3集").assertIsDisplayed()
        compose.onNodeWithText("第4集").assertIsDisplayed()
        compose.onNodeWithText("第5集").assertIsDisplayed()
        System.getenv("CATTV_UI_SCREENSHOT_DIR")?.let { dir ->
            val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
            File(File(dir).apply { mkdirs() }, "disk-$device.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        compose.onAllNodesWithContentDescription("展开")[0].performClick()
        compose.onNodeWithContentDescription("收起").assertIsDisplayed()
        assertNull(opened)
        compose.onNodeWithText("第3集").performClick()
        compose.onNodeWithText("第4集").performTouchInput { longClick() }
        compose.waitForIdle()
        assertSame(list[1], opened)
        assertSame(list[2], held)
    }
}
