package com.github.avbox.osc.ui.music

internal data class MusicTrackLabel(val title: String, val subtitle: String)

private val trackDivider = Regex("\\s+[-–—]\\s+")

internal fun musicTrackLabel(raw: String, performer: String): MusicTrackLabel {
    val text = raw.trim()
    val parts = trackDivider.split(text, limit = 2)
    val singer = performer.trim()
    if (parts.size != 2 || parts.any { it.isBlank() }) return MusicTrackLabel(text, "")
    val (first, second) = parts
    return when {
        first.equals(singer, true) -> MusicTrackLabel(second, "")
        second.equals(singer, true) -> MusicTrackLabel(first, "")
        else -> MusicTrackLabel(first, second)
    }
}

internal fun MusicPlayerState.trackLabel(index: Int): MusicTrackLabel =
    musicTrackLabel(queue.getOrNull(index).orEmpty(), artist.ifBlank { title })
