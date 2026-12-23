package com.github.avbox.osc.player

/** Only hide MPV's own captions when an attached overlay can actually draw their text. */
internal class MpvSubtitleOutput(private val nativeVisible: (Boolean) -> Unit) {
    private var sink: ((String) -> Unit)? = null
    private var visible = true

    private fun showNative(value: Boolean) {
        if (visible == value) return
        nativeVisible(value)
        visible = value
    }

    fun attach(output: (String) -> Unit, text: String) {
        sink = output
        update(text)
    }

    fun update(text: String) {
        val output = sink ?: return
        output(text)
        showNative(text.isBlank())
    }

    fun hide() {
        sink = null
        showNative(false)
    }

    fun detach(output: (String) -> Unit) {
        if (sink === output) reset()
    }

    fun reset() {
        sink = null
        showNative(true)
    }
}
