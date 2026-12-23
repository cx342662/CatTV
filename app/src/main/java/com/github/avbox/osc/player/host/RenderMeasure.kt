package com.github.avbox.osc.player.host

object RenderMeasure {

    const val SCALE_DEFAULT = 0
    const val SCALE_16_9 = 1
    const val SCALE_4_3 = 2
    const val SCALE_MATCH_PARENT = 3
    const val SCALE_ORIGINAL = 4
    const val SCALE_CENTER_CROP = 5
    const val SCALE_FIT_HEIGHT = 6
    const val SCALE_FIT_WIDTH = 7
    const val SCALE_1_1 = 8
    const val SCALE_9_16 = 9
    const val SCALE_AUTO = 10
    const val SCALE_COUNT = 11

    fun measure(
        widthSpec: Int,
        heightSpec: Int,
        width: Int,
        height: Int,
        scaleType: Int,
        videoWidth: Int,
        videoHeight: Int,
        videoRotationDegree: Int,
    ): IntArray {
        var w = width
        var h = height
        if (videoRotationDegree == 90 || videoRotationDegree == 270) {
            val swapped = w
            w = h
            h = swapped
        }
        if (videoWidth <= 0 || videoHeight <= 0 || w <= 0 || h <= 0) {
            return intArrayOf(w, h)
        }
        val effectiveScale = if (scaleType == SCALE_AUTO) {
            val viewportAspect = w.toDouble() / h.coerceAtLeast(1)
            val videoAspect = videoWidth.toDouble() / videoHeight
            if (minOf(viewportAspect, videoAspect) / maxOf(viewportAspect, videoAspect) >= .90) SCALE_CENTER_CROP else SCALE_DEFAULT
        } else scaleType
        when (effectiveScale) {
            SCALE_16_9 -> {
                if (h > w / 16 * 9) {
                    h = w / 16 * 9
                } else {
                    w = h / 9 * 16
                }
            }
            SCALE_4_3 -> {
                if (h > w / 4 * 3) {
                    h = w / 4 * 3
                } else {
                    w = h / 3 * 4
                }
            }
            SCALE_MATCH_PARENT -> {
                return if (videoRotationDegree == 90 || videoRotationDegree == 270) {
                    intArrayOf(heightSpec, widthSpec)
                } else {
                    intArrayOf(widthSpec, heightSpec)
                }
            }
            SCALE_FIT_HEIGHT -> w = (h.toLong() * videoWidth / videoHeight).toInt().coerceAtLeast(1)
            SCALE_FIT_WIDTH -> h = (w.toLong() * videoHeight / videoWidth).toInt().coerceAtLeast(1)
            SCALE_1_1 -> { w = minOf(w, h); h = w }
            SCALE_9_16 -> {
                if (w.toLong() * 16 > h.toLong() * 9) w = (h.toLong() * 9 / 16).toInt()
                else h = (w.toLong() * 16 / 9).toInt()
            }
            SCALE_CENTER_CROP -> {
                if (videoWidth * h > w * videoHeight) {
                    w = h * videoWidth / videoHeight
                } else {
                    h = w * videoHeight / videoWidth
                }
            }
            else -> {
                if (effectiveScale == SCALE_ORIGINAL) {
                    w = minOf(w, videoWidth)
                    h = minOf(h, videoHeight)
                }
                if (videoWidth.toLong() * h < w.toLong() * videoHeight) {
                    w = (h.toLong() * videoWidth / videoHeight).toInt().coerceAtLeast(1)
                } else {
                    h = (w.toLong() * videoHeight / videoWidth).toInt().coerceAtLeast(1)
                }
            }
        }
        return intArrayOf(w, h)
    }
}
