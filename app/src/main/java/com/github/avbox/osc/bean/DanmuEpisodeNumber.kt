package com.github.avbox.osc.bean

internal object DanmuEpisodeNumber {
    private val seasonEpisode = Regex("""(?i)(?:s\d+\s*e|(?<!\d)\d{1,2}\s*x)\s*(\d+)""")
    private val labelled = Regex("""(?i)(?:第\s*|episodes?\s*|ep\.?\s*|e)(\d+)(?!\s*季)(?:\s*[集话話期]|\b)""")
    private val chinese = Regex("第\\s*([零〇一二两兩三四五六七八九十百]+)\\s*[集话話期]")
    private val leading = Regex("""^\s*(\d{1,4})(?!\s*[xX×]\s*\d)(?=\s|[.、_:\-集话話期]|$)""")

    private val seasonTag = Regex("""(?i)(?:s(\d{1,2})(?=e|\b)|\b(\d{1,2})x(?=\d)|第\s*(\d{1,2}|[零〇一二两兩三四五六七八九十]{1,3})\s*季)""")
    fun season(text: String): Int? = seasonTag.find(text)?.groupValues?.drop(1)
        ?.firstOrNull { it.isNotEmpty() }?.let { it.toIntOrNull() ?: chineseNumber(it) }

    fun acceptsFile(title: String, file: String, episode: String, anime: String, label: String): Boolean {
        val target = parse(episode)
        if (target <= 0 || parse(label.removePrefix(title).trimStart(' ', '_', '-', '.')) != target) return false
        if (parse(file.removePrefix(title)).let { it > 0 && it != target }) return false
        val expected = listOf(title, file, episode).mapNotNull(::season).distinct()
        val actual = listOf(anime, label).mapNotNull(::season).distinct()
        return expected.size <= 1 && actual.size <= 1 &&
            (expected.firstOrNull() ?: 1) == (actual.firstOrNull() ?: 1)
    }

    fun parse(text: String?): Int {
        val value = text?.trim().orEmpty()
        for (pattern in listOf(seasonEpisode, labelled)) {
            pattern.find(value)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }?.let { return it }
        }
        chinese.find(value)?.groupValues?.get(1)?.let { return chineseNumber(it) ?: -1 }
        return leading.find(value)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..999 } ?: -1
    }

    private fun chineseNumber(token: String): Int? {
        var total = 0
        var digits = 0
        for (ch in token) {
            if (ch == '十' || ch == '百') {
                total += digits.coerceAtLeast(1) * if (ch == '十') 10 else 100
                digits = 0
            } else {
                val n = when (ch) {
                    '〇' -> 0
                    '两', '兩' -> 2
                    else -> "零一二三四五六七八九".indexOf(ch)
                }
                if (n < 0) return null
                digits = digits * 10 + n
            }
            if (total + digits > 9999) return null
        }
        return (total + digits).takeIf { it > 0 }
    }
}
