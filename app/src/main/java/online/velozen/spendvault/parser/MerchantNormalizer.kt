package online.velozen.spendvault.parser

/**
 * Turns a raw merchant span into (a) a canonical lookup [key] used for caching/dictionary
 * matching, and (b) a tidy [display] fallback name. Pure Kotlin. docs/DESIGN.md §3.2.
 */
object MerchantNormalizer {

    // Dropped when building the matching key (aggressive) so "SWIGGY STORES" == "Swiggy".
    private val keyNoise = setOf(
        "pvt", "ltd", "limited", "private", "inc", "llp", "co", "corp", "india", "in", "the",
        "payments", "payment", "pay", "bnpl", "technologies", "technology", "tech", "services",
        "service", "solutions", "retail", "stores", "store", "online", "digital", "enterprises",
        "enterprise", "company", "merchant",
    )
    // Dropped from the display name (minimal — keep brand words intact).
    private val displayNoise = setOf("pvt", "ltd", "limited", "private", "inc", "llp")

    /** "NETFLIX via UPI Autopay mandate", "ASHA from UPI App": how it was paid, not who was paid. */
    private val upiSuffix = Regex("(?i)\\s+(?:via|from)\\s+UPI\\s+(?:app|auto\\s?pay)\\b.*$")

    /** Whether [name] still carries the bank's wording about how it was paid. */
    fun hasUpiSuffix(name: String): Boolean = upiSuffix.containsMatchIn(name)

    /**
     * Strips a payment-aggregator prefix before a '*' (e.g. "RAZ*Swiggy", "CAS*Swiggy",
     * "PAYU*Bookmyshow" → keep the part after the last '*') so the real brand is matched.
     */
    private fun stripAggregator(span: String): String {
        val raw = span.replace(upiSuffix, "").ifBlank { span }
        return if (raw.contains('*')) {
            val before = raw.substringBefore('*').trim()
            val after = raw.substringAfterLast('*').trim()
            // "LEETCODE*CO": the brand comes first and the rest is a cut-off suffix.
            if (after.count(Char::isLetterOrDigit) < 4 && before.length > 4) before else after.ifBlank { raw }
        } else {
            raw
        }
    }

    /** Canonical, spaceless, lowercase key, e.g. "swiggystores@hdfc" → "swiggy". */
    fun key(raw: String): String =
        stripAggregator(raw).substringBefore('@')
            .lowercase()
            .replace(Regex("[^a-z0-9 ]"), " ")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() && it !in keyNoise && !it.all { c -> c.isDigit() } }
            .joinToString("")
            .take(28)

    /** Human fallback name when no dictionary/web match exists, e.g. "swiggy.stores" → "Swiggy Stores". */
    fun display(raw: String): String {
        val words = stripAggregator(raw).substringBefore('@')
            .replace(Regex("[._/]"), " ")
            .replace(Regex("[^A-Za-z0-9 &]"), " ")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() && it.lowercase() !in displayNoise }
        val titled = words.joinToString(" ") { w ->
            if (w.length <= 3 && w == w.uppercase()) w // keep short acronyms (KFC, HP)
            else w.lowercase().replaceFirstChar { it.uppercaseChar() }
        }
        return titled.trim().ifBlank { raw.trim() }.take(40)
    }
}
