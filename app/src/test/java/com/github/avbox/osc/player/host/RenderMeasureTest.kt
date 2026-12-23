package com.github.avbox.osc.player.host

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class RenderMeasureTest {
    @Test fun newRatiosAndAxisFitHaveExpectedBounds() {
        assertArrayEquals(intArrayOf(1000, 1000), measure(scaleType = RenderMeasure.SCALE_1_1))
        assertArrayEquals(intArrayOf(562, 1000), measure(scaleType = RenderMeasure.SCALE_9_16))
        assertArrayEquals(intArrayOf(1777, 1000), measure(scaleType = RenderMeasure.SCALE_FIT_HEIGHT))
        assertArrayEquals(intArrayOf(1000, 562), measure(scaleType = RenderMeasure.SCALE_FIT_WIDTH))
        assertArrayEquals(intArrayOf(1000, 1777), measure(scaleType = RenderMeasure.SCALE_FIT_WIDTH, videoWidth = 1080, videoHeight = 1920))
    }


    private fun measure(
        width: Int = 1000,
        height: Int = 1000,
        scaleType: Int = RenderMeasure.SCALE_DEFAULT,
        videoWidth: Int = 1920,
        videoHeight: Int = 1080,
        rotation: Int = 0,
    ): IntArray = RenderMeasure.measure(
        widthSpec(width),
        widthSpec(height),
        width,
        height,
        scaleType,
        videoWidth,
        videoHeight,
        rotation,
    )

    private fun widthSpec(size: Int): Int = (1 shl 30) or size

    @Test
    fun default_letterboxesInsideContainer() {
        assertArrayEquals(intArrayOf(1000, 562), measure())
    }

    @Test
    fun default_matchesWhenRatioAlignmentIsExact() {
        assertArrayEquals(intArrayOf(1000, 1000), measure(width = 1000, height = 1000, videoWidth = 1000, videoHeight = 1000))
    }

    @Test
    fun originalKeepsSmallVideoNativeAndFitsLargerFramesEvenAfterRotation() {
        val original = RenderMeasure.SCALE_ORIGINAL
        assertArrayEquals(intArrayOf(1000, 562), measure(scaleType = original))
        assertArrayEquals(intArrayOf(640, 360), measure(scaleType = original, videoWidth = 640, videoHeight = 360))
        assertArrayEquals(intArrayOf(1920, 804), measure(1920, 1280, original, 3840, 1608))
        assertArrayEquals(intArrayOf(720, 1280), measure(1600, 720, original, 2160, 3840, 90))
        assertArrayEquals(intArrayOf(720, 405), measure(720, 1600, original, 3840, 2160))
    }

    @Test
    fun sixteenNine_fitsHeight() {
        assertArrayEquals(intArrayOf(1000, 558), measure(scaleType = RenderMeasure.SCALE_16_9))
    }

    @Test
    fun sixteenNine_fitsWidthWhenHeightIsTight() {
        assertArrayEquals(intArrayOf(500, 279), measure(width = 500, height = 2000, scaleType = RenderMeasure.SCALE_16_9))
    }

    @Test
    fun fourThree() {
        assertArrayEquals(intArrayOf(1000, 750), measure(scaleType = RenderMeasure.SCALE_4_3))
    }

    @Test
    fun matchParent_returnsRawSpecs() {
        val measured = measure(scaleType = RenderMeasure.SCALE_MATCH_PARENT)
        assertArrayEquals(intArrayOf(widthSpec(1000), widthSpec(1000)), measured)
    }

    @Test
    fun matchParent_withRotation_returnsSwappedRawSpecs() {
        val measured = measure(width = 1000, height = 500, scaleType = RenderMeasure.SCALE_MATCH_PARENT, rotation = 90)
        assertArrayEquals(intArrayOf(widthSpec(500), widthSpec(1000)), measured)
    }

    @Test
    fun centerCrop_fillsContainer() {
        assertArrayEquals(intArrayOf(1777, 1000), measure(scaleType = RenderMeasure.SCALE_CENTER_CROP))
    }

    @Test
    fun rotation0_usesContainerSizeAsIs() {
        assertArrayEquals(intArrayOf(281, 500), measure(width = 1000, height = 500, videoWidth = 1080, videoHeight = 1920))
    }

    @Test
    fun rotation90_swapsContainerSizeBeforeRatioMath() {
        assertArrayEquals(
            intArrayOf(500, 888),
            measure(width = 1000, height = 500, rotation = 90, videoWidth = 1080, videoHeight = 1920),
        )
    }

    @Test
    fun unknownVideoSize_returnsContainerSize() {
        assertArrayEquals(intArrayOf(1000, 1000), measure(videoWidth = 0, videoHeight = 0))
    }

    @Test
    fun unknownScaleType_fallsBackToDefault() {
        assertArrayEquals(intArrayOf(1000, 562), measure(scaleType = 99))
    }
}
