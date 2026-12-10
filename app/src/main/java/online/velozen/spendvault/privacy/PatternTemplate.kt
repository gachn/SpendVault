@file:OptIn(MaskingInternals::class)

package online.velozen.spendvault.privacy

import org.json.JSONObject

/**
 * PRIV-1 pattern: a masked SMS template, its sender ID and a field map (`field -> token id`).
 * This is the only thing pattern sharing may upload, and the input from which a local body regex
 * is built (PRIV-3: the AI returns a field map, never a regex over real text).
 *
 * Fields: `amount`, `balance`, `account`, `party`, `ref`, `date`.
 */
class PatternTemplate @MaskingInternals internal constructor(
    val senderId: String,
    val template: String,
    val fieldMap: Map<String, String>,
) {
    /** Token ids in template order. */
    val tokenIds: List<String> get() = Unmasker.PLACEHOLDER.findAll(template).map { it.groupValues[1] }.toList()

    /**
     * A Java regex with the named groups `PatternEngine` reads (`amount`, `curr`, `dir`,
     * `account`, `party`, `balance`, `ref`) that matches real SMS of this template.
     */
    fun toBodyRegex(): String {
        val groupFor = HashMap<String, String>()
        for ((field, id) in fieldMap) if (field in REGEX_GROUPS) groupFor.putIfAbsent(id, REGEX_GROUPS.getValue(field))
        val amountId = fieldMap["amount"]

        val parts = mutableListOf<Any>() // String literal or TokenRef
        var cursor = 0
        for (m in Unmasker.PLACEHOLDER.findAll(template)) {
            if (m.range.first > cursor) parts += template.substring(cursor, m.range.first)
            parts += TokenRef(m.groupValues[1])
            cursor = m.range.last + 1
        }
        if (cursor < template.length) parts += template.substring(cursor)

        val sb = StringBuilder("(?i)")
        var dirDone = false
        var currDone = false
        parts.forEachIndexed { i, part ->
            when (part) {
                is String -> {
                    var literal: String = part
                    var currTail: String? = null
                    val next = parts.getOrNull(i + 1)
                    if (!currDone && next is TokenRef && next.id == amountId) {
                        CURRENCY_TAIL.find(literal)?.let {
                            literal = literal.substring(0, it.range.first)
                            currTail = """(?<curr>$CURRENCY_ALT)\s*"""
                            currDone = true
                        }
                    }
                    if (!dirDone) {
                        val d = DIRECTION.find(literal)
                        if (d != null) {
                            sb.append(escapeLiteral(literal.substring(0, d.range.first)))
                            sb.append("(?<dir>").append(escapeLiteral(d.value)).append(')')
                            sb.append(escapeLiteral(literal.substring(d.range.last + 1)))
                            dirDone = true
                        } else {
                            sb.append(escapeLiteral(literal))
                        }
                    } else {
                        sb.append(escapeLiteral(literal))
                    }
                    currTail?.let(sb::append)
                }
                is TokenRef -> {
                    val type = TokenType.fromTag(part.id.substringBefore('_')) ?: TokenType.NUM
                    val atEnd = i == parts.lastIndex
                    val body = tokenPattern(type, atEnd)
                    val group = groupFor[part.id]
                    if (group != null) {
                        sb.append("(?<").append(group).append('>').append(body).append(')')
                        groupFor.remove(part.id)
                    } else {
                        sb.append("(?:").append(body).append(')')
                    }
                }
            }
        }
        return sb.toString()
    }

    /** Upload body for the pattern server. */
    fun toJson(): String = JSONObject()
        .put("version", 1)
        .put("sender", senderId)
        .put("template", template)
        .put("fields", JSONObject(fieldMap as Map<*, *>))
        .toString()

    override fun toString(): String = "PatternTemplate($senderId: $template $fieldMap)"

    private class TokenRef(val id: String)

    companion object {
        val FIELDS = setOf("amount", "balance", "account", "party", "ref", "date")

        private val REGEX_GROUPS = mapOf(
            "amount" to "amount",
            "balance" to "balance",
            "account" to "account",
            "party" to "party",
            "ref" to "ref",
        )

        private const val CURRENCY_ALT = """INR|Rs\.?|₹|USD|US\$|\$|AED|EUR|GBP|SGD"""
        private val CURRENCY_TAIL = Regex("""(?i)(?:$CURRENCY_ALT)\s*$""")
        private val DIRECTION = Regex(
            """(?i)\b(?:debited|credited|spent|paid|received|withdrawn|sent|transferred|deposited|refunded|""" +
                """refund|debit|credit|purchase|withdrawal)\b""",
        )

        /** Build from a masked SMS. [aiFieldMap] (from the AI) overrides the local defaults where valid. */
        fun from(masked: MaskedSms, aiFieldMap: Map<String, String>? = null): PatternTemplate {
            val defaults = defaultFieldMap(masked.tokens.map { it.id })
            return PatternTemplate(masked.senderId, masked.text, merge(defaults, aiFieldMap, masked.tokens.map { it.id }.toSet()))
        }

        /**
         * Build from a template the AI echoed back (clipboard flow, where the masked SMS list is
         * not at hand). Returns null if the text still holds anything identifying.
         */
        fun fromEcho(senderId: String, template: String, aiFieldMap: Map<String, String>?): PatternTemplate? {
            if (Regex("""\d{4,}""").containsMatchIn(template) || template.contains('@')) return null
            val ids = Unmasker.PLACEHOLDER.findAll(template).map { it.groupValues[1] }.toList()
            if (ids.isEmpty()) return null
            val sender = OutboundSanitizer.normalizeSender(senderId)
            return PatternTemplate(sender, template, merge(defaultFieldMap(ids), aiFieldMap, ids.toSet()))
        }

        /** Field map guessed from token types alone: first AMOUNT, BAL, ACCT, REF, DATE; party = MERCHANT/NAME/UPI. */
        fun defaultFieldMap(tokenIds: List<String>): Map<String, String> {
            fun first(vararg types: TokenType) = types.firstNotNullOfOrNull { t ->
                tokenIds.firstOrNull { it.substringBefore('_') == t.tag }
            }
            return buildMap {
                first(TokenType.AMOUNT)?.let { put("amount", it) }
                first(TokenType.BAL)?.let { put("balance", it) }
                first(TokenType.ACCT)?.let { put("account", it) }
                first(TokenType.MERCHANT, TokenType.NAME, TokenType.UPI)?.let { put("party", it) }
                first(TokenType.REF)?.let { put("ref", it) }
                first(TokenType.DATE)?.let { put("date", it) }
            }
        }

        private fun merge(defaults: Map<String, String>, ai: Map<String, String>?, valid: Set<String>): Map<String, String> {
            val out = LinkedHashMap(defaults)
            ai?.forEach { (field, rawId) ->
                val f = field.trim().lowercase()
                val id = Unmasker.normalizeId(rawId)
                if (f in FIELDS && id in valid) out[f] = id
            }
            return out
        }

        private fun tokenPattern(type: TokenType, atEnd: Boolean): String = when (type) {
            TokenType.AMOUNT, TokenType.BAL -> """-?\d[\d,]*(?:\.\d+)?"""
            TokenType.ACCT -> """\d{4}(?:[ \-]\d{1,4}){3}|[\dXx*.][\dXx*.\-]*(?:\s?\d+)"""
            TokenType.REF, TokenType.NUM -> """[A-Za-z0-9]+"""
            TokenType.OTP -> """\d+"""
            TokenType.TIME -> """\d{1,2}:\d{2}(?::\d{2})?(?:\s?[AaPp][Mm])?"""
            TokenType.UPI -> """[\w.\-]+@[A-Za-z0-9]+"""
            TokenType.EMAIL -> """[\w.%+\-]+@[\w.\-]+"""
            TokenType.PHONE -> """\+?\d[\d \-]*\d"""
            TokenType.URL -> """\S+"""
            TokenType.DATE -> if (atEnd) """[\w/.,:' \-]+""" else """[\w/.,:' \-]+?"""
            TokenType.NAME, TokenType.MERCHANT, TokenType.ADDRESS -> if (atEnd) """.+""" else """.+?"""
        }

        /** Escape regex metacharacters; any whitespace run matches any whitespace run. */
        internal fun escapeLiteral(text: String): String {
            val sb = StringBuilder()
            var inSpace = false
            for (c in text) {
                if (c.isWhitespace()) {
                    if (!inSpace) sb.append("""\s+""")
                    inSpace = true
                    continue
                }
                inSpace = false
                if (c in """\.[]{}()*+?^$|""") sb.append('\\')
                sb.append(c)
            }
            return sb.toString()
        }
    }
}
