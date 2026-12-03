package com.github.avbox.osc.ui.components

internal class BadgePattern private constructor(private val pattern: java.util.regex.Pattern) {
    fun matcher(value: String) = Match(pattern, value.take(4096))

    class Match(private val pattern: java.util.regex.Pattern, private val value: String) {
        fun find(): Boolean = try {
            pattern.matcher(BoundedInput(value, Budget())).find()
        } catch (_: BudgetExceeded) {
            false
        } catch (_: StackOverflowError) {
            false
        }
    }

    private class Budget { var remaining = 200_000 }
    private class BudgetExceeded : RuntimeException()
    private class BoundedInput(private val text: String, private val budget: Budget) : CharSequence {
        override val length: Int get() = text.length
        override fun get(index: Int): Char {
            if (--budget.remaining < 0) throw BudgetExceeded()
            return text[index]
        }
        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = BoundedInput(text.substring(startIndex, endIndex), budget)
        override fun toString(): String = text
    }

    companion object {
        fun compile(value: String): BadgePattern = BadgePattern(java.util.regex.Pattern.compile(value, java.util.regex.Pattern.CASE_INSENSITIVE))
    }
}
