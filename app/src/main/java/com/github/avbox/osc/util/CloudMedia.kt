package com.github.avbox.osc.util

import com.github.avbox.osc.bean.DiskFileLabel
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.parser.Parser

internal object CloudMedia {
    private val video = setOf("mp4", "mkv", "avi", "ts", "mov", "webm", "m4v", "flv", "m2ts", "mpg",
        "mpeg", "wmv", "asf", "rmvb", "3gp", "m3u8", "mpd", "mts", "vob")
    private val images = listOf("jpg", "jpeg", "png", "webp")
    private val year = Regex("""(?<!\d)(?:19|20)\d{2}(?!\d)""")
    private val release = Regex("""(?i)(?<![a-z0-9])(?:[48]k|(?:2160|1080|720|480)[ip]|uhd|blu[ ._-]?ray|bdremux|remux|web[ ._-]?(?:dl|rip)|hd(?:tv|rip)|dvdrip|hevc|avc|[hx][ ._-]?26[45]|hdr10\+?|hdr|dolby[ ._-]?vision|国语|中英双字|中文字幕|中字)(?![a-z0-9])""")
    private val episode = Regex("""(?i)(?<![a-z])(?:s\d{1,2}[ ._-]*e(?:p)?|episodes?|ep|e|\d{1,2}x)[ ._-]*\d{1,4}(?!\d)|第\s*[0-9零〇一二两兩三四五六七八九十百]+\s*[集话話期]""")
    private val season = Regex("""(?i)(?<![a-z])(?:season|s)[ ._-]*(\d{1,2})(?!\d)|第\s*([0-9零〇一二两兩三四五六七八九十百]+)\s*季""")
    private val numeric = Regex("""^(?:\[(\d{1,3})]|\d{1,3})$""")
    private val bracket = Regex("""^(?:\[[^\]]{1,45}]|【[^】]{1,45}】)\s*""")
    private val tags = Regex("""(?i)[\[{](?:tmdb(?:id)?|imdb(?:id)?)[ :=_-]*(?:tt)?\d+[]}]""")
    private val tmdb = Regex("""(?i)[\[{]tmdb(?:id)?[ :=_-]*(\d+)[]}]""")
    private val bilingual = Regex("""^(.+[\u3400-\u9fff]\d*)\s+([A-Za-z][A-Za-z0-9 '\-:]+)$""")
    private val separators = Regex("""[._\s]+""")
    private val generic = setOf("dav", "movies", "movie", "tv", "tv shows", "videos", "video",
        "电影", "電影", "剧集", "劇集", "电视剧", "電視劇", "动漫", "動畫", "下载", "网盘")

    fun attachFiles(entries: List<LibraryItem>): List<LibraryItem> {
        val (media, siblings) = entries.partition { it.folder || it.title.substringAfterLast('.').lowercase() in video }
        val byName = siblings.associateBy { it.title.lowercase() }
        val onlyVideo = media.count { !it.folder } == 1
        return media.map { item ->
            val stem = (if (item.folder) item.title else item.title.substringBeforeLast('.')).lowercase()
            val candidates = buildList {
                add("$stem-poster")
                add(stem)
                if (!item.folder && onlyVideo) addAll(listOf("poster", "folder", "cover"))
                if (!item.folder && !onlyVideo && ("tvshow.nfo" in byName || episode.containsMatchIn(stem))) {
                    add("poster")
                }
            }
            val art = candidates.firstNotNullOfOrNull { name ->
                images.firstNotNullOfOrNull { ext -> byName["$name.$ext"]?.path }
            }
            val info = byName["$stem.nfo"] ?: if (onlyVideo && !item.folder) byName["movie.nfo"] else null
            item.copy(poster = art, nfo = info?.path)
        }
    }

    private fun clean(raw: String): Pair<String, String> {
        val plain = raw.replace(tags, " ").trim()
        val text = plain.replaceFirst(bracket, "").trimStart(' ', '.', '_', '-').takeIf {
            it.isNotBlank() && release.find(it)?.range?.first != 0 && episode.find(it)?.range?.first != 0
        } ?: plain
        val date = year.findAll(text).lastOrNull { it.range.first > 0 && text[it.range.first - 1] in " ._([（【-" }
        val end = listOfNotNull(date, release.find(text), episode.find(text), season.find(text))
            .minOfOrNull { it.range.first } ?: text.length
        val prefix = text.take(end).trim()
        val withoutGroup = prefix.replaceFirst(bracket, "").ifBlank { prefix }
        val title = withoutGroup.replace(separators, " ").trim(' ', '-', '[', ']', '(', ')', '（', '）', '【', '】')
        return title to date?.value.orEmpty()
    }

    fun identify(item: LibraryItem, root: String): LibraryItem {
        val stem = if (item.folder) item.title else item.title.substringBeforeLast('.')
        val parts = item.path.toHttpUrl().pathSegments.filter(String::isNotBlank)
        val base = root.toHttpUrl().pathSegments.filter(String::isNotBlank)
        val parents = parts.drop(base.size).dropLast(1).takeLast(2)
        val parent = parents.lastOrNull().orEmpty()
        val label = DiskFileLabel.parse(item.title, null)
        val file = clean(stem)
        val useParent = file.first.isBlank() || numeric.matches(file.first) ||
            file.first.lowercase() in setOf("movie", "video", "正片")
        val show = if (useParent) parents.asReversed().map(::clean).firstOrNull {
            it.first.isNotBlank() && it.first.lowercase() !in generic && !numeric.matches(it.first)
        } else null
        val title = show?.first ?: file.first
        if (title.isBlank() || (useParent && show == null)) return item.copy(metadata = LibraryMetadata(title = stem))
        val episodeNumber = label.episode?.takeIf {
            episode.containsMatchIn(stem) || numeric.matches(file.first) || season.containsMatchIn(parent)
        }
        val seasonNumber = label.season ?: if (episodeNumber != null)
            season.find(parent)?.groupValues?.drop(1)?.firstNotNullOfOrNull { it.toIntOrNull() } else null
        val date = file.second.ifBlank {
            show?.second ?: parents.asReversed().map(::clean).firstOrNull { it.first.equals(title, true) }?.second.orEmpty()
        }
        val series = episodeNumber != null || seasonNumber != null
        val id = tmdb.find(stem)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
        if (item.folder && date.isEmpty() && !series && id == null) return item
        val names = bilingual.matchEntire(title)?.groupValues
        return item.copy(year = date, metadata = LibraryMetadata(
            title = names?.get(1) ?: title, original = names?.get(2).orEmpty(),
            season = seasonNumber, episode = episodeNumber, tmdbId = id,
            mediaType = if (series) "tv" else if (id != null) "movie" else "",
            quality = if (item.folder) "" else label.metadata,
        ))
    }

    fun restore(account: LibraryAccount, item: LibraryItem): LibraryItem {
        val target = item.path.toHttpUrl()
        val parent = target.resolve(".") ?: return item
        return try {
            PersonalLibrary.list(account, parent.toString())
                .firstOrNull { it.path.toHttpUrl().encodedPath == target.encodedPath } ?: item
        } catch (_: java.io.IOException) {
            item
        } catch (_: PersonalLibrary.Status) {
            item
        } catch (_: IllegalArgumentException) {
            item
        }
    }

    fun detail(account: LibraryAccount, item: LibraryItem): LibraryItem {
        val url = item.nfo ?: return item
        val xml = try {
            account.client().newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) return item
                val data = response.peekBody(524289L).bytes()
                if (data.size > 524288) return item
                data.decodeToString()
            }
        } catch (_: java.io.IOException) { return item }
        val node = Jsoup.parse(xml, "", Parser.xmlParser()).selectFirst("movie,episodedetails,tvshow") ?: return item
        fun text(query: String) = node.selectFirst(query)?.text()?.trim().orEmpty()
        val meta = item.metadata
        val isMovie = node.tagName() == "movie"
        val name = if (node.tagName() == "episodedetails") text("showtitle") else text("title")
        val id = text("uniqueid[type=tmdb],tmdbid").toIntOrNull()?.takeIf { it > 0 && node.tagName() != "episodedetails" }
        return item.copy(
            year = text("year").takeIf { year.matches(it) } ?: item.year,
            overview = text("plot").ifBlank { item.overview },
            rating = text("rating").toDoubleOrNull()?.takeIf { it > 0 && it <= 10 } ?: item.rating,
            metadata = meta.copy(
                title = name.ifBlank { meta.title }, original = text("originaltitle").ifBlank { meta.original },
                genre = node.select("genre").eachText().joinToString(", "),
                actors = node.select("actor > name").eachText().joinToString(", "),
                director = node.select("director").eachText().joinToString(", "),
                season = text("season").toIntOrNull()?.takeIf { it >= 0 } ?: meta.season,
                episode = text("episode").toIntOrNull()?.takeIf { it > 0 } ?: meta.episode,
                tmdbId = id ?: meta.tmdbId, mediaType = if (isMovie) "movie" else "tv",
            ),
        )
    }
}
