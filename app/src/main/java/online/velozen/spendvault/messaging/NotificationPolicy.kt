package online.velozen.spendvault.messaging

import online.velozen.spendvault.data.db.ConversationEntity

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

    /** "+ ₹1,250.00 Credited" / "− ₹420.00 Debited" (SPEC TXN-2: sign + label, never colour alone). */
    fun amountLabel(direction: String?, formattedAmount: String): String? = when (direction) {
        "CREDIT" -> "+ $formattedAmount Credited"
        "DEBIT" -> "\u2212 $formattedAmount Debited"
        else -> null
    }

    /** ARGB colour for a transaction direction (credit #34D399, debit #FF6B6B); null otherwise. */
    fun amountColor(direction: String?): Int? = when (direction) {
        "CREDIT" -> 0xFF34D399.toInt()
        "DEBIT" -> 0xFFFF6B6B.toInt()
        else -> null
    }

    private const val ID_OFFSET = 0x5000
}
