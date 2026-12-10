package online.velozen.spendvault.parser

import online.velozen.spendvault.parser.model.CompiledPattern
import online.velozen.spendvault.parser.model.MatchResult
import online.velozen.spendvault.parser.model.ParsedTransaction
import online.velozen.spendvault.parser.model.SmsMessage

/**
 * Matches an SMS against the supplied patterns (already ordered by priority desc)
 * and extracts a [ParsedTransaction] from the first specific match. Pure Kotlin.
 * docs/DESIGN.md §3.2.
 */
class PatternEngine {

    /**
     * [defaultCurrency] is used when the matched pattern captures no recognizable currency token
     * — normally the user's primary currency, so an SMS with no explicit currency (common for
     * domestic bank alerts) is assumed to be in local currency rather than hardcoded to INR.
     */
    fun match(sms: SmsMessage, patterns: List<CompiledPattern>, defaultCurrency: String = "INR"): MatchResult? {
        val candidates: Sequence<CompiledPattern> =
            if (patterns.size < INDEX_MIN_SIZE) {
                patterns.asSequence().filter { it.sender == null || it.sender.containsMatchIn(sms.sender) }
            } else {
                indexFor(patterns).candidates(sms.sender, sms.body)
            }
        for (pattern in candidates) {
            val m = pattern.body.find(sms.body) ?: continue

            val amount = Normalize.amountToMinor(m.groupOrNull("amount")) ?: continue
            val txn = ParsedTransaction(
                amountMinor = amount,
                currency = Normalize.currency(m.groupOrNull("curr"), defaultCurrency),
                direction = Normalize.direction(m.groupOrNull("dir")),
                accountKey = Normalize.maskAccount(m.groupOrNull("account")),
                counterparty = Normalize.cleanParty(m.groupOrNull("party")),
                balanceMinor = Normalize.amountToMinor(m.groupOrNull("balance")),
                referenceId = m.groupOrNull("ref"),
                occurredAt = sms.receivedAt,
                channel = Normalize.channel(sms.body),
            )
            return MatchResult(pattern.id, txn)
        }
        return null
    }

    /**
     * Index for [patterns], rebuilt only when a different list instance arrives.
     * [online.velozen.spendvault.data.repository.PatternRepository.compiled] returns the same
     * cached list until the pattern set changes, so in practice this builds once per change.
     */
    private fun indexFor(patterns: List<CompiledPattern>): PatternIndex {
        index?.let { if (it.source === patterns) return it }
        return PatternIndex(patterns).also { index = it }
    }

    @Volatile
    private var index: PatternIndex? = null

    private companion object {
        /** Below this a plain scan is as fast, and one-off candidate lists don't evict the index. */
        const val INDEX_MIN_SIZE = 8
    }
}

/** Returns the value of a named group, or null if it doesn't exist / didn't participate. */
internal fun kotlin.text.MatchResult.groupOrNull(name: String): String? =
    try {
        groups[name]?.value?.trim()?.ifBlank { null }
    } catch (_: IllegalArgumentException) {
        null // pattern has no group of this name
    }
