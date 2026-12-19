package com.github.avbox.osc.util

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal val referenceHomeCardLayouts = listOf(1, 0, 5, 6, 2, 8, 14, 7, 10, 11, 12, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37)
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

object HomeCardSettings {
    private const val KEY = "home_card_layouts_v1"
    private val mutableConfig = MutableStateFlow(KV.get(KEY, "{}"))
    val config = mutableConfig.asStateFlow()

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
