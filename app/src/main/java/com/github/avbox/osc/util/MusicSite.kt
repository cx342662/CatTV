package com.github.avbox.osc.util

import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.bean.SourceInteraction

private val musicLabel = Regex(
    "音[乐樂]|music|[网網]易[云雲](?![盘盤])|酷狗|酷我|kugou|kuwo|spotify|[听聽]歌|歌[曲单單]|曲[库庫]",
)
private val spokenLabel = Regex(
    "[听聽](?:[书書]|小[说說])|有[声聲]|[评評][书書]|[广廣]播[剧劇]|播客|[电電][台臺]|audiobooks?|podcasts?",
)
private val musicVideo = Regex("ktv|卡拉ok|mv|演唱[会會]|[视視][频頻]|video|音[乐樂][剧劇]")
private val filmLabel = Regex("影[视視]|[电電]影|[电電][视視][剧劇]|[剧劇]集|[动動]漫|[综綜][艺藝]|短[剧劇]|movie|cinema")
private val settingsLabel = Regex("配置|[设設]置|手[动動]|config|settings")
private val soundtrack = Regex("(?:影[视視]|[电電]影|[电電][视視][剧劇]|[动動]漫)(?:原[声聲]|配[乐樂]|金曲|歌曲|主[题題]曲|插曲)|soundtracks?")
private val musicCategory = Regex("歌手|[专專][辑輯]|新歌|新碟|[热熱]歌|[单單]曲|金曲|曲[风風]|歌榜|artists?|albums?|playlists?|songs?")
private val regionalArtist = Regex("(?:[华華][语語]|[欧歐]美|日[韩韓]|日[语語]|[韩韓][语語]|港台|海外)(?:[男女]|[组組]合|[乐樂][队隊团團])")
private val artistCategory = Regex(".*(?:歌手|[艺藝]人|[组組]合|[乐樂][队隊团團]|artists?|singers?)|(?:其他|其它)?[男女]")

internal fun isArtistCategory(name: String?): Boolean {
    val value = label(name)
    return regionalArtist.matches(value) || artistCategory.matches(value)
}

private fun label(value: String?): String = value.orEmpty().filter { it.isLetterOrDigit() }.lowercase()

private fun filmCategory(value: String): Boolean = filmLabel.containsMatchIn(value.replace(soundtrack, ""))

private fun musicCategoryLabel(value: String): Boolean =
    musicLabel.containsMatchIn(value) || soundtrack.containsMatchIn(value)

private fun nonMusicLabel(value: String): Boolean =
    musicVideo.containsMatchIn(value) || filmCategory(value) || settingsLabel.containsMatchIn(value)

internal fun hasVideoLabel(text: String?): Boolean {
    val value = label(text)
    return musicVideo.containsMatchIn(value) || filmCategory(value)
}

private fun spokenOrAudio(value: String): Boolean =
    spokenLabel.containsMatchIn(value) || "音频" in value || "音頻" in value

// A spoken-word source can start in the audio player without getting the music home layout.
internal fun hasAudioLabel(text: String?): Boolean {
    val value = label(text)
    return !nonMusicLabel(value) && (musicCategoryLabel(value) || spokenOrAudio(value))
}

private fun apiLabel(api: String?): String {
    // Only inspect the provider or endpoint itself. Query parameters can mention unrelated categories.
    val path = api.orEmpty().substringBefore('?').substringBefore('#').trimEnd('/')
    val host = path.substringAfter("://", "").substringBefore('/').lowercase()
    if (host == "music.163.com" || host == "y.qq.com") return "music"
    return label(path.substringAfterLast('/'))
}

private fun SourceBean.labels() = listOf(label(name), label(key), apiLabel(api))

internal fun isAudioSite(site: SourceBean): Boolean {
    if (isMusicSite(site)) return true
    if (site.manualOnly || site.configurationCenter || SourceInteraction.requiresSelection(site)) return false
    val labels = site.labels()
    return labels.none(::nonMusicLabel) && labels.any(::spokenOrAudio)
}

internal fun SourceBean.resolveMusicSite(categories: List<String>): Boolean {
    resolvedMusicSite = null
    return isMusicSite(this, categories).also { resolvedMusicSite = it }
}

internal fun isMusicSite(site: SourceBean?, categories: List<String> = emptyList()): Boolean {
    if (site == null || site.manualOnly || site.configurationCenter || SourceInteraction.requiresSelection(site)) {
        return false
    }
    if (categories.isEmpty()) site.resolvedMusicSite?.let { return it }
    val identity = site.labels()
    if (identity.any { nonMusicLabel(it) || spokenLabel.containsMatchIn(it) }) return false
    val sections = (site.categories.orEmpty() + categories).map(::label).filter { it.isNotEmpty() }.distinct()
    if (sections.any(::filmCategory)) return false
    if (identity.any(::musicCategoryLabel)) return true

    // A single “音乐” tab, even if present in both sources, is not a music catalogue.
    val matches = sections.count {
        !musicVideo.containsMatchIn(it) && !spokenLabel.containsMatchIn(it) &&
            (musicCategoryLabel(it) || musicCategory.containsMatchIn(it) || regionalArtist.matches(it))
    }
    return matches >= 2 && matches * 2 >= sections.size
}
