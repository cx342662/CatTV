package com.github.avbox.osc.sourcedata

import android.os.Handler
import org.json.JSONObject

internal class FirstPlayResult(
    private val target: SourceChannel<JSONObject?>,
    private val handler: Handler,
) : SourceChannel<JSONObject?>() {
    private var retry: Runnable? = null
    private var waiting = 1
    private var error: JSONObject? = null

    fun arm(again: () -> Unit) {
        val task = Runnable {
            if (waiting == 1) {
                waiting = 2
                again()
            }
        }
        retry = task
        handler.postDelayed(task, 5000L)
    }

    override fun setValue(value: JSONObject?) {
        if (waiting == 0) return
        val valid = value != null && value.optString("msg").isEmpty() &&
            value.optString("url").trim() !in listOf("", "null", "[]")
        if (!valid) {
            if (value != null) error = value
            if (--waiting > 0) return
        }
        waiting = 0
        retry?.let { handler.removeCallbacks(it) }
        retry = null
        target.setValue(if (valid) value else error)
    }
}
