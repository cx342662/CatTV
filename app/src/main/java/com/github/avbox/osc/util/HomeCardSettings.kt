package com.github.avbox.osc.util

import com.github.avbox.osc.bean.ChartFeed
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal val recommendationLayouts = 38..41
internal val referenceHomeCardLayouts = listOf(1, 0) + recommendationLayouts + listOf(5, 6, 2, 8, 14, 7, 10, 11, 12, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37)
internal val navigationCardLayouts = listOf(15, 16, 17, 18, 19)

internal fun homeCardLayout(serialized: String, source: String, section: String): Int = runCatching {
    if (!homeCardsEnabled(serialized)) return@runCatching -1
    val sections = JsonParser.parseString(serialized).asJsonObject.getAsJsonObject(source) ?: return@runCatching -1
    if (section == "@navigation") {
        val explicit = sections.get(section)?.asInt
        if (explicit != null) return@runCatching explicit.takeIf { it in navigationCardLayouts } ?: -1
        return@runCatching sections.entrySet().firstNotNullOfOrNull { (_, value) ->
            value.takeIf { it.isJsonPrimitive }?.asInt?.takeIf { it in navigationCardLayouts }
        } ?: -1
    }
    sections.get(section)?.asInt?.takeIf { it in referenceHomeCardLayouts } ?: -1
}.getOrDefault(-1)

internal fun updateHomeCardLayout(serialized: String, source: String, section: String, layout: Int): String {
    require(layout in referenceHomeCardLayouts || (section == "@navigation" && (layout in navigationCardLayouts || layout == -1)))
    val root = runCatching { JsonParser.parseString(serialized).asJsonObject }.getOrElse { JsonObject() }
    val sections = root.get(source)?.takeIf { it.isJsonObject }?.asJsonObject ?: JsonObject()
    sections.addProperty(section, layout)
    root.add(source, sections)
    return root.toString()
}

internal fun homeCardsEnabled(serialized: String): Boolean = runCatching {
    val root = JsonParser.parseString(serialized).asJsonObject
    root.get("@enabled")?.asBoolean ?: root.entrySet().any { it.value.isJsonObject }
}.getOrDefault(false)

internal fun toggleHomeCards(serialized: String, enabled: Boolean, currentLayout: String): String {
    val root = runCatching { JsonParser.parseString(serialized).asJsonObject }.getOrElse { JsonObject() }
    if (enabled && !homeCardsEnabled(serialized)) root.addProperty("@defaultLayout", currentLayout)
    root.addProperty("@enabled", enabled)
    return root.toString()
}

internal data class CardPresentation(val size: Int = 1, val title: Boolean = true, val year: Boolean = true)

internal fun cardPresentation(serialized: String, source: String, section: String): CardPresentation = runCatching {
    val value = JsonParser.parseString(serialized).asJsonObject.getAsJsonObject("@presentation")
        ?.getAsJsonObject(source)?.getAsJsonObject(section) ?: return@runCatching CardPresentation()
    CardPresentation(value.get("size")?.asInt?.coerceIn(0, 2) ?: 1,
        value.get("title")?.asBoolean ?: true, value.get("year")?.asBoolean ?: true)
}.getOrDefault(CardPresentation())

internal fun homeHeroVisible(serialized: String): Boolean = runCatching {
    JsonParser.parseString(serialized).asJsonObject.get("@heroVisible")?.asBoolean ?: true
}.getOrDefault(true)

internal enum class HomeShelf(val defaultVisible: Boolean = true) {
    CATEGORIES, PLATFORMS(false), POPULAR(false), STREAMING(false), ANIME;

    val hasFeeds get() = this != CATEGORIES && this != ANIME
}

internal enum class ShelfArea { CATEGORIES, PLATFORMS, POPULAR, STREAMING, BRANDS }
internal enum class ShelfSize { SMALL, MEDIUM, LARGE }

internal fun shelfSize(serialized: String, area: ShelfArea): ShelfSize = runCatching {
    val value = JsonParser.parseString(serialized).asJsonObject.get("@shelfSize_${area.name}")?.asString
    ShelfSize.entries.find { it.name == value }
}.getOrNull() ?: ShelfSize.MEDIUM

internal fun updateShelfSize(serialized: String, area: ShelfArea, size: ShelfSize): String {
    val root = runCatching { JsonParser.parseString(serialized).asJsonObject }.getOrElse { JsonObject() }
    val key = "@shelfSize_${area.name}"
    if (size == ShelfSize.MEDIUM) root.remove(key) else root.addProperty(key, size.name)
    return root.toString()
}

internal fun HomeShelf.catalog(): List<ChartFeed> = when (this) {
    HomeShelf.CATEGORIES, HomeShelf.ANIME -> emptyList()
    HomeShelf.POPULAR -> ChartFeed.charts
    HomeShelf.PLATFORMS, HomeShelf.STREAMING -> ChartFeed.platforms
}

internal data class ShelfPlacement(
    val visible: Boolean = true,
    val after: Int? = null,
    val order: List<ChartFeed> = emptyList(),
    val hidden: Set<ChartFeed> = emptySet(),
) {
    fun feeds(shelf: HomeShelf, includeHidden: Boolean = false): List<ChartFeed> {
        val allowed = shelf.catalog()
        return (order + allowed).distinct().filter { it in allowed && (includeHidden || it !in hidden) }
    }

    fun withVisibility(shelf: HomeShelf, enabled: Boolean) = copy(
        visible = enabled,
        hidden = if (enabled && feeds(shelf).isEmpty()) emptySet() else hidden,
    )

    fun move(shelf: HomeShelf, index: Int, delta: Int): ShelfPlacement {
        val feeds = feeds(shelf, includeHidden = true).toMutableList()
        if (index !in feeds.indices || index + delta !in feeds.indices) return this
        feeds.add(index + delta, feeds.removeAt(index))
        return copy(order = feeds)
    }

    companion object {
        const val END = -1
        const val MAX_ROW = 50
    }
}

private const val CATEGORY_VISIBLE = "@shelf_CATEGORIES_visible"

internal fun categoryDisplayStyle(serialized: String, preferred: CategoryStyle): CategoryStyle {
    val choice = runCatching { JsonParser.parseString(serialized).asJsonObject.get(CATEGORY_VISIBLE) }.getOrNull()
    if (choice == null || !choice.isJsonPrimitive || !choice.asJsonPrimitive.isBoolean) return preferred
    if (!choice.asBoolean) return CategoryStyle.Hidden
    return if (preferred.explicitlyShown) preferred else CategoryStyle.Classic
}

internal fun updateCategoryVisibility(serialized: String, style: CategoryStyle): String {
    val root = runCatching { JsonParser.parseString(serialized).asJsonObject }.getOrElse { JsonObject() }
    if (style == CategoryStyle.Auto) root.remove(CATEGORY_VISIBLE)
    else root.addProperty(CATEGORY_VISIBLE, style != CategoryStyle.Hidden)
    return root.toString()
}

internal fun homeShelves(
    serialized: String, source: String = "", horizontal: Boolean = true, categoryStyle: CategoryStyle = CategoryStyle.Auto,
): Map<HomeShelf, ShelfPlacement> {
    val root = runCatching { JsonParser.parseString(serialized).asJsonObject }.getOrElse { JsonObject() }
    val savedRows = root.get("@rows:$source")?.takeIf { it.isJsonArray }?.asJsonArray
    return HomeShelf.entries.associateWith { shelf ->
        val prefix = "@shelf_${shelf.name}"
        val visible = root.get("${prefix}_visible")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }
        val row = root.get("${prefix}_after")?.takeIf { it.isJsonPrimitive }?.asString?.toIntOrNull()
        fun list(field: String) = root.get("${prefix}_$field")?.takeIf { it.isJsonPrimitive }
            ?.asString?.split(',')?.mapNotNull { name -> shelf.catalog().find { it.name == name } }?.distinct().orEmpty()
        val enabled = visible?.asBoolean ?: when {
            shelf == HomeShelf.CATEGORIES -> horizontal && categoryStyle.visible(homeCardLayout(serialized, source, "@navigation") >= 15)
            shelf.hasFeeds && savedRows != null -> {
                val key = HomeRow.shelf(shelf).key
                val saved = savedRows.firstOrNull {
                    it.isJsonObject && it.asJsonObject.get("key")?.takeIf { value -> value.isJsonPrimitive }?.asString == key
                }?.asJsonObject?.get("visible")
                saved?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean ?: shelf.defaultVisible
            }
            else -> shelf.defaultVisible
        }
        ShelfPlacement(enabled, row?.takeIf { it in ShelfPlacement.END..ShelfPlacement.MAX_ROW },
            list("order"), list("hidden").toSet())
    }
}

internal fun updateHomeShelf(serialized: String, shelf: HomeShelf, placement: ShelfPlacement): String {
    val root = runCatching { JsonParser.parseString(serialized).asJsonObject }.getOrElse { JsonObject() }
    val prefix = "@shelf_${shelf.name}"
    root.addProperty("${prefix}_visible", placement.visible)
    root.addProperty("${prefix}_order", placement.order.joinToString(",") { it.name })
    root.addProperty("${prefix}_hidden", placement.hidden.joinToString(",") { it.name })
    val key = "${prefix}_after"
    if (placement.after == null) root.remove(key) else root.addProperty(key, placement.after)
    return root.toString()
}

internal fun discoverySlots(
    settings: Map<HomeShelf, ShelfPlacement>, count: Int, defaultRow: Int, includeCategories: Boolean = false,
): Map<Int, List<HomeShelf>> {
    val rows = HomeShelf.entries.filter { shelf ->
        val setting = settings.getValue(shelf)
        setting.visible && when (shelf) {
            HomeShelf.ANIME -> false
            HomeShelf.CATEGORIES -> includeCategories
            else -> setting.feeds(shelf).isNotEmpty()
        }
    }
    return rows.groupBy { shelf ->
        val default = when (shelf) {
            HomeShelf.CATEGORIES -> 0
            HomeShelf.STREAMING -> ShelfPlacement.END
            else -> defaultRow
        }
        (settings.getValue(shelf).after ?: default).coerceAtMost(count)
    }
}

object HomeCardSettings {
    private const val KEY = "home_card_layouts_v1"
    private val mutableConfig = MutableStateFlow(KV.get(KEY, "{}"))
    val config = mutableConfig.asStateFlow()

    internal fun setRows(source: String, rows: List<HomeRow>, reset: Boolean) {
        save(saveHomeRows(mutableConfig.value, source, rows, reset, CategoryPreferences.style))
    }

    internal fun setCategoryVisibility(style: CategoryStyle) {
        save(updateCategoryVisibility(mutableConfig.value, style))
    }

    internal fun setShelfSize(area: ShelfArea, size: ShelfSize) {
        save(updateShelfSize(mutableConfig.value, area, size))
    }

    internal fun setShelf(shelf: HomeShelf, placement: ShelfPlacement) {
        save(updateHomeShelf(mutableConfig.value, shelf, placement))
    }

    fun setHeroVisible(visible: Boolean) {
        val root = JsonParser.parseString(mutableConfig.value).asJsonObject
        root.addProperty("@heroVisible", visible)
        save(root.toString())
    }

    fun setEnabled(enabled: Boolean) {
        save(toggleHomeCards(mutableConfig.value, enabled, HomeSettings.layout.name))
        if (enabled) HomeSettings.layout = HomeSettings.HomeLayout.Horizontal else restoreLayout()
    }

    fun reset() {
        restoreLayout()
        save("{}")
    }

    private fun restoreLayout() {
        val name = runCatching { JsonParser.parseString(mutableConfig.value).asJsonObject.get("@defaultLayout")?.asString }.getOrNull()
        HomeSettings.HomeLayout.entries.firstOrNull { it.name == name }?.let { HomeSettings.layout = it }
    }

    private fun save(next: String) {
        check(KV.put(KEY, next))
        mutableConfig.value = next
    }

    internal fun setPresentation(source: String, section: String, value: CardPresentation) {
        val root = JsonParser.parseString(mutableConfig.value).asJsonObject
        val presentations = root.getAsJsonObject("@presentation") ?: JsonObject()
        val sections = presentations.getAsJsonObject(source) ?: JsonObject()
        sections.add(section, JsonObject().apply {
            addProperty("size", value.size); addProperty("title", value.title); addProperty("year", value.year)
        })
        presentations.add(source, sections)
        root.add("@presentation", presentations)
        save(root.toString())
    }

    fun apply(source: String, section: String, layout: Int) {
        val enabled = toggleHomeCards(mutableConfig.value, true, HomeSettings.layout.name)
        save(updateHomeCardLayout(enabled, source, section, layout))
        HomeSettings.layout = HomeSettings.HomeLayout.Horizontal
    }
}
