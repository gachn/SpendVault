package online.velozen.spendvault.messaging

/*
 * Hook points of the incoming-message pipeline (docs/revamp/SPEC.md §8.3).
 *
 *   SMS_DELIVER / SMS_RECEIVED
 *     → provider write (Full mode only) → MessageRepository insert
 *     → [OtpMessageHook]            ← implemented by the otp/ package (OtpDetector)
 *     → [InboxClassifierHook]       ← implemented by the inbox/ package (InboxClassifier)
 *     → SmsProcessor (existing finance pipeline, via SmsSyncWorker)
 *
 * Both hooks default to no-ops ([OtpMessageHook.NONE], [InboxClassifierHook.NONE]). To plug an
 * implementation in, replace the corresponding property in di/AppContainer
 * (`otpMessageHook`, `inboxClassifierHook`). Nothing else needs to change.
 *
 * Contract for implementations:
 *  - Called on a background dispatcher, inside a BroadcastReceiver.goAsync() window: keep it
 *    fast (pure, on-device, no network); a few ms of work plus one DB write is fine.
 *  - Exceptions are caught and logged by the pipeline; a failing hook never drops a message.
 *  - Called once per newly stored incoming message (never for duplicates or outgoing SMS).
 */

/** A message that has just been stored in `messages`, as handed to the hooks. */
data class IncomingMessage(
    /** `messages.id` of the stored row. */
    val messageId: Long,
    val threadId: Long,
    /** Sender address / DLT sender id, e.g. "+919812345678" or "VM-HDFCBK". */
    val address: String,
    val body: String,
    /** Receive time, epoch millis. */
    val receivedAt: Long,
    /** SIM subscription id, -1 when unknown. */
    val subId: Int,
)

/** OTP step (SPEC §5.3). Owned by the otp/ session. */
fun interface OtpMessageHook {
    /**
     * Detects an OTP in [message] and stores it (OtpRepository) and notifies (OtpNotifier) as
     * the implementation sees fit. Returns the stored OTP row id (written to
     * `messages.otpId`), or null when the message carries no OTP.
     */
    suspend fun onIncomingMessage(message: IncomingMessage): Long?

    companion object {
        val NONE = OtpMessageHook { null }
    }
}

/** Smart-inbox step (SPEC §5.2). Owned by the inbox/ session. */
fun interface InboxClassifierHook {
    /**
     * Returns one of the [MessageCategory] constants for [message], or null to leave it
     * unclassified. [otpDetected] is true when the OTP hook found an OTP (INB-2 step c).
     */
    suspend fun classify(message: IncomingMessage, otpDetected: Boolean): String?

    companion object {
        val NONE = InboxClassifierHook { _, _ -> null }
    }
}

/** Inbox categories (SPEC INB-1). Stored in `messages.category` / `conversations.category`. */
object MessageCategory {
    const val PERSONAL = "PERSONAL"
    const val TRANSACTIONS = "TRANSACTIONS"
    const val OTP = "OTP"
    const val OFFERS = "OFFERS"
    const val BILLS = "BILLS"
    const val SPAM = "SPAM"

    val ALL = listOf(PERSONAL, TRANSACTIONS, OTP, OFFERS, BILLS, SPAM)
}
