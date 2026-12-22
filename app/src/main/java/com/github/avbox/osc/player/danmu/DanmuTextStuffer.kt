package com.github.avbox.osc.player.danmu

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Shader
import android.text.TextPaint
import master.flame.danmaku.danmaku.model.BaseDanmaku
import master.flame.danmaku.danmaku.model.android.SimpleTextCacheStuffer

/** Include the gap in collision measurement only for moving comments. */
internal class DanmuTextStuffer(
    private val gapPx: Int,
    private val gradient: Boolean,
) : SimpleTextCacheStuffer() {

    private fun gap(item: BaseDanmaku): Int = when (item.type) {
        BaseDanmaku.TYPE_SCROLL_RL, BaseDanmaku.TYPE_SCROLL_LR -> gapPx
        else -> 0
    }

    override fun measure(item: BaseDanmaku, paint: TextPaint, fromWorkerThread: Boolean) {
        super.measure(item, paint, fromWorkerThread)
        item.paintWidth += gap(item)
    }

    override fun drawText(
        item: BaseDanmaku, line: String?, canvas: Canvas, left: Float, top: Float,
        paint: TextPaint, fromWorkerThread: Boolean,
    ) {
        if (!gradient) return super.drawText(item, line, canvas, left, top, paint, fromWorkerThread)
        val width = (item.paintWidth - gap(item)).coerceAtLeast(1f)
        val previous = paint.shader
        paint.shader = LinearGradient(left, top, left + width, top, START, END, Shader.TileMode.CLAMP)
        try {
            super.drawText(item, line, canvas, left, top, paint, fromWorkerThread)
        } finally {
            // The renderer reuses this paint for the next outline and text.
            paint.shader = previous
        }
    }

    private companion object {
        val START = 0xff77ecff.toInt()
        val END = 0xffffb0eb.toInt()
    }
}
