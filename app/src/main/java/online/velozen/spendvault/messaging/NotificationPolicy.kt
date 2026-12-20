package online.velozen.spendvault.messaging

import online.velozen.spendvault.data.db.ConversationEntity
import online.velozen.spendvault.ui.txn.TxnFormat
import online.velozen.spendvault.ui.txn.TxnTone

/**
 * Pure decisions behind message notifications (SPEC MSG-8): which channel, whether to post at
 * all, and how a linked transaction amount is shown. Unit-tested; [MessageNotifier] renders it.
 */
object NotificationPolicy {

    const val CHANNEL_PERSONAL = "msg_personal"
    const val CHANNEL_TRANSACTIONS = "msg_transactions"
    const val CHANNEL_OTP = "msg_otp"
    const val CHANNEL_OFFERS = "msg_offers"
    const val CHANNEL_BILLS = "msg_bills"

    /** Channel id per stored category; null = never notify (spam). Unclassified → Personal. */
    fun channelFor(category: String?): String? = when (category) {
        MessageCategory.SPAM -> null
        MessageCategory.TRANSACTIONS -> CHANNEL_TRANSACTIONS
        MessageCategory.OTP -> CHANNEL_OTP
        MessageCategory.OFFERS -> CHANNEL_OFFERS
        MessageCategory.BILLS -> CHANNEL_BILLS
        else -> CHANNEL_PERSONAL
    }

    /**
     * Whether a new incoming message in [conversation] should notify.
     * @param otpHandled the OTP hook stored an OTP: its own heads-up notification (OtpNotifier) covers it.
     */
    fun shouldNotify(conversation: ConversationEntity?, category: String?, otpHandled: Boolean): Boolean {
        if (otpHandled) return false
        if (conversation != null && (conversation.isMuted || conversation.isBlocked)) return false
        return channelFor(category) != null
    }

    /** Stable notification id per thread (one notification per conversation). */
    fun notificationId(threadId: Long): Int = (threadId xor (threadId ushr 32)).toInt() + ID_OFFSET

    /**
     * Short transaction text for a notification: "₹2,340 debited" / "₹85,000 credited"
     * (plain wording per design review; refunds / reversals / failures say so). The amount
     * is coloured by [amountColor]; the verb keeps it readable without colour (TXN-2).
     */
    fun amountLabel(direction: String?, amountMinor: Long, currency: String?, body: String? = null): String? =
        TxnFormat.shortText(amountMinor, currency, direction, TxnFormat.outcomeOf(body))

    /**
     * Second line of a finance notification: "from Asha" for money in, "to Swiggy" for money
     * out. Falls back to the sender (bank) name when the parser found no counterparty.
     */
    fun counterpartyLine(direction: String?, counterparty: String?, sender: String): String {
        val who = TxnFormat.counterparty(counterparty) ?: return sender
        return when (direction) {
            "CREDIT" -> "from $who"
            "DEBIT" -> "to $who"
            else -> who
        }
    }

    /** ARGB colour for a transaction (credit / refund #34D399, debit #FF6B6B, failed grey); null if unknown. */
    fun amountColor(direction: String?, body: String? = null): Int? {
        val tone = TxnFormat.tone(direction, TxnFormat.outcomeOf(body))
        if (tone == TxnTone.NEUTRAL) return null
        return TxnFormat.colorArgb(tone).toInt()
    }

    /** Business senders (DLT headers, short codes) can't take a reply; only offer Reply to numbers. */
    fun canReply(address: String): Boolean = address.any { it.isDigit() } && address.none { it.isLetter() }

    private const val ID_OFFSET = 0x5000
}
