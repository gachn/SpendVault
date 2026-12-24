package online.velozen.spendvault.parser

import online.velozen.spendvault.data.DefaultCategories
import online.velozen.spendvault.data.db.TransactionEntity
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** Adds up what was paid towards a credit card without counting the two sides of a payment twice. */
object CardPayments {

    private const val SAME_PAYMENT_MS = 5 * 86_400_000L

    /** Statements are monthly: anything later pays a bill whose statement SMS never arrived. */
    private const val STATEMENT_LIFE_MS = 45 * 86_400_000L

    /** How late a statement may arrive before its month is assumed to have closed without one. */
    private const val LATE_STATEMENT_MS = 5 * 86_400_000L

    /**
     * What these card rows add to the bill: charges less refunds. Bill payments are neither, and
     * rows the user keeps out of their spend still count, because the bank bills them all the same.
     */
    fun netCharges(cardTxns: List<TransactionEntity>): Long =
        cardTxns
            .filter { !it.isDuplicate && it.cardPaymentKey == null && it.categoryId != DefaultCategories.CARD_PAYMENT_ID }
            .sumOf { if (it.direction == "DEBIT") it.amountBaseMinor else -it.amountBaseMinor }

    /**
     * Start of the card's current cycle. Statement messages go missing, so an old [statementAt]
     * is moved on a month at a time rather than letting one "cycle" grow for months.
     */
    fun cycleStart(statementAt: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
        val first = Instant.ofEpochMilli(statementAt).atZone(zone)
        val months = ChronoUnit.MONTHS.between(first, Instant.ofEpochMilli(now - LATE_STATEMENT_MS).atZone(zone))
        return if (months < 1) statementAt else first.plusMonths(months).toInstant().toEpochMilli()
    }

    /**
     * Payments to [cardKey] towards the statement of [since], in base-currency minor units. A payment usually
     * leaves two rows, the bank debit and the card's "payment received"; it counts once.
     */
    fun paidSince(txns: List<TransactionEntity>, cardKey: String, since: Long): Long =
        rows(txns, cardKey, since).sumOf { it.amountBaseMinor }

    fun rows(txns: List<TransactionEntity>, cardKey: String, since: Long): List<TransactionEntity> {
        val tagged = txns.filter { it.cardPaymentKey == cardKey && !it.isDuplicate }
        val received = tagged.filter { it.direction == "CREDIT" }.toMutableList()
        val unmatched = received.toMutableList()
        val debitsOnly = tagged.filter { it.direction == "DEBIT" }.filter { debit ->
            val twin = unmatched
                .filter { it.amountMinor == debit.amountMinor && abs(it.occurredAt - debit.occurredAt) <= SAME_PAYMENT_MS }
                .minByOrNull { abs(it.occurredAt - debit.occurredAt) }
            twin?.let(unmatched::remove)
            twin == null
        }
        return (received + debitsOnly).filter { it.occurredAt in since..(since + STATEMENT_LIFE_MS) }
    }
}
