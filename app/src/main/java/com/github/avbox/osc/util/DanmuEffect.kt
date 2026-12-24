package com.github.avbox.osc.util

enum class DanmuEffect {
    OFF, MIX,
    NEON, AURORA, PRISM, ORBIT,
    METEOR, FLAME, LIGHTNING, ROCKET,
    DROP, BLOSSOM, SNOW, BUBBLE,
    PAW, HEART, STAR, BEAT, CAT,
    FILM, ARCADE, SCROLL, BUTTERFLY, KOI, FIREWORK;

    companion object {
        val presets = entries.filter { it != OFF && it != MIX }
        fun stored(name: String) = entries.firstOrNull { it.name == name } ?: OFF
    }
}

data class DanmuEffects(
    val mode: DanmuEffect = DanmuEffect.OFF,
    val chance: Int = 40,
    val strength: Int = 70,
) {
    val enabled get() = mode != DanmuEffect.OFF

    internal fun normalized() = copy(chance = chance.coerceIn(5, 100), strength = strength.coerceIn(10, 100))

    internal fun select(time: Long, index: Int): DanmuEffect {
        if (!enabled) return DanmuEffect.OFF
        var seed = time.hashCode() + index * 0x9e3779b9.toInt()
        seed = (seed xor (seed ushr 16)) * 0x7feb352d
        seed = (seed xor (seed ushr 15)) * 0x846ca68b.toInt()
        val value = (seed xor (seed ushr 16)) ushr 1
        if (value % 100 >= chance) return DanmuEffect.OFF
        if (mode != DanmuEffect.MIX) return mode
        return DanmuEffect.presets[(value / 100) % DanmuEffect.presets.size]
    }
}
