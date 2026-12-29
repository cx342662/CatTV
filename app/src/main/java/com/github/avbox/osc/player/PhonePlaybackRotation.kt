package com.github.avbox.osc.player

/** Only a change of grip can undo a tap on the fullscreen or back button. */
internal class PhonePlaybackRotation {
    enum class Tilt { Portrait, Landscape }
    enum class Action { Collapse, Expand }

    var following = false
        private set
    private var landscapeHeld = false
    private var autoCollapsed = false

    fun enterFullscreen(follow: Boolean) {
        following = follow
        autoCollapsed = false
    }

    fun leaveFullscreen(landscape: Boolean) {
        if (!autoCollapsed && landscape) landscapeHeld = true
        following = false
    }

    fun reset() {
        following = false
        autoCollapsed = false
        landscapeHeld = false
    }

    fun onTilt(tilt: Tilt, full: Boolean, inline: Boolean, rotateToExpand: Boolean): Action? {
        if (tilt == Tilt.Portrait) {
            val turnedUpright = landscapeHeld
            landscapeHeld = false
            if (turnedUpright && full && following) {
                autoCollapsed = true
                return Action.Collapse
            }
        } else if (!landscapeHeld) {
            if (full) landscapeHeld = true
            else if (inline && (autoCollapsed || rotateToExpand)) {
                landscapeHeld = true
                return Action.Expand
            }
        }
        return null
    }

    fun shouldResumeFollowing(): Boolean = autoCollapsed

    companion object {
        fun tilt(degrees: Int): Tilt? = when (degrees) {
            in 70..110, in 250..290 -> Tilt.Landscape
            in 0..20, in 160..200, in 340..359 -> Tilt.Portrait
            else -> null
        }
    }
}
