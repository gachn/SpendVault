package online.velozen.spendvault.otp

/** Where a message came from: the SMS inbox, or a notification posted by another app. */
sealed interface OtpSource {
    data object Sms : OtpSource

    /** A notification read through the NotificationListenerService (SPEC OTP-5). */
    data class AppNotification(val packageName: String) : OtpSource
}

/** What the code is for, when the message says so (SPEC OTP-2). */
enum class OtpPurpose {
    LOGIN,
    SIGN_UP,
    TRANSACTION,
    DELIVERY,
    PASSWORD_RESET,
    VERIFICATION,
    UNKNOWN,
}

/**
 * A one-time code found in a message.
 *
 * @property code the code as the user should type it: digits only for numeric codes (separators
 *   such as spaces and dashes removed, `G-` style prefixes dropped), upper/mixed case kept for
 *   alphanumeric codes.
 * @property issuer the service the code is for ("HDFC Bank", "Amazon"), or null if unknown.
 * @property validityMinutes validity stated in the message, rounded up to whole minutes; null when
 *   the message does not state one.
 * @property expiresAt `receivedAt + validityMinutes`, or `receivedAt + DEFAULT_VALIDITY_MINUTES`.
 * @property amount amount being authorised, for transaction OTPs only.
 * @property currency ISO-ish currency of [amount] ("INR", "USD", ...).
 * @property merchant payee of a transaction OTP, when stated.
 * @property confidence 0..1; higher means a stronger structural cue ("is your OTP").
 */
data class OtpResult(
    val code: String,
    val issuer: String?,
    val purpose: OtpPurpose,
    val validityMinutes: Int?,
    val expiresAt: Long,
    val amount: Double?,
    val currency: String?,
    val merchant: String?,
    val confidence: Float,
    val source: OtpSource,
    val sender: String,
    val receivedAt: Long,
) {
    val isTransaction: Boolean get() = purpose == OtpPurpose.TRANSACTION

    companion object {
        const val DEFAULT_VALIDITY_MINUTES = 10
    }
}
