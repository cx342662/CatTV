package com.github.avbox.osc.ui.page

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.github.avbox.osc.R

internal enum class DockItem(
    val id: Int,
    @StringRes val label: Int,
    @DrawableRes val icon: Int,
    val page: AppTab? = null,
) {
    HOME(0, AppTab.HOME.labelRes, AppTab.HOME.icon, AppTab.HOME),
    BRANDS(1, AppTab.BRANDS.labelRes, AppTab.BRANDS.icon, AppTab.BRANDS),
    RECORDS(2, AppTab.RECORDS.labelRes, AppTab.RECORDS.icon, AppTab.RECORDS),
    MINE(3, AppTab.SETTINGS.labelRes, AppTab.SETTINGS.icon, AppTab.SETTINGS),
    LIVE(4, R.string.common_live, R.drawable.ic_dock_live),
    DRAMA(5, R.string.short_play_title, R.drawable.ic_tab_short_play);

    companion object {
        val defaults = listOf(HOME, BRANDS, LIVE, RECORDS, MINE)

        fun decode(value: Int): List<DockItem> {
            val digits = value.toString()
            if (digits.length !in 2..(defaults.size + 1) || digits.first() != '9') return defaults
            return digits.drop(1).map { digit ->
                entries.firstOrNull { it.id == digit.digitToIntOrNull() } ?: return defaults
            }.takeIf { it.distinct().size == it.size } ?: defaults
        }
    }
}

internal fun List<DockItem>.encodeDock() = fold(9) { value, item -> value * 10 + item.id }

internal fun List<DockItem>.assignDock(index: Int, item: DockItem): List<DockItem> {
    if (index !in indices || this[index] == item) return this
    val old = indexOf(item)
    return toMutableList().apply {
        if (old >= 0) this[old] = this[index]
        this[index] = item
    }
}

internal fun List<DockItem>.removeDock(index: Int): List<DockItem> =
    if (size > 1 && index in indices) filterIndexed { i, _ -> i != index } else this

internal fun List<DockItem>.addDock(item: DockItem): List<DockItem> =
    if (size < DockItem.defaults.size && item !in this) this + item else this

internal fun List<DockItem>.visibleDock(hideLive: Boolean): List<DockItem> =
    if (hideLive) (this - DockItem.LIVE).ifEmpty { listOf(DockItem.HOME) } else this

internal fun List<DockItem>.activeSlot(pageIndex: Int) = indexOfFirst { it.page?.ordinal == pageIndex }

internal fun DockItem.open(selectTab: (Int) -> Unit, openLive: () -> Unit, openDrama: () -> Unit) {
    when (this) {
        DockItem.LIVE -> openLive()
        DockItem.DRAMA -> openDrama()
        else -> selectTab(requireNotNull(page).ordinal)
    }
}
