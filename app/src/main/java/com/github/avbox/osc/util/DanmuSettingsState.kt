package com.github.avbox.osc.util

import android.graphics.Color
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class DanmuColor { ORIGINAL, WHITE, RANDOM, GRADIENT }

data class DanmuStyle(
    val maxLine: Int = 3,
    val speed: Float = 1.5f,
    val alpha: Float = 1f,
    val sizeScale: Float = 0.8f,
    val color: DanmuColor = DanmuColor.ORIGINAL,
    val scrolling: Boolean = true,
    val top: Boolean = true,
    val bottom: Boolean = false,
    val bold: Boolean = false,
    val merge: Boolean = false,
    val stroke: Int = 4,
    val verticalGap: Int = 12,
    val horizontalGap: Int = 0,
    val reserve: Int = 0,
    val effects: DanmuEffects = DanmuEffects(),
) {
    internal fun normalized() = copy(
        maxLine = maxLine.coerceIn(1, 15),
        speed = speed.takeIf { it.isFinite() }?.coerceIn(1f, 2.4f) ?: 1.5f,
        alpha = alpha.takeIf { it.isFinite() }?.coerceIn(0.1f, 1f) ?: 1f,
        sizeScale = sizeScale.takeIf { it.isFinite() }?.coerceIn(0.6f, 2f) ?: 0.8f,
        stroke = stroke.coerceIn(0, 8),
        verticalGap = verticalGap.coerceIn(0, 24),
        horizontalGap = horizontalGap.coerceIn(0, 80),
        reserve = reserve.coerceIn(0, 50),
        effects = effects.normalized(),
    )
}

data class DanmuSettingsConfig(
    val open: Boolean,
    val style: DanmuStyle,
    val api: String,
    val autoOrder: Int = 0,
    val showInPip: Boolean = false,
) {
    internal fun canDisplay(inPictureInPicture: Boolean, temporarilyClosed: Boolean, overlayHidden: Boolean): Boolean =
        open && !temporarilyClosed && !overlayHidden && (!inPictureInPicture || showInPip)
}

object DanmuSettingsState {

    private val PALETTE = arrayOf(
            "#ffffff", "#70f3ff", "#44cef6", "#3eede7", "#00e079", "#2edfa3",
            "#bce672", "#fff143", "#ffa631", "#ff7500", "#ff4e20", "#ff2d51",
            "#ef7a82", "#ff0097", "#b0a4e3", "#4b5cc4"
    )

    private var current by mutableStateOf(load())

    val config: DanmuSettingsConfig get() = current

    private fun load(): DanmuSettingsConfig = DanmuSettingsConfig(
        open = KV.get(KVKeys.DANMU_OPEN, true),
        style = DanmuStyle(
            maxLine = KV.get(KVKeys.DANMU_MAX_LINE, 3),
            speed = KV.get(KVKeys.DANMU_SPEED, 1.5f),
            alpha = KV.get(KVKeys.DANMU_ALPHA, 1f),
            sizeScale = KV.get(KVKeys.DANMU_SIZE_SCALE, 0.8f),
            scrolling = KV.get(KVKeys.DANMU_SCROLLING, true),
            top = KV.get(KVKeys.DANMU_TOP, true),
            bottom = KV.get(KVKeys.DANMU_BOTTOM, false),
            bold = KV.get(KVKeys.DANMU_BOLD, false),
            merge = KV.get(KVKeys.DANMU_MERGE, false),
            stroke = KV.get(KVKeys.DANMU_STROKE, 4),
            verticalGap = KV.get(KVKeys.DANMU_VERTICAL_GAP, 12),
            horizontalGap = KV.get(KVKeys.DANMU_HORIZONTAL_GAP, 0),
            reserve = KV.get(KVKeys.DANMU_RESERVE, 0),
            color = storedColor(),
            effects = DanmuEffects(
                DanmuEffect.stored(KV.get(KVKeys.DANMU_EFFECT, "")),
                KV.get(KVKeys.DANMU_EFFECT_CHANCE, DanmuEffects().chance),
                KV.get(KVKeys.DANMU_EFFECT_STRENGTH, DanmuEffects().strength),
            ),
        ).normalized(),
        api = KV.get(KVKeys.DANMU_API, ""),
        autoOrder = KV.get(KVKeys.DANMU_AUTO_ORDER, 0).coerceIn(0, 2),
        showInPip = KV.get(KVKeys.DANMU_SHOW_IN_PIP, false),
    )

    private fun storedColor(): DanmuColor {
        val name = KV.get(KVKeys.DANMU_COLOR_MODE, "")
        return DanmuColor.entries.firstOrNull { it.name == name }
            ?: if (KV.get(KVKeys.DANMU_RANDOM_COLOR, false)) DanmuColor.RANDOM else DanmuColor.ORIGINAL
    }

    var open: Boolean
        get() = current.open
        set(value) {
            KV.put(KVKeys.DANMU_OPEN, value)
            current = current.copy(open = value)
        }

    fun setShowInPip(enabled: Boolean) {
        if (current.showInPip == enabled) return
        if (KV.put(KVKeys.DANMU_SHOW_IN_PIP, enabled)) current = current.copy(showInPip = enabled)
    }

    fun applyStyle(value: DanmuStyle) {
        val old = current.style
        val style = value.normalized()
        if (style == old) return
        if (style.maxLine != old.maxLine) KV.put(KVKeys.DANMU_MAX_LINE, style.maxLine)
        if (style.speed != old.speed) KV.put(KVKeys.DANMU_SPEED, style.speed)
        if (style.alpha != old.alpha) KV.put(KVKeys.DANMU_ALPHA, style.alpha)
        if (style.sizeScale != old.sizeScale) KV.put(KVKeys.DANMU_SIZE_SCALE, style.sizeScale)
        if (style.scrolling != old.scrolling) KV.put(KVKeys.DANMU_SCROLLING, style.scrolling)
        if (style.top != old.top) KV.put(KVKeys.DANMU_TOP, style.top)
        if (style.bottom != old.bottom) KV.put(KVKeys.DANMU_BOTTOM, style.bottom)
        if (style.bold != old.bold) KV.put(KVKeys.DANMU_BOLD, style.bold)
        if (style.merge != old.merge) KV.put(KVKeys.DANMU_MERGE, style.merge)
        if (style.stroke != old.stroke) KV.put(KVKeys.DANMU_STROKE, style.stroke)
        if (style.verticalGap != old.verticalGap) KV.put(KVKeys.DANMU_VERTICAL_GAP, style.verticalGap)
        if (style.horizontalGap != old.horizontalGap) KV.put(KVKeys.DANMU_HORIZONTAL_GAP, style.horizontalGap)
        if (style.reserve != old.reserve) KV.put(KVKeys.DANMU_RESERVE, style.reserve)
        if (style.effects.mode != old.effects.mode) KV.put(KVKeys.DANMU_EFFECT, style.effects.mode.name)
        if (style.effects.chance != old.effects.chance) KV.put(KVKeys.DANMU_EFFECT_CHANCE, style.effects.chance)
        if (style.effects.strength != old.effects.strength) KV.put(KVKeys.DANMU_EFFECT_STRENGTH, style.effects.strength)
        if (style.color != old.color) {
            KV.put(KVKeys.DANMU_COLOR_MODE, style.color.name)
            KV.put(KVKeys.DANMU_RANDOM_COLOR, style.color == DanmuColor.RANDOM)
        }
        current = current.copy(style = style)
    }

    var api: String
        get() = current.api
        set(value) {
            KV.put(KVKeys.DANMU_API, value)
            KV.delete(KVKeys.DANMU_API_USE_DEFAULT)
            current = current.copy(api = value)
        }

    fun setAutoOrder(order: Int) {
        if (order !in 0..2 || order == current.autoOrder) return
        KV.put(KVKeys.DANMU_AUTO_ORDER, order)
        current = current.copy(autoOrder = order)
    }

    fun reset() {
        KV.delete(KVKeys.DANMU_AUTO_ORDER)
        KV.delete(KVKeys.DANMU_SHOW_IN_PIP)
        KV.delete(KVKeys.DANMU_RANDOM_COLOR)
        KV.delete(KVKeys.DANMU_COLOR_MODE)
        KV.delete(KVKeys.DANMU_MAX_LINE)
        KV.delete(KVKeys.DANMU_SPEED)
        KV.delete(KVKeys.DANMU_ALPHA)
        KV.delete(KVKeys.DANMU_SIZE_SCALE)
        KV.delete(KVKeys.DANMU_SCROLLING)
        KV.delete(KVKeys.DANMU_TOP)
        KV.delete(KVKeys.DANMU_BOTTOM)
        KV.delete(KVKeys.DANMU_BOLD)
        KV.delete(KVKeys.DANMU_MERGE)
        KV.delete(KVKeys.DANMU_STROKE)
        KV.delete(KVKeys.DANMU_VERTICAL_GAP)
        KV.delete(KVKeys.DANMU_HORIZONTAL_GAP)
        KV.delete(KVKeys.DANMU_RESERVE)
        KV.delete(KVKeys.DANMU_EFFECT)
        KV.delete(KVKeys.DANMU_EFFECT_CHANCE)
        KV.delete(KVKeys.DANMU_EFFECT_STRENGTH)
        current = load()
    }

    fun randomColor(): Int {
        val index = (Math.random() * PALETTE.size).toInt()
        return Color.parseColor(PALETTE[index])
    }
}
