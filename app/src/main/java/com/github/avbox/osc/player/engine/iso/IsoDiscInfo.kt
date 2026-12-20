package com.github.avbox.osc.player.engine.iso

data class IsoDiscTitle(
    val name: String,
    val durationMs: Long,
    val segmentCount: Int,
    val chaptersMs: List<Long>,
    val audioLanguages: List<String>,
    val subtitleLanguages: List<String>,
)

data class IsoDiscInfo(val titles: List<IsoDiscTitle>, val current: IsoDiscTitle)

internal data class IsoPlayableTitle(
    val playlist: IsoPlaylist,
    val targets: List<IsoPlayTarget>,
) {
    val title = IsoDiscTitle(
        playlist.name, playlist.durationMs, targets.size, playlist.chaptersMs,
        playlist.streams.filterNot { it.subtitle }.mapNotNull { it.language }.distinct(),
        playlist.streams.filter { it.subtitle }.mapNotNull { it.language }.distinct(),
    )
}

internal fun playableTitles(playlists: List<IsoPlaylist>, targets: List<IsoPlayTarget>): List<IsoPlayableTitle> =
    playlists.asSequence()
        .filter { it.durationMs > 0L && it.segments.all { segment -> segment.durationMs > 0L } }
        .mapNotNull { playlist ->
            matchPlaylistSegments(playlist, targets)?.let { IsoPlayableTitle(playlist, it) }
        }
        .sortedByDescending { uniqueDurationMs(it.playlist) }
        .toList()
