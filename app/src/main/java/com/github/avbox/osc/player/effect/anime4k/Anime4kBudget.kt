package com.github.avbox.osc.player.effect.anime4k

// RGBA8 intermediates plus the Media3 output pool. These are conservative ceilings
// for this effect alone, not estimates of the device's total free GPU memory.
internal class Anime4kBudget(memoryClassMb: Int, lowRam: Boolean, private val maxTextureSize: Int) {
    private val limit = when {
        lowRam || memoryClassMb <= 128 -> 32L
        memoryClassMb <= 256 -> 64L
        else -> 128L
    } * 1024 * 1024

    fun select(upscales: Int, plan: (Int) -> List<Anime4kPassIo>): Pair<Int, List<Anime4kPassIo>>? {
        // Keep the requested tier. Only drop the second 2x pass on very small sources.
        for (count in upscales downTo minOf(upscales, 1)) {
            val candidate = plan(count)
            if (fits(candidate)) return count to candidate
        }
        return null
    }

    fun fits(plan: List<Anime4kPassIo>): Boolean {
        var remaining = limit
        for (pass in plan) {
            val frame = pass.planned
            if (frame.width !in 1..maxTextureSize || frame.height !in 1..maxTextureSize) return false
            val count = when {
                frame.writesScreen -> OUTPUT_POOL_SIZE
                pass.createdTarget -> 1
                else -> continue
            }
            val pixels = frame.width.toLong() * frame.height
            if (pixels > remaining / (4 * count)) return false
            remaining -= pixels * 4 * count
        }
        return plan.isNotEmpty()
    }

    companion object {
        const val OUTPUT_POOL_SIZE = 3
    }
}
