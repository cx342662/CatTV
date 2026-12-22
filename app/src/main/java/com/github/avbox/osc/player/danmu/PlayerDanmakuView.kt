package com.github.avbox.osc.player.danmu

import android.content.Context
import android.util.AttributeSet
import master.flame.danmaku.danmaku.model.android.DanmakuContext
import master.flame.danmaku.danmaku.parser.BaseDanmakuParser
import master.flame.danmaku.ui.widget.DanmakuView

class PlayerDanmakuView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : DanmakuView(context, attrs, defStyleAttr) {

    var reservePercent: Int = 0
        set(value) {
            val next = value.coerceIn(0, 50)
            if (field == next) return
            field = next
            requestLayout()
        }

    // Change the layout area, so bottom-pinned comments move up instead of being clipped.
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val available = height * (100 - reservePercent) / 100
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(available, MeasureSpec.getMode(heightMeasureSpec)))
    }

    override fun prepare(parser: BaseDanmakuParser?, context: DanmakuContext?) {
        super.prepare(parser, context)
        handler?.setIdleSleep(false)
        handler?.enableNonBlockMode(true)
    }
}
