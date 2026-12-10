package online.velozen.spendvault.ui.txn

import online.velozen.spendvault.ui.util.Money

/** What happened to the money, beyond plain debit/credit (SPEC TXN-8). */
enum class TxnOutcome { NORMAL, REFUND, REVERSAL, FAILED }

/** Visual tone of an amount: decides colour, sign and arrow (SPEC TXN-2, TXN-7, TXN-8). */
enum class TxnTone { DEBIT, CREDIT, NEUTRAL, FAILED }

/**
 * Pure text / colour rules for transaction amounts across messages, inbox, notifications and
 * Transaction Detail (SPEC §5.4). Debit = red #FF6B6B, "−", down/out arrow; credit = green
 * #34D399, "+", up/in arrow. Colour is never the only signal: every label carries a word too.
 */
object TxnFormat {

    const val DEBIT = "DEBIT"
    const val CREDIT = "CREDIT"

    const val COLOR_DEBIT: Long = 0xFFFF6B6B
    const val COLOR_CREDIT: Long = 0xFF34D399
    /** Blue-grey for balance / informational amounts (TXN-7). */
    const val COLOR_NEUTRAL: Long = 0xFF8FA3B8
    /** Grey for failed transactions, drawn struck-through (TXN-8). */
    const val COLOR_FAILED: Long = 0xFF8A8A8A

    private const val MINUS = "−"

    /** "₹2,340" for whole amounts, "₹2,340.50" otherwise. */
    fun amount(amountMinor: Long, currency: String?): String {
        val full = Money.format(amountMinor, currency ?: "INR")
        // Money.format always ends in "<sep>dd"; drop a zero fraction.
        return if (amountMinor % 100 == 0L && full.length > 3) full.dropLast(3) else full
    }

    fun tone(direction: String?, outcome: TxnOutcome = TxnOutcome.NORMAL): TxnTone = when {
        outcome == TxnOutcome.FAILED -> TxnTone.FAILED
        outcome == TxnOutcome.REFUND || outcome == TxnOutcome.REVERSAL -> TxnTone.CREDIT
        direction == CREDIT -> TxnTone.CREDIT
        direction == DEBIT -> TxnTone.DEBIT
        else -> TxnTone.NEUTRAL
    }

    fun colorArgb(tone: TxnTone): Long = when (tone) {
        TxnTone.DEBIT -> COLOR_DEBIT
        TxnTone.CREDIT -> COLOR_CREDIT
        TxnTone.NEUTRAL -> COLOR_NEUTRAL
        TxnTone.FAILED -> COLOR_FAILED
    }

    /** Big bubble / detail amount: "− ₹2,340" / "+ ₹85,000"; failed and neutral amounts are unsigned. */
    fun signedAmount(amountMinor: Long, currency: String?, tone: TxnTone): String {
        val a = amount(amountMinor, currency)
        return when (tone) {
            TxnTone.DEBIT -> "$MINUS $a"
            TxnTone.CREDIT -> "+ $a"
            TxnTone.NEUTRAL, TxnTone.FAILED -> a
        }
    }

    /** Word next to the amount: "Debited", "Credited", "Refund", "Reversed", "Failed". */
    fun label(direction: String?, outcome: TxnOutcome = TxnOutcome.NORMAL): String? = when (outcome) {
        TxnOutcome.REFUND -> "Refund"
        TxnOutcome.REVERSAL -> "Reversed"
        TxnOutcome.FAILED -> "Failed"
        TxnOutcome.NORMAL -> when (direction) {
            CREDIT -> "Credited"
            DEBIT -> "Debited"
            else -> null
        }
    }

    /**
     * Inbox chip and notification text: "₹2,340 debited" / "₹85,000 credited" — plain wording,
     * no sign or extra decoration (design review). Null when the direction is unknown.
     */
    fun shortText(amountMinor: Long, currency: String?, direction: String?, outcome: TxnOutcome = TxnOutcome.NORMAL): String? {
        val verb = when (outcome) {
            TxnOutcome.REFUND -> "refunded"
            TxnOutcome.REVERSAL -> "reversed"
            TxnOutcome.FAILED -> "failed"
            TxnOutcome.NORMAL -> when (direction) {
                CREDIT -> "credited"
                DEBIT -> "debited"
                else -> return null
            }
        }
        return "${amount(amountMinor, currency)} $verb"
    }

    private val failedRe = Regex(
        "(?i)\\b(failed|declined|unsuccessful|could not be (?:processed|completed)|was not (?:processed|successful))\\b",
    )
    private val reversalRe = Regex("(?i)\\b(revers(?:ed|al)|credited back|rolled back)\\b")
    private val refundRe = Regex("(?i)\\b(refund(?:ed)?)\\b")

    /** Cheap keyword detection on the SMS text (TXN-8). Failure wins over refund/reversal wording. */
    fun outcomeOf(body: String?): TxnOutcome {
        if (body.isNullOrBlank()) return TxnOutcome.NORMAL
        return when {
            failedRe.containsMatchIn(body) -> TxnOutcome.FAILED
            reversalRe.containsMatchIn(body) -> TxnOutcome.REVERSAL
            refundRe.containsMatchIn(body) -> TxnOutcome.REFUND
            else -> TxnOutcome.NORMAL
        }
    }

    /** "Sweggy Instamart" → kept; "Unknown"/blank counterparties are hidden. */
    fun counterparty(raw: String?): String? = raw?.trim()?.takeIf { it.isNotEmpty() && !it.equals("Unknown", true) }

    /** "••••1234" stays; "Unknown"/blank hidden. */
    fun accountMask(raw: String?): String? = raw?.trim()?.takeIf { it.isNotEmpty() && !it.equals("Unknown", true) }

    /** UPI / CARD / NEFT … → "UPI", "Card", "NEFT". */
    fun channelLabel(channel: String?): String? = when (val c = channel?.trim()?.uppercase()) {
        null, "", "UNKNOWN", "OTHER" -> null
        "CARD" -> "Card"
        "ATM" -> "ATM"
        "MANUAL" -> "Manual"
        "NETBANKING" -> "Net banking"
        "WALLET" -> "Wallet"
        else -> c
    }
}
