package online.velozen.spendvault.ui.viewmodel

/**
 * Pure view model for the Credit cards screen and the Finance-home card tiles (SPEC §10 P0-e).
 * Built from the existing [AccountSummary] card rows (card bills come from `card_bills`); no schema
 * change. All amounts are minor units in the primary currency.
 */
data class CreditCardTile(
    val accountKey: String,
    val displayName: String,
    /** Last 4 chars of the account key when they look like a card number tail, e.g. "4410". */
    val mask: String?,
    val topSender: String?,
    /** Amount still owed: statement outstanding, else current-cycle spend (estimated). */
    val outstandingMinor: Long,
    val isEstimated: Boolean,
    /** Charged since the last statement and not billed yet. Zero when [outstandingMinor] is that estimate. */
    val unbilledMinor: Long,
    val minDueMinor: Long?,
    val dueDate: Long?,
    /** Statement fully paid (a bill exists and nothing is left on it). */
    val paidInFull: Boolean,
    /** Credit limit = available limit (reported balance) + amount used. Null when unknown. */
    val limitMinor: Long?,
    /** Share of the limit used, 0..1. Null when the limit is unknown. */
    val utilisation: Float?,
    /** Due within [CreditCardSummary.DUE_SOON_DAYS] days and not yet paid. */
    val dueSoon: Boolean,
)

data class CreditCardSummary(
    val tiles: List<CreditCardTile>,
    val totalOutstandingMinor: Long,
    val totalUnbilledMinor: Long,
    /** Earliest upcoming due date across cards that still owe money. */
    val nextDueDate: Long?,
) {
    val count: Int get() = tiles.size

    companion object {
        const val DUE_SOON_DAYS = 7L
        private const val DAY_MS = 24L * 60 * 60 * 1000

        fun from(cards: List<AccountSummary>, now: Long = System.currentTimeMillis()): CreditCardSummary {
            val tiles = cards.map { tileOf(it, now) }
                .sortedWith(compareBy<CreditCardTile> { it.paidInFull }.thenBy { it.dueDate ?: Long.MAX_VALUE })
            val nextDue = tiles
                .filter { !it.paidInFull && it.outstandingMinor > 0 }
                .mapNotNull { it.dueDate }
                .filter { it >= startOfDay(now) }
                .minOrNull()
            return CreditCardSummary(
                tiles = tiles,
                totalOutstandingMinor = tiles.sumOf { it.outstandingMinor },
                totalUnbilledMinor = tiles.sumOf { it.unbilledMinor },
                nextDueDate = nextDue,
            )
        }

        fun tileOf(card: AccountSummary, now: Long = System.currentTimeMillis()): CreditCardTile {
            val billOutstanding = card.outstandingMinor
            val used = billOutstanding ?: card.cycleSpendMinor.coerceAtLeast(0L)
            val paidInFull = card.billTotalDueMinor != null && billOutstanding == 0L
            val available = card.effectiveBalanceMinor?.takeIf { it >= 0 }
            val unbilled = if (billOutstanding == null || card.isEstimatedBill) 0L else card.cycleSpendMinor.coerceAtLeast(0L)
            // New charges take up the limit too, before any statement mentions them.
            val onCard = used + unbilled
            val limit = available?.let { it + onCard }?.takeIf { it > 0 }
            val utilisation = limit?.let { (onCard.toFloat() / it).coerceIn(0f, 1f) }
            val due = card.billDueDate
            val dueSoon = !paidInFull && used > 0 && due != null &&
                due >= startOfDay(now) && due - now <= DUE_SOON_DAYS * DAY_MS
            return CreditCardTile(
                accountKey = card.accountKey,
                displayName = card.customName ?: card.detectedBankName ?: "Credit card",
                mask = maskOf(card.accountKey),
                topSender = card.topSender,
                outstandingMinor = used,
                unbilledMinor = unbilled,
                isEstimated = billOutstanding == null || card.isEstimatedBill,
                minDueMinor = card.billMinDueMinor?.takeIf { !paidInFull },
                dueDate = due,
                paidInFull = paidInFull,
                limitMinor = limit,
                utilisation = utilisation,
                dueSoon = dueSoon,
            )
        }

        /** "HDFC XX4410" → "4410"; null when the key carries no 4-digit tail. */
        fun maskOf(accountKey: String): String? =
            Regex("(\\d{4})\\D*$").find(accountKey)?.groupValues?.get(1)

        private fun startOfDay(now: Long): Long = now - Math.floorMod(now, DAY_MS)
    }
}
