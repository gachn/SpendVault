package online.velozen.spendvault.otp

import online.velozen.spendvault.data.db.OtpEntity
import kotlin.math.ceil

/** Display helpers shared by the notification and the vault (SPEC §7: codes grouped 3+3). */
object OtpFormat {

    /** "482913" → "482 913", "12345678" → "1234 5678"; codes of 5 or fewer chars stay as they are. */
    fun group(code: String): String {
        if (code.length <= 5) return code
        val head = code.length / 2
        return code.substring(0, head) + " " + code.substring(head)
    }

    /** Remaining time as "m:ss" (or "h:mm:ss" past an hour); "0:00" once expired. */
    fun countdown(expiresAt: Long, now: Long): String {
        val total = ((expiresAt - now).coerceAtLeast(0) + 999) / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    /** Fraction of the validity window left, 0..1 (drives the countdown ring). */
    fun remainingFraction(otp: OtpEntity, now: Long): Float {
        val window = (otp.expiresAt - otp.receivedAt).coerceAtLeast(1)
        return ((otp.expiresAt - now).toFloat() / window).coerceIn(0f, 1f)
    }

    /** "valid 10 min" from the stored window, rounded up to whole minutes. */
    fun validity(otp: OtpEntity): String {
        val minutes = ceil((otp.expiresAt - otp.receivedAt) / 60_000.0).toInt().coerceAtLeast(1)
        return if (minutes >= 120 && minutes % 60 == 0) "valid ${minutes / 60} h" else "valid $minutes min"
    }

    fun purposeLabel(purpose: OtpPurpose): String = when (purpose) {
        OtpPurpose.LOGIN -> "Login"
        OtpPurpose.SIGN_UP -> "Sign-up"
        OtpPurpose.TRANSACTION -> "Payment"
        OtpPurpose.DELIVERY -> "Delivery"
        OtpPurpose.PASSWORD_RESET -> "Password reset"
        OtpPurpose.VERIFICATION -> "Verification"
        OtpPurpose.UNKNOWN -> "Code"
    }

    /** Title shown for an OTP: issuer, else the sender. */
    fun title(otp: OtpEntity): String = otp.issuer ?: otp.sender.ifBlank { "One-time code" }

    /** "₹2,340" style amount, or null. */
    fun amount(otp: OtpEntity): String? {
        val minor = otp.amountMinor ?: return null
        val symbol = when (otp.currency) {
            null, "INR" -> "₹"
            "USD" -> "$"
            "EUR" -> "€"
            "GBP" -> "£"
            else -> otp.currency + " "
        }
        val whole = minor / 100
        val cents = minor % 100
        val grouped = "%,d".format(whole)
        return if (cents == 0L) "$symbol$grouped" else "$symbol$grouped.%02d".format(cents)
    }
}
