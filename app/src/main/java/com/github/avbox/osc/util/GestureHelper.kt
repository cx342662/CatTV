package com.github.avbox.osc.util

object GestureHelper {
    fun volumeOnLeft(): Boolean = KV.get(KVKeys.GESTURE_VOLUME_LEFT, false)

    fun isVolumeSide(x: Float, width: Int, volumeOnLeft: Boolean): Boolean =
        (x < width / 2f) == volumeOnLeft


    @JvmStatic
    fun isControlDisabled(): Boolean {
        return KV.get(KVKeys.GESTURE_CONTROL_DISABLED, false)
    }
}
