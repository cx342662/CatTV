package com.github.avbox.osc.util

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser

internal data class HomeRow(
    val key: String,
    val categoryId: String? = null,
    val categoryTitle: String? = null,
    val shelf: HomeShelf? = null,
    val visible: Boolean = true,
    val customTitle: String? = null,
    val motion: PosterEffect? = null,
) {
    companion object {
        const val RECOMMENDED = "recommendations"
        const val BRANDS = "brands"
        fun shelf(type: HomeShelf) = HomeRow("shelf_${type.name}", shelf = type, visible = type.defaultVisible)
    }
}

internal fun homeTitle(text: String?): String? =
    text?.trim()?.filterNot { it.isISOControl() || it == '\u2028' || it == '\u2029' }?.trim()?.takeIf { it.isNotBlank() }

internal fun defaultHomeRows(categories: List<HomeRow>): List<HomeRow> = buildList {
    add(HomeRow.shelf(HomeShelf.CATEGORIES))
    add(HomeRow(HomeRow.RECOMMENDED))
    addAll(categories.take(3))
    add(HomeRow.shelf(HomeShelf.PLATFORMS))
    add(HomeRow.shelf(HomeShelf.POPULAR))
    add(HomeRow(HomeRow.BRANDS))
    addAll(categories.drop(3))
    add(HomeRow.shelf(HomeShelf.STREAMING))
}

internal fun orderedHomeRows(
    config: String, source: String, defaults: List<HomeRow>,
    settings: Map<HomeShelf, ShelfPlacement> = homeShelves(config, source),
): List<HomeRow> {
    data class Entry(val visible: Boolean, val title: String?, val motion: PosterEffect?)
    val saved = runCatching {
        val array = JsonParser.parseString(config).asJsonObject.getAsJsonArray("@rows:$source")
            ?: return@runCatching emptyMap<String, Entry>()
        array.associate { element ->
            val entry = element.asJsonObject
            val title = entry["title"]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
            val motion = PosterEffect.decode(entry["motion"]?.takeIf { it.isJsonPrimitive }?.asString)
            entry["key"].asString to Entry(entry["visible"].asBoolean, homeTitle(title), motion)
        }
    }.getOrDefault(emptyMap())
    val available = defaults.associateBy { it.key }
    val keys = saved.keys.filter { it in available }.toMutableList()
    if (keys.isEmpty()) keys.addAll(available.keys) else {
        defaults.forEachIndexed { index, row ->
            if (row.key !in saved) {
                val next = defaults.drop(index + 1).firstOrNull { it.key in saved }
                val at = when {
                    row.shelf == HomeShelf.CATEGORIES -> 0
                    next == null -> keys.size
                    else -> keys.indexOf(next.key)
                }
                keys.add(at, row.key)
            }
        }
    }
    return keys.map { key ->
        val row = available.getValue(key)
        row.copy(
            visible = row.shelf?.let { settings.getValue(it).visible } ?: saved[key]?.visible ?: true,
            customTitle = saved[key]?.title,
            motion = saved[key]?.motion,
        )
    }
}

internal fun saveHomeRows(
    config: String, source: String, rows: List<HomeRow>, reset: Boolean, categoryStyle: CategoryStyle = CategoryStyle.Auto,
): String {
    val settings = homeShelves(config, source, categoryStyle = categoryStyle)
    var next = config
    val records = JsonArray()
    for (row in rows) {
        records.add(JsonObject().apply {
            addProperty("key", row.key)
            addProperty("visible", row.visible)
            row.motion?.let { addProperty("motion", it.encode()) }
            homeTitle(row.customTitle)?.let { addProperty("title", it) }
        })
        val shelf = row.shelf ?: continue
        val choice = settings.getValue(shelf)
        if (choice.visible != row.visible) next = updateHomeShelf(next, shelf, choice.withVisibility(shelf, row.visible))
    }
    val root = runCatching { JsonParser.parseString(next).asJsonObject }.getOrElse { JsonObject() }
    if (reset) root.remove("@rows:$source") else root.add("@rows:$source", records)
    return root.toString()
}

internal fun moveHomeRow(rows: List<HomeRow>, from: Int, to: Int): List<HomeRow> {
    if (from !in rows.indices || to !in rows.indices || from == to) return rows
    return rows.toMutableList().apply { add(to, removeAt(from)) }
}
