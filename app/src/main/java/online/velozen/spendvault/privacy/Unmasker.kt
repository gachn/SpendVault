@file:OptIn(MaskingInternals::class)

package online.velozen.spendvault.privacy

/**
 * Local-only map from token id (`AMOUNT`, `NAME_2`, …) to the real value it replaced. Never sent
 * anywhere: it exists so an AI field map or AI text that refers to tokens can be filled back in
 * with real values on the device.
 */
class Unmasker @MaskingInternals internal constructor(
    private val values: Map<String, String>,
) {
    /** Every token id this unmasker can resolve. */
    val tokenIds: Set<String> get() = values.keys

    /** Real value for [tokenId]; accepts `AMOUNT`, `{AMOUNT}` and surrounding whitespace. */
    fun value(tokenId: String): String? = values[normalizeId(tokenId)]

    /** Replace every known `{TOKEN}` placeholder in [text] with its real value; unknown ones stay. */
    fun restore(text: String): String = PLACEHOLDER.replace(text) { m ->
        values[m.groupValues[1]] ?: m.value
    }

    /**
     * Fill an AI field map (`field -> token id`, e.g. `"amount" -> "AMOUNT"`) with real values.
     * Fields whose token is unknown are dropped, so a hallucinated id never becomes a value.
     */
    fun fill(fieldMap: Map<String, String>): Map<String, String> =
        fieldMap.mapNotNull { (field, id) -> value(id)?.let { field to it } }.toMap()

    companion object {
        internal val PLACEHOLDER = Regex("""\{([A-Z]+(?:_\d+)?)\}""")

        internal fun normalizeId(raw: String): String = raw.trim().removePrefix("{").removeSuffix("}").trim()
    }
}
