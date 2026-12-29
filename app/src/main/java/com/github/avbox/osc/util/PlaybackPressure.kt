package com.github.avbox.osc.util

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

internal object PlaybackPressure {
    private val requests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val cancellations = requests.asSharedFlow()
    @Volatile private var until = 0L
    fun constrained() = android.os.SystemClock.elapsedRealtime() < until

    fun trim() {
        until = android.os.SystemClock.elapsedRealtime() + 30_000
        cancelPreload()
    }

    fun cancelPreload() {
        requests.tryEmit(Unit)
    }
}
