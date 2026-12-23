package com.github.avbox.osc.api

import com.github.avbox.osc.bean.DanmuEpisodeNumber
import com.github.avbox.osc.bean.VodInfo
import org.json.JSONObject

/** LogVar labels can include a platform prefix, a year, and an episode name. */
internal object DanmuMatches {
    data class Match(val id: String, val label: String, val number: Int)

    private val season = Regex("""(?i)第\s*([零〇一二两兩三四五六七八九十百\d]+)\s*季|S(\d+)(?=E|\b)""")
    private val provider = Regex("""(?:【[^】]+】(?:\s*from\s+.*)?|\s+from\s+.*)$""")
    private val year = Regex("""[\[(（【]\s*((?:19|20)\d{2})\s*[\])）】]""")
    private val invisible = Regex("[\u200B-\u200F\u2060\uFEFF\u00AD]")
    private const val quality = """(?:[48]K|2160P|1080[PI]|720P|HDR10[+]?|HDR|UHD|HD|HEVC|H\.?265|蓝光|超清|高清|杜比视界|完结|更新至\d+集)"""
    private val tag = Regex("""(?i)[\[(（【]\s*$quality\s*[\])）】]""")
    private val tail = Regex("""(?i)(?:[\s|·._-]+$quality)+$""")
    private val source = Regex("""^【[^】]+】\s*""")
    private val numbered = Regex("""(?:^|[_\s.-])(\d{1,3})(?=$|[_\s.-])""")
    private val safeId = Regex("""[a-zA-Z0-9_-]{1,96}""")

    fun queryTitle(title: String): String = title.replace(invisible, "").replace(year, " ")
        .replace(tag, " ").trim().replace(tail, "").trim().replace(Regex("""\s+"""), " ").ifBlank { title.trim() }

    fun withoutSeason(value: String) = queryTitle(value).replace(season, "").trim()

    fun seriesTitle(name: String): String = name.replace(provider, "").trim().ifBlank { name }

    private fun base(value: String) = queryTitle(value).replace(season, "").filterNot { it.isWhitespace() }
    private fun yearOf(value: String) = year.find(value)?.groupValues?.get(1)?.toIntOrNull()

    private fun seasonOf(value: String): Int? {
        val tag = season.find(value) ?: return DanmuEpisodeNumber.season(value)
        return tag.groupValues[2].toIntOrNull()
            ?: DanmuEpisodeNumber.parse("第" + tag.groupValues[1] + "集").takeIf { it > 0 }
    }

    private fun number(label: String): Int {
        val text = label.replace(source, "")
        return DanmuEpisodeNumber.parse(text).takeIf { it > 0 }
            ?: numbered.find(text)?.groupValues?.get(1)?.toIntOrNull() ?: -1
    }

    fun episodeLabel(vod: VodInfo, name: String?): String {
        val label = name.orEmpty().trim()
        val disk = com.github.avbox.osc.bean.DiskFileLabel
        if (disk.isVideo(label) || label.contains("第") && label.contains("集") || disk.hasBracketedEpisode(label)) {
            val parsed = disk.parse(label, null)
            parsed.episode?.let { n ->
                return (parsed.season?.let { "S$it " } ?: "") + "第${n}集"
            }
        }
        val episodes = vod.seriesMap?.get(vod.playFlag) ?: return label
        if (episodes.size < 2 || vod.playIndex !in episodes.indices || number(label) > 0) return label
        if (label.contains("期") || label.contains("预告") || label.contains("花絮") ||
            Regex("""\d{4,}""").containsMatchIn(label)) return label
        val index = if (vod.reverseSort) episodes.size - vod.playIndex else vod.playIndex + 1
        return "第" + index + "集"
    }

    fun select(body: String, title: String, episode: String, yearHint: Int = 0, preferred: String? = null): List<Match> {
        val root = JSONObject(body)
        val shows = root.optJSONArray("animes") ?: root.optJSONArray("anime") ?: root.optJSONArray("data")
        val wanted = number(episode)
        val target = base(title)
        if (target.isEmpty()) return emptyList()
        val wantedSeason = seasonOf(episode) ?: seasonOf(title) ?: 1
        val taggedYear = yearOf(title)
        val preferredYear = taggedYear ?: yearHint.takeIf { it in 1900..2099 }
        val chosen = mutableListOf<Match>()
        val exact = mutableListOf<Match>()
        val matches = mutableListOf<Match>()
        for (i in 0 until (shows?.length() ?: 1)) {
            val row = (if (shows == null) root else shows.optJSONObject(i)) ?: continue
            val show = row.optJSONObject("bangumi") ?: row
            val name = show.optString("animeTitle").ifBlank { row.optString("animeTitle") }
            val showTitle = seriesTitle(name)
            if (name.isNotBlank() && !base(showTitle).equals(target, true)) continue
            val showYear = yearOf(showTitle)
            if (taggedYear != null && showYear != null && taggedYear != showYear) continue
            val showSeason = seasonOf(name)
            if (showSeason != null && showSeason != wantedSeason) continue
            val rows = show.optJSONArray("episodes") ?: continue
            val film = show.optString("type").contains("电影") || show.optString("typeDescription").contains("电影") ||
                show.optString("type").equals("movie", true)
            for (j in 0 until rows.length()) {
                val item = rows.optJSONObject(j) ?: continue
                val id = item.optString("episodeId").ifEmpty { item.optString("id") }
                if (!safeId.matches(id)) continue
                val label = item.optString("episodeTitle").ifEmpty { item.optString("title") }
                if ((seasonOf(label) ?: showSeason ?: 1) != wantedSeason) continue
                val found = number(label).takeIf { it > 0 } ?: item.optInt("episodeNumber", -1)
                val same = when {
                    film -> wanted <= 1 && label.contains("粤语") == episode.contains("粤语")
                    wanted > 0 -> wanted == found
                    episode.isBlank() -> j == 0
                    label.replace(source, "").equals(episode, true) -> true
                    else -> false
                }
                if (same) {
                    val bucket = when {
                        preferred == name -> chosen
                        preferredYear != null && preferredYear == showYear -> exact
                        else -> matches
                    }
                    bucket.add(Match(id, label, found))
                    break
                }
            }
        }
        return (chosen + exact.ifEmpty { matches }).distinctBy { it.id }
    }
}
