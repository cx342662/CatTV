package com.github.avbox.osc.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.TmdbPosterChoice
import com.github.avbox.osc.player.state.OpeningStyle
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.components.HomeBackdrop
import com.github.avbox.osc.ui.page.VodCardTarget
import com.github.avbox.osc.ui.page.mergeHeroPicks
import com.github.avbox.osc.ui.page.resolveVodCardTarget
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w800dp-h400dp-land-xhdpi", application = TestApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FilmLookTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()

    @Test fun categoriesKeepThePosterHueAndReadableText() {
        val red = Color(HomeBackdrop.categoryColor(0xffeb3121.toInt(), true))
        val blue = Color(HomeBackdrop.categoryColor(0xff136ddf.toInt(), true))
        assertTrue(red.red > red.blue && blue.blue > blue.red)
        for (sample in listOf(0xffff4431, 0xff001737, 0xffffffff, 0xff000000, 0xff22ffef)) {
            val dark = Color(HomeBackdrop.categoryColor(sample.toInt(), true))
            val light = Color(HomeBackdrop.categoryColor(sample.toInt(), false))
            assertTrue(dark.alpha == 1f && dark.luminance() < .16f)
            assertTrue(light.alpha == 1f && light.luminance() > .6f)
        }
    }

    @Test fun formatsAndLanguagesDoNotMix() {
        val still = TmdbPosterChoice("/a.jpg", "zh", true, 5.0)
        assertTrue(posterMatches(still, true, 2, "en"))
        assertFalse(posterMatches(still, false, 2, "zh"))
        assertFalse(posterMatches(still, true, 3, "en"))
        assertTrue(posterMatches(still.copy(language = null), true, 1, "en"))
        assertFalse(posterMatches(still.copy(language = null), true, 3, null))
    }

    @Test fun calendarRequiresTheUserToSaveTheWeeklyEntry() {
        val now = java.time.ZonedDateTime.parse("2026-12-31T20:15:00+08:00")
        val editor = requireNotNull(com.github.avbox.osc.ui.page.airingEvent("Test", setOf(4, 0), 13, now))
        val events = android.provider.CalendarContract.Events.CONTENT_URI
        assertEquals(android.content.Intent.ACTION_INSERT, editor.action)
        assertEquals(events, editor.data)
        assertEquals("FREQ=WEEKLY;BYDAY=MO,FR", editor.getStringExtra(android.provider.CalendarContract.Events.RRULE))
        assertEquals(now.plusDays(1).withHour(13).withMinute(0).toInstant().toEpochMilli(),
            editor.getLongExtra(android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME, -1L))
    }

    @Test fun heroPicksInterleaveAndOpenSourceSearch() {
        fun pick(n: String, picture: String?) = Movie.Video().apply {
            id = "msearch:douban:" + n
            name = n
            pic = picture
        }
        val film = pick("one", "a")
        val tv = pick("two", "b")
        val third = pick("three", "c")
        val picks = mergeHeroPicks(listOf(listOf(film, tv, third), listOf(tv, pick("missing", null))))
        assertEquals(listOf(film, tv, third), picks)
        assertEquals(VodCardTarget.Search("two"), resolveVodCardTarget(picks[1]))
        assertEquals(listOf(tv), mergeHeroPicks(listOf(emptyList(), listOf(tv))))
    }

    @Test fun allTransitionsRevealTheWholeVideoWithoutAnOpaqueLastFrame() {
        val style = mutableIntStateOf(1)
        val fraction = mutableFloatStateOf(0f)
        compose.setContent {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                Image(painterResource(R.drawable.card_sample_b2), null,
                    modifier = Modifier.fillMaxSize().filmMask(style.intValue) { fraction.floatValue },
                    contentScale = ContentScale.Crop)
            }
        }
        fun frame(position: Float): Bitmap {
            compose.runOnIdle { fraction.floatValue = position }
            return compose.onRoot().captureToImage().asAndroidBitmap()
        }
        fun visible(frame: Bitmap): Int {
            var count = 0
            for (x in 0 until frame.width step 7) for (y in 0 until frame.height step 7) {
                if (frame.getPixel(x, y) != android.graphics.Color.BLACK) count++
            }
            return count
        }
        fun brightness(frame: Bitmap): Long {
            var total = 0L
            for (x in 0 until frame.width step 7) for (y in 0 until frame.height step 7) {
                val c = frame.getPixel(x, y)
                total += android.graphics.Color.red(c) + android.graphics.Color.green(c) + android.graphics.Color.blue(c)
            }
            return total
        }
        val start = frame(0f)
        val full = visible(start)
        assertTrue(full > 100)
        for (effect in OpeningStyle.entries.filterNot { it == OpeningStyle.Original }) {
            val value = effect.id
            compose.runOnIdle { style.intValue = value }
            assertEquals(effect.name, full, visible(frame(0f)))
            val mid = frame(if (effect == OpeningStyle.Leak) .55f else .43f)
            if (effect == OpeningStyle.Focus) {
                // A dissolve reduces the brightness of every pixel without cutting any holes.
                val ratio = brightness(mid).toDouble() / brightness(start)
                assertTrue("Dissolve brightness " + ratio, ratio in 0.45..0.75)
            } else {
                assertTrue(effect.name, visible(mid) in 1 until full)
            }
            System.getenv("CATTV_UI_SCREENSHOT_DIR")?.let { dir ->
                File(File(dir).apply { mkdirs() }, "transition-" + value + ".png").outputStream().use {
                    mid.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
            }
            assertEquals(0, visible(frame(1f)))
        }
    }
}
