package online.velozen.spendvault.parser

import online.velozen.spendvault.data.DefaultCategories
import online.velozen.spendvault.data.db.TransactionEntity
import kotlin.math.abs

/**
 * Splits a period's transactions into what was charged to cards and what only moved around, so the
 * finance screen can show the amounts the spend total leaves out. Base-currency minor units.
 */
data class MoneyFlowSummary(
    /** Counted spend charged to a credit card; the rest of the spend total was paid from a bank. */
    val cardSpendMinor: Long = 0L,
    /** Money the user sent between their own accounts; both sides of a transfer count once. */
    val movedMinor: Long = 0L,
    /** Bank payments towards credit card bills. */
    val cardBillsPaidMinor: Long = 0L,
    /** Money put into investments (not reduced by withdrawals). */
    val investedMinor: Long = 0L,
) {
    val hasUncounted: Boolean get() = movedMinor > 0 || cardBillsPaidMinor > 0 || investedMinor > 0

    companion object {
        private const val SAME_MOVE_MS = 4 * 86_400_000L
        /** Card issuers can confirm a bill payment several days after the bank debit. */
        private const val SAME_BILL_MS = 8 * 86_400_000L
        private val transferChannels = setOf("NEFT", "RTGS", "IMPS", "UPI")

        fun of(txns: List<TransactionEntity>, cardKeys: Set<String>): MoneyFlowSummary {
            val live = txns.filter { !it.isDuplicate }
            val uncounted = live.filter { it.excludedFromExpense }
            val cardBills = uncounted.filter { it.categoryId == DefaultCategories.CARD_PAYMENT_ID }
            return MoneyFlowSummary(
                cardSpendMinor = live
                    .filter { it.accountKey in cardKeys && !it.excludedFromExpense && it.direction == "DEBIT" }
                    .sumOf { it.amountBaseMinor },
                movedMinor = onceEach(uncounted.filter { it.categoryId == DefaultCategories.TRANSFERS_ID }),
                cardBillsPaidMinor = onceEach(cardBills, SAME_BILL_MS),
                investedMinor = uncounted
                    .filter { it.categoryId == DefaultCategories.INVESTMENT_ID && it.direction == "DEBIT" }
                    .sumOf { it.amountBaseMinor },
            )
        }

        /**
         * Debits plus the credits whose debit was never announced. Credits outside a transfer
         * channel (loan payouts, matured deposits) are not something the user sent.
         */
        private fun onceEach(rows: List<TransactionEntity>, window: Long = SAME_MOVE_MS): Long {
            val debits = rows.filter { it.direction == "DEBIT" }
            val open = debits.toMutableList()
            val loneCredits = rows.filter { it.direction == "CREDIT" }.filter { credit ->
                val twin = open
                    .filter { it.amountMinor == credit.amountMinor && abs(it.occurredAt - credit.occurredAt) <= window }
                    .minByOrNull { abs(it.occurredAt - credit.occurredAt) }
                twin?.let(open::remove)
                twin == null && (credit.channel in transferChannels || credit.cardPaymentKey != null)
            }
            return (debits + loneCredits).sumOf { it.amountBaseMinor }
        }
    }
}
