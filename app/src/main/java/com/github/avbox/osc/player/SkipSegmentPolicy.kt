package com.github.avbox.osc.player

internal enum class SkipSegmentKind { INTRO, OUTRO }

internal data class SkipSegment(val kind: SkipSegmentKind, val startMs: Long, val endMs: Long)

internal sealed interface SkipLookup {
    data object Loading : SkipLookup
    data object MissingMetadata : SkipLookup
    data object TitleSearchAvailable : SkipLookup
    data object DisabledSegments : SkipLookup
    data object Unmatched : SkipLookup
    data object NoData : SkipLookup
    data object Failed : SkipLookup
    data class Found(val segments: List<SkipSegment>) : SkipLookup
}

internal fun interface SkipPlan {
    suspend fun lookup(duration: Long, onPartial: (SkipLookup.Found) -> Unit): SkipLookup

    companion object {
        fun fixed(result: SkipLookup) = SkipPlan { _, _ -> result }
    }
}

internal object SkipSegmentPolicy {
    fun validated(segments: List<SkipSegment>, durationMs: Long, referenceDurationMs: Long? = null): List<SkipSegment> {
        if (durationMs <= 0) return emptyList()
        if (referenceDurationMs != null) {
            if (referenceDurationMs <= 0) return emptyList()
            val tolerance = maxOf(30_000L, durationMs / 100 * 3)
            val difference = if (durationMs >= referenceDurationMs) durationMs - referenceDurationMs else referenceDurationMs - durationMs
            if (difference > tolerance) return emptyList()
        }
        val valid = segments.distinct().filter {
            it.startMs >= 0 && it.endMs > it.startMs && it.endMs <= durationMs &&
                it.endMs - it.startMs <= durationMs / 2
        }.sortedBy { it.startMs }
        return valid.filter { candidate -> valid.none { other ->
            candidate != other && candidate.startMs < other.endMs && other.startMs < candidate.endMs
        } }
    }

    // A seek to the duration is not guaranteed to generate a completion event.
    // Some sources round down to whole seconds. Keep longer tails for post-credit scenes.
    fun skip(
        segment: SkipSegment,
        positionMs: Long,
        durationMs: Long,
        hasNext: Boolean,
        complete: () -> Unit,
        seek: (Long) -> Unit,
    ): Boolean {
        if (positionMs !in segment.startMs until segment.endMs || segment.endMs > durationMs) return false
        val terminal = segment.kind == SkipSegmentKind.OUTRO && durationMs - segment.endMs < 1000L
        when {
            !terminal -> seek(segment.endMs)
            hasNext -> complete()
            // Let the decoder play out the last frames of a standalone film or final episode.
            positionMs < durationMs - 350L -> seek(durationMs - 350L)
        }
        return true
    }

    fun active(segments: List<SkipSegment>, positionMs: Long): SkipSegment? =
        segments.singleOrNull { positionMs >= it.startMs && positionMs < it.endMs }
}
