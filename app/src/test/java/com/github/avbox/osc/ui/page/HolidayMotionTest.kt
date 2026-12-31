package com.github.avbox.osc.ui.page

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HolidayMotionTest {
    private val kinds = listOf("snow", "petals", "redpacket", "lantern", "fireflies", "paws", "meteor", "bubbles")

    @Test fun compactDevicesAllocateHalfTheFlightsAcrossTheFullCycle() {
        assertTrue(compactHoliday(true, 512, 8))
        assertTrue(compactHoliday(false, 128, 8))
        assertTrue(compactHoliday(false, 256, 4))
        assertTrue(!compactHoliday(false, 256, 8))
        for (kind in kinds) {
            val normal = HolidayMotion(kind, 300)
            val reduced = HolidayMotion(kind, 300, compact = true)
            assertEquals((normal.count + 1) / 2, reduced.count)
            val pose = HolidayMotion.Pose()
            for (time in 0 until HolidayMotion.PERIOD_SECONDS step 6) {
                assertTrue((time until time + 6).any { second ->
                    (0 until reduced.count).any { reduced.sample(it, second.toFloat(), 360f, 760f, 1f, pose) }
                })
            }
        }
    }

    @Test fun eachFlightLoopsWithoutChangingRouteOrOpacity() {
        for (kind in kinds) {
            val paths = HolidayMotion(kind, 300)
            val pose = HolidayMotion.Pose()
            fun sample(i: Int, time: Float) = paths.sample(i, time, 1080f, 2400f, 3f, pose)
            for (i in 0 until paths.count) {
                val live = sample(i, 0f)
                val x = pose.x
                val y = pose.y
                val alpha = pose.alpha
                assertEquals(live, sample(i, HolidayMotion.PERIOD_SECONDS.toFloat()))
                if (live) {
                    assertEquals(x, pose.x, .01f)
                    assertEquals(y, pose.y, .01f)
                    assertEquals(alpha, pose.alpha, .001f)
                }
            }
        }
    }

    @Test fun eachEffectHasVariablePaceAndDepth() {
        for (kind in kinds) {
            val paths = HolidayMotion(kind, 300)
            val pose = HolidayMotion.Pose()
            val speeds = mutableSetOf<Int>()
            val sizes = mutableSetOf<Int>()
            for (i in 0 until paths.count) {
                for (s in 0 until HolidayMotion.PERIOD_SECONDS) {
                    if (!paths.sample(i, s.toFloat(), 800f, 450f, 1.5f, pose)) continue
                    assertTrue(pose.alpha in 0f..1f && pose.width > 0f && pose.size > 0f)
                    val progress = pose.progress
                    if (!paths.sample(i, s + .1f, 800f, 450f, 1.5f, pose)) continue
                    speeds.add(((pose.progress - progress) * 10000f).toInt())
                    sizes.add((pose.size * 100).toInt())
                    break
                }
            }
            assertTrue(kind, speeds.size >= 10 && sizes.size >= 10)
        }
    }
}
