package com.github.avbox.osc.util

object MusicSettings {
    private const val PLAY_MODE = "music_play_mode"
    private const val IMMERSIVE = "music_immersive_cover"

    var immersive: Boolean
        get() = KV.get(IMMERSIVE, false)
        set(value) { KV.put(IMMERSIVE, value) }

    var playMode: String
        get() = KV.get(PLAY_MODE, "")
        set(value) {
            KV.put(PLAY_MODE, value)
        }
}
