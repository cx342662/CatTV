package com.github.avbox.osc.net

import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.util.StringUtils

object SearchSettings {

    fun isExactMatch(title: String?, keyword: String?): Boolean {
        val normalized = normalize(title)
        return normalized.isNotEmpty() && normalized == normalize(keyword)
    }

    internal fun normalize(text: String?): String = StringUtils.normalizeTitle(text)

    internal fun matches(videos: List<Movie.Video>, keyword: String, exact: Boolean): List<Movie.Video> {
        val title = normalize(keyword)
        val same = ArrayList<Movie.Video>()
        val annotated = ArrayList<Movie.Video>()
        val others = ArrayList<Movie.Video>()
        for (video in videos) {
            when {
                title.isNotEmpty() && video.name?.trim() == keyword -> same.add(video)
                title.isNotEmpty() && normalize(video.name) == title -> annotated.add(video)
                !exact -> others.add(video)
            }
        }
        same.addAll(annotated)
        same.addAll(others)
        return same
    }
}
