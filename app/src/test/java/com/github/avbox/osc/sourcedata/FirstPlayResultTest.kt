package com.github.avbox.osc.sourcedata

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class FirstPlayResultTest {
    private val received = mutableListOf<JSONObject?>()
    private val looper = Looper.getMainLooper()
    private val gate = FirstPlayResult(object : SourceChannel<JSONObject?>() {
        override fun setValue(value: JSONObject?) { received.add(value) }
    }, Handler(looper))
    private val success = JSONObject().put("url", "https://example.com/video")
    private var retries = 0

    @Test fun earlyResponseCancelsSecondRequest() {
        gate.arm { retries++ }
        gate.setValue(success)
        shadowOf(looper).idleFor(6, TimeUnit.SECONDS)
        assertEquals(0, retries)
        assertEquals(listOf(success), received)
    }

    @Test fun slowLookupAcceptsFirstUsableResponseOnly() {
        gate.arm { retries++ }
        shadowOf(looper).idleFor(4999, TimeUnit.MILLISECONDS)
        assertEquals(0, retries)
        shadowOf(looper).idleFor(1, TimeUnit.MILLISECONDS)
        assertEquals(1, retries)
        gate.setValue(success)
        gate.setValue(JSONObject().put("url", "late"))
        assertEquals(listOf(success), received)
    }

    @Test fun errorCannotOvertakeSuccessfulLookup() {
        gate.arm { retries++ }
        shadowOf(looper).idleFor(5, TimeUnit.SECONDS)
        gate.setValue(null)
        assertEquals(0, received.size)
        gate.setValue(success)
        assertEquals(listOf(success), received)
    }

    @Test fun bothErrorsRetainMessageAndFinishOnce() {
        gate.arm { retries++ }
        shadowOf(looper).idleFor(5, TimeUnit.SECONDS)
        val error = JSONObject().put("msg", "failed")
        gate.setValue(error)
        gate.setValue(null)
        assertEquals(listOf(error), received)
    }
}
