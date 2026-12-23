package com.github.avbox.osc.sourcedata

import com.github.avbox.osc.bean.DiskFileLabel
import java.util.Locale

object SubtitleFilePicker {

    @JvmStatic
    fun pick(fileNames: List<String>?, episodeName: String?, fileNameHint: String?): Int {
        if (fileNames == null || fileNames.isEmpty()) return -1
        val wanted = DiskFileLabel.forMatching(episodeName)
        val labels = fileNames.map { DiskFileLabel.forMatching(it) }
        val eligible = fileNames.indices.filterNot { wanted.conflictsWith(labels[it]) }
        if (eligible.isEmpty()) return -1

        if (wanted.episode != null) {
            val numbered = eligible.filter { labels[it].episode == wanted.episode }
            val sameSeason = numbered.filter { wanted.season != null && labels[it].season == wanted.season }
            val candidates = sameSeason.ifEmpty { numbered }
            if (candidates.size == 1) return candidates.first()
            if (candidates.isNotEmpty()) {
                val hintVariant = variant(fileNameHint)
                if (hintVariant.isEmpty()) return -1
                return candidates.singleOrNull { variant(fileNames[it]) == hintVariant } ?: -1
            }
        }

        val hint = normalize(fileNameHint)
        if (hint.isNotEmpty()) {
            eligible.singleOrNull { normalize(fileNames[it]) == hint }?.let { return it }
        }
        return if (fileNames.size == 1) 0 else -1
    }

    private fun normalize(text: String?): String {
        val value = if (text == null) "" else text.trim { it <= ' ' }.lowercase(Locale.ROOT)
        val dot = value.lastIndexOf('.')
        return if (dot > 0) value.substring(0, dot) else value
    }

    private fun variant(text: String?): String {
        val value = normalize(text)
        return if (value.isEmpty()) "" else value.replace(Regex("\\d+"), "#")
    }
}
