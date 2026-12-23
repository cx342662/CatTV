package com.github.avbox.osc.bean

internal data class DiskFileLabel(
    val season: Int?,
    val episode: Int?,
    val metadata: String,
) {
    fun conflictsWith(other: DiskFileLabel): Boolean =
        (season != null && other.season != null && season != other.season) ||
            (episode != null && other.episode != null && episode != other.episode)

    companion object {
        private val videoExtension = Regex("""(?i)\.(mkv|mp4|m4v|avi|mov|webm|m2ts|ts|flv|wmv|rmvb|mpg|mpeg|iso|strm)(?=$|[\s\[（(])""")
        private val size = Regex("""(?i)\d+(?:\.\d+)?\s*[KMGT]i?B\b""")
        private val quality = Regex("""(?i)(?:2160|1080|720|480)[pi]|(?<!\d)[48]K""")
        private val seasonAndEpisode = Regex("""(?i)(?:s(\d{1,2})[ ._-]*e(?:p)?|(?<!\d)(\d{1,2})x)[ ._-]*(\d{1,4})(?!\d)""")
        private val explicit = Regex("""(?i)第\s*([0-9零〇一二两兩三四五六七八九十百]+)\s*[集话話期]|(?<![a-z])(?:episodes?|ep|e)[ ._-]*(\d{1,4})(?!\d)""")
        private val bracketed = Regex("""[\[【(（]\s*(\d{1,3})\s*[\]】)）]""")
        private val numbered = Regex("""(?:^|[ ._\-]|(?<=[\u4e00-\u9fff]))(\d{1,3})(?=$|[ ._\-]*(?:[\[【(（]|(?i:2160p|1080p|720p|4k|web[ .-]?dl|bluray)))""")
        private val track = Regex("""(?i)(?:[hx][ ._-]?26[45]|AV1|(?:AAC|DTS|DDP|AC3)?[ ._-]?[257]\.1|\d+bit|\d+fps)""")

        private val absoluteTag = Regex("""第\s*([0-9]{1,4})\s*[集话話]""")
        private val looseNumber = Regex("""(?:^|[\s._\-\]\u4e00-\u9fff])(\d{2,3})(?=[ ._\-一-龥]|$)""")
        private val subtitleExtension = Regex("""(?i)\.(?:ass|ssa|srt|vtt|sub|sup|idx|smi)$""")
        private val year = Regex("""(?<!\d)(19|20)\d{2}(?!\d)""")
        private val number = Regex("""(?<!\d)\d{1,4}(?!\d)""")

        fun forMatching(name: String?): DiskFileLabel {
            if (name.isNullOrBlank() || StreamLabels.isQuality(name)) return DiskFileLabel(null, null, "")
            val title = name.trim().replace(subtitleExtension, "")
            val label = parse(title, null)
            if (label.episode != null || label.season != null) return label
            val stem = title.take(videoExtension.find(title)?.range?.first ?: title.length)
                .replace(size, " ").replace(track, " ").replace(quality, " ").replace(year, " ")
            val ordinal = number.findAll(stem).singleOrNull()?.value?.toIntOrNull()
            return label.copy(episode = ordinal)
        }

        fun hasBracketedEpisode(name: String) = bracketed.containsMatchIn(name)

        fun isVideo(name: String?) = name != null && videoExtension.containsMatchIn(name)

        fun parse(name: String, note: String?): DiskFileLabel {
            val ext = videoExtension.find(name)
            val stem = name.take(ext?.range?.first ?: name.length).trim()
            val match = seasonAndEpisode.find(stem)
            val season = match?.groupValues?.drop(1)?.take(2)?.firstNotNullOfOrNull { it.toIntOrNull() }
                ?: DanmuEpisodeNumber.season(stem)
            val absolute = absoluteTag.find(stem)?.groupValues?.get(1)?.toIntOrNull()
            val episode = absolute ?: match?.groupValues?.get(3)?.toIntOrNull()
                ?: episodeTag(stem) ?: shorthand(stem)
                ?: note?.trim()?.takeIf { explicit.matches(it) }?.let(::episodeTag)
            val metadata = listOfNotNull(
                ext?.groupValues?.get(1)?.uppercase(),
                quality.find(name)?.value?.uppercase(),
                size.find(name)?.value ?: size.find(note.orEmpty())?.value,
            ).joinToString(" · ")
            return DiskFileLabel(season, episode?.takeIf { it > 0 }, metadata)
        }

        private fun episodeTag(text: String): Int? {
            val match = explicit.find(text) ?: return null
            val token = match.groupValues[1]
            return if (token.isEmpty()) match.groupValues[2].toIntOrNull()
            else token.toIntOrNull() ?: DanmuEpisodeNumber.parse(match.value)
        }

        private fun shorthand(stem: String): Int? {
            val normalized = stem.replace(size, " ").replace(track, " ").trim()
            val tag = bracketed.find(normalized) ?: numbered.find(normalized)
                ?: looseNumber.findAll(normalized.replace(quality, " ")).lastOrNull() ?: return null
            val digits = tag.groupValues[1]
            // A lone digit after a movie title is usually a sequel. Never use the row index.
            if (tag.range.first > 0 && digits.length == 1 && tag.value.first() !in "[【(（") return null
            return digits.toIntOrNull()?.takeUnless { it in setOf(264, 265, 480, 720) && digits != normalized }
        }
    }
}
