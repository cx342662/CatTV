package com.github.avbox.osc.util

internal class LocalRatingKey(
    private val legacy: () -> String?,
    private val removeLegacy: () -> Unit,
    private val local: () -> String?,
    private val save: (String?) -> Boolean,
) {
    private fun oldValue(): String? = try {
        legacy()
    } catch (_: RuntimeException) {
        null
    }

    private fun discardOldValue() {
        try {
            removeLegacy()
        } catch (_: RuntimeException) {
            return
        }
    }

    @Synchronized
    fun read(): String? {
        val previous = oldValue()
        val current = try {
            local()
        } catch (_: RuntimeException) {
            return previous
        }
        if (previous != null) {
            if (current == null && previous.isNotBlank()) {
                write(previous)
                return previous
            }
            discardOldValue()
        }
        return current
    }

    @Synchronized
    fun write(value: String?): Boolean {
        return try {
            if (!save(value) || local() != value) return false
            if (oldValue() != null) discardOldValue()
            true
        } catch (_: RuntimeException) {
            false
        }
    }
}
