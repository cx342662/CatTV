package com.github.avbox.osc.player.danmu

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.text.TextPaint
import com.github.avbox.osc.util.DanmuEffect
import com.github.avbox.osc.util.DanmuEffects
import master.flame.danmaku.danmaku.model.android.AndroidDisplayer
import master.flame.danmaku.danmaku.model.BaseDanmaku
import master.flame.danmaku.danmaku.model.android.SimpleTextCacheStuffer

/** Include the gap in collision measurement only for moving comments. */
internal class DanmuTextStuffer(
    private val gapPx: Int,
    private val gradient: Boolean,
    private val effects: DanmuEffects = DanmuEffects(),
    private val opacity: Float = 1f,
) : SimpleTextCacheStuffer() {

    private val painter = if (effects.enabled) DanmuEffectPainter() else null

    private fun effect(item: BaseDanmaku): DanmuEffect {
        if (painter == null || item.type == BaseDanmaku.TYPE_SPECIAL || item.lines != null) return DanmuEffect.OFF
        return effects.select(item.time, item.index)
    }

    private fun gap(item: BaseDanmaku): Int = when (item.type) {
        BaseDanmaku.TYPE_SCROLL_RL, BaseDanmaku.TYPE_SCROLL_LR -> gapPx
        else -> 0
    }

    override fun measure(item: BaseDanmaku, paint: TextPaint, fromWorkerThread: Boolean) {
        super.measure(item, paint, fromWorkerThread)
        item.paintWidth += gap(item)
        val mode = effect(item)
        if (mode == DanmuEffect.OFF) return
        item.paintHeight *= HEIGHT_FACTOR
        item.paintWidth += (EFFECT_INSET * 2 + mode.leading + mode.trailing) * item.paintHeight
    }

    override fun drawDanmaku(
        item: BaseDanmaku, canvas: Canvas, left: Float, top: Float, fromWorkerThread: Boolean,
        config: AndroidDisplayer.DisplayerConfig,
    ) {
        val mode = effect(item)
        if (mode == DanmuEffect.OFF || painter == null) {
            super.drawDanmaku(item, canvas, left, top, fromWorkerThread, config)
            return
        }
        val h = item.paintHeight
        val width = item.paintWidth - gap(item)
        val age = ((item.timer?.currMillisecond ?: item.time) - item.time).coerceAtLeast(0L)
        val variant = ((item.time.hashCode() * 31) xor (item.index * 0x9e3779b9.toInt())) ushr 2
        val fall = mode == DanmuEffect.DROP || mode == DanmuEffect.BLOSSOM ||
            (effects.mode == DanmuEffect.MIX && variant % 2 == 0)
        val rtl = item.type == BaseDanmaku.TYPE_SCROLL_RL
        val ltr = item.type == BaseDanmaku.TYPE_SCROLL_LR
        val offset = minOf(width * .5f, canvas.width * .18f)
        val pivot = when {
            !fall || (!rtl && !ltr) -> width / 2
            rtl -> offset
            else -> width - offset
        }
        val elapsed = if (fall && (rtl || ltr)) {
            val room = if (rtl) canvas.width - left - pivot else left + pivot
            visibleAge(age, room - .34f * h, canvas.width + item.paintWidth, item.getDuration())
        } else age
        val save = canvas.save()
        try {
            canvas.translate(left, top)
            if (!painter.paint(canvas, mode, width, h, elapsed, effects.strength, opacity, variant, top, fall, pivot)) return
            super.drawDanmaku(item, canvas, (mode.leading + EFFECT_INSET) * h, (h - h / HEIGHT_FACTOR) / 2 + h * .045f,
                fromWorkerThread, config)
        } finally {
            canvas.restoreToCount(save)
        }
    }

    override fun drawStroke(
        item: BaseDanmaku, line: String?, canvas: Canvas, left: Float, top: Float, paint: Paint,
    ) {
        if (painter == null || effect(item) == DanmuEffect.OFF || item.textShadowColor != android.graphics.Color.BLACK) {
            super.drawStroke(item, line, canvas, left, top, paint)
            return
        }
        val previous = paint.color
        try {
            val glow = (painter.accent and 0xfcfcfc) ushr 2
            paint.color = (paint.alpha * effects.strength / 140 shl 24) or glow
            super.drawStroke(item, line, canvas, left, top, paint)
        } finally {
            paint.color = previous
        }
    }

    override fun drawText(
        item: BaseDanmaku, line: String?, canvas: Canvas, left: Float, top: Float,
        paint: TextPaint, fromWorkerThread: Boolean,
    ) {
        if (!gradient) return super.drawText(item, line, canvas, left, top, paint, fromWorkerThread)
        val mode = effect(item)
        val extra = if (mode == DanmuEffect.OFF) 0f else (EFFECT_INSET * 2 + mode.leading + mode.trailing) * item.paintHeight
        val width = (item.paintWidth - gap(item) - extra).coerceAtLeast(1f)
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
        const val HEIGHT_FACTOR = 1.28f
        val START = 0xff77ecff.toInt()
        val END = 0xffffb0eb.toInt()
    }
}
