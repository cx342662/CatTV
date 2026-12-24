package com.github.avbox.osc.player.danmu

import android.graphics.Typeface
import android.view.View
import com.github.avbox.osc.util.DanmuColor
import com.github.avbox.osc.util.DanmuStyle
import com.github.avbox.osc.util.PlayerUtils
import master.flame.danmaku.danmaku.model.BaseDanmaku
import master.flame.danmaku.danmaku.model.IDisplayer
import master.flame.danmaku.danmaku.model.android.DanmakuContext

internal fun DanmuStyle.requiresRebuild(previous: DanmuStyle): Boolean =
    previous.color != color || previous.horizontalGap != horizontalGap ||
        previous.bold != bold || previous.stroke != stroke ||
        previous.effects.mode != effects.mode || previous.effects.chance != effects.chance

internal fun DanmakuContext.configureStyle(style: DanmuStyle, old: DanmuStyle?, view: View, font: Typeface) {
    fun px(dp: Int) = PlayerUtils.dp2px(view.context, dp.toFloat())
    if (old == null) setTypeface(font)
    if (old?.maxLine != style.maxLine) {
        setMaximumLines(hashMapOf(
            BaseDanmaku.TYPE_FIX_TOP to style.maxLine,
            BaseDanmaku.TYPE_FIX_BOTTOM to style.maxLine,
            BaseDanmaku.TYPE_SCROLL_RL to style.maxLine,
            BaseDanmaku.TYPE_SCROLL_LR to style.maxLine,
        ))
    }
    if (old?.top != style.top) setFTDanmakuVisibility(style.top)
    if (old?.bottom != style.bottom) setFBDanmakuVisibility(style.bottom)
    if (old?.scrolling != style.scrolling) {
        setR2LDanmakuVisibility(style.scrolling)
        setL2RDanmakuVisibility(style.scrolling)
    }
    if (old?.merge != style.merge) setDuplicateMergingEnabled(style.merge)
    if (old?.speed != style.speed) setScrollSpeedFactor(style.speed)
    if (old?.alpha != style.alpha) setDanmakuTransparency(style.alpha)
    if (old?.sizeScale != style.sizeScale) setScaleTextSize(style.sizeScale)
    if (old?.bold != style.bold) setDanmakuBold(style.bold)
    if (old?.stroke != style.stroke) {
        val type = if (style.stroke == 0) IDisplayer.DANMAKU_STYLE_NONE else IDisplayer.DANMAKU_STYLE_STROKEN
        setDanmakuStyle(type, style.stroke.toFloat())
    }
    if (old?.verticalGap != style.verticalGap) setDanmakuMargin(px(style.verticalGap))
    if (old?.horizontalGap != style.horizontalGap || old.color != style.color ||
        old.effects != style.effects || (style.effects.enabled && old.alpha != style.alpha)
    ) {
        setCacheStuffer(DanmuTextStuffer(px(style.horizontalGap), style.color == DanmuColor.GRADIENT,
            style.effects, style.alpha), null)
    }
    (view as? PlayerDanmakuView)?.reservePercent = style.reserve
}
