package com.github.avbox.osc.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.R
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.ui.page.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = TestApplication::class)
class PosterWeatherTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestActivity>()

    private fun sample(code: Int, day: Int = 1) =
        """{"current":{"time":10000,"temperature_2m":-2.8,"weather_code":$code,"is_day":$day}}"""

    @Test fun forecastCodesAndCelsius() {
        listOf(0,3,45,61,71,95).forEachIndexed { i, code ->
            val data = parseConditions(sample(code),10001)
            assertEquals(Sky.entries[i], data.sky)
            assertEquals(-3,data.degrees)
        }
        assertFalse(parseConditions(sample(0,0),10000).day)
    }

    @Test fun badDataIsNotPresentedAsSunny() {
        for (s in listOf("{}",sample(100),sample(0,8),sample(0).replace("-2.8","999"))) {
            assertTrue(runCatching { parseConditions(s,10000) }.isFailure)
        }
        assertTrue(runCatching { parseConditions(sample(63),20000) }.isFailure)
    }

    @Test fun coordinatesRounded() {
        val url = weatherUrl(31.23456,121.45678)
        assertTrue(url.contains("latitude=31.2&longitude=121.5&"))
        assertFalse(url.contains("23456"))
    }

    @Test fun rainIsReadableAndClickable() {
        var clicked = false
        compose.setContent { WeatherScene(WeatherState(data = parseConditions(sample(61),10000)), true) { clicked = true } }
        compose.onNodeWithText("-3°C").assertIsDisplayed().performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.wx_rain)).assertIsDisplayed()
        assertTrue(clicked)
    }

    @Test fun rainDoesNotConsumePosterTap() {
        var opened = false
        compose.setContent {
            Box(Modifier.size(300.dp, 400.dp)) {
                Box(Modifier.matchParentSize().testTag("poster").clickable { opened = true })
                WeatherScene(WeatherState(data = parseConditions(sample(61), 10000)), true) { fail("weather opened") }
            }
        }
        compose.onNodeWithTag("poster").performTouchInput { click(percentOffset(.8f, .25f)) }
        assertTrue(opened)
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun everySkyChangesPixelsAcrossFrames() {
        fun frame(data: Conditions, phase: Float): IntArray {
            val image = ImageBitmap(360, 210)
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(360f, 210f)) {
                drawPosterSky(data, phase)
            }
            return IntArray(360 * 210).also { image.readPixels(it) }
        }
        val skies = Sky.entries.map { Conditions(it, 12, true, 1) } + Conditions(Sky.SUN, 12, false, 1)
        val hashes = skies.map { data ->
            val first = frame(data, 0f)
            val next = frame(data, .043f)
            assertTrue("Hard edge for $data", first.takeLast(360).all { (it ushr 24) < 5 })
            assertTrue(data.toString(), first.indices.count { first[it] != next[it] } > 100)
            if (data.sky == Sky.RAIN || data.sky == Sky.FOG) {
                for (side in listOf(0..100, 260..359)) {
                    assertTrue(first.indices.any { it % 360 in side && first[it] != next[it] })
                }
            }
            first.contentHashCode()
        }
        assertEquals(skies.size, hashes.distinct().size)
    }
    @Test fun missingPermissionDoesNotPromptOnEntry() {
        compose.setContent { PosterWeather() }
        compose.onNodeWithText(compose.activity.getString(R.string.wx_off)).assertIsDisplayed().performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.wx_allow)).assertIsDisplayed()
    }

    @Test fun offlineDoesNotInventTemperature() {
        compose.setContent { WeatherScene(WeatherState(issue = WeatherIssue.NETWORK), false) {} }
        compose.onNodeWithText(compose.activity.getString(R.string.wx_error)).assertIsDisplayed()
    }
}
