package online.velozen.spendvault.parser

/**
 * Maps a counterparty to a category id using keyword rules (most specific match by
 * longest keyword wins). Rules are loaded from the DB; a user re-categorisation adds
 * a USER rule. docs/DESIGN.md §5.
 */
class Categorizer(private val rules: List<Rule>) {

    data class Rule(val matcher: String, val categoryId: Long)

    private val ordered = rules.sortedByDescending { it.matcher.length }

    fun categorize(counterparty: String): Long? {
        val hay = counterparty.lowercase()
        return ordered.firstOrNull { matches(hay, it.matcher) }?.categoryId
    }

    /** Short keywords must be whole words: "gas" is not in "Nagas", "mall" is not in "Small". */
    private fun matches(hay: String, matcher: String): Boolean {
        if (matcher.length > SHORT) return hay.contains(matcher)
        var at = hay.indexOf(matcher)
        while (at >= 0) {
            val end = at + matcher.length
            val startsWord = at == 0 || !hay[at - 1].isLetterOrDigit()
            val endsWord = end == hay.length || !hay[end].isLetterOrDigit()
            if (startsWord && endsWord) return true
            at = hay.indexOf(matcher, at + 1)
        }
        return false
    }

    private companion object {
        const val SHORT = 4
    }
}
