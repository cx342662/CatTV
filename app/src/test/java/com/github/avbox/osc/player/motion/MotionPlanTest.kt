package com.github.avbox.osc.player.motion

import org.junit.Assert.*
import org.junit.Test

class MotionPlanTest {
    private val fast = MotionLevels(540,360)
    private fun plan(mode: Int = 1, input: Double = 24.0, w: Int = 1920, h: Int = 1080,
                     screen: Float = 60f, levels: MotionLevels = fast) =
        MotionPlan.choose(levels, mode, input, w, h, screen)

    @Test fun noFakeCapabilities() {
        assertFalse(MotionLevels.qualified(0))
        assertFalse(MotionLevels.qualified(680001))
        assertTrue(MotionLevels.qualified(670000))
        assertEquals(listOf(0), MotionLevels(480,0).choices())
        assertEquals(listOf(0,1,48), MotionLevels(360,0).choices())
        assertNull(plan(mode=0))
        assertNull(plan(levels=MotionLevels(0,0)))
        assertNull(plan(mode=60,levels=MotionLevels(540,0)))
        assertNull(plan(mode=60,screen=50f))
    }

    @Test fun usesOnlyMciWithBoundedScale() {
        val film = requireNotNull(plan(input=23.976))
        assertEquals(MotionPlan(48,960,540,true), film)
        val video = requireNotNull(plan(input=29.97))
        assertEquals(MotionPlan(60,640,360,true),video)
        assertTrue(video.filter().contains("minterpolate=fps=60:mi_mode=mci"))
        assertTrue(film.filter().contains("scale=w=960:h=540"))
        assertFalse(requireNotNull(plan(w=640,h=360)).filter().contains("scale="))
        assertEquals(60,plan(mode=60,input=24.0)?.fps)
        assertEquals(48,plan(mode=48,input=30.0)?.fps)
        assertEquals(60,plan(input=25.0)?.fps)
    }

    @Test fun unknownHighRateOrOversizeVideoIsUntouched() {
        for (fps in listOf(Double.NaN,0.0,15.0,50.0,59.94,60.0)) assertNull(plan(input=fps))
        assertNull(plan(w=3840,h=2160))
        assertNull(plan(h=40))
        assertNull(plan(screen=Float.NaN))
        assertNull(plan(w=1921))
    }

    @Test fun stopForRepeatedDropsOrDriftOrStalledClock() {
        val g=MotionGuard()
        assertFalse(g.stop(0.0,0,0.0,60.0,60))
        assertFalse(g.stop(1.0,8,.02,60.0,60))
        assertTrue(g.stop(2.0,15,.02,60.0,60))
        g.reset()
        assertFalse(g.stop(10.0,null,.0,null,48))
        assertFalse(g.stop(11.0,null,-.15,null,48))
        assertTrue(g.stop(12.0,null,-.15,null,48))
        g.reset()
        assertFalse(g.stop(13.0,null,null,null,48))
        assertFalse(g.stop(13.0,null,null,null,48))
        assertTrue(g.stop(13.0,null,null,null,48))
    }

    @Test fun seekAndIsolatedSpikesDoNotDisableInterpolation() {
        val g=MotionGuard()
        repeat(12) { assertFalse(g.stop(it.toDouble(),it,.01,if(it%2==0) 30.0 else 59.94,60)) }
        assertFalse(g.stop(1.0,0,.4,20.0,60))
        assertFalse(g.stop(120.0,0,.2,30.0,60))
    }
}
