package online.velozen.spendvault.ai

import online.velozen.spendvault.privacy.MaskedSms
import online.velozen.spendvault.privacy.OutboundCategory
import online.velozen.spendvault.privacy.OutboundSanitizer

/**
 * Decides which [OutboundCategory] an SMS has before any AI call (SPEC PRIV-6), then masks it.
 *
 * This is a conservative local check so the AI paths do not depend on the inbox classifier:
 * - a sender that is a phone number is a person -> [OutboundCategory.PERSONAL];
 * - an OTP / verification cue -> [OutboundCategory.OTP];
 * - a money amount from a business sender -> [OutboundCategory.FINANCIAL];
 * - anything else -> [OutboundCategory.UNKNOWN] (never sent).
 *
 * When the inbox classifier's category is known, pass it as [hint]: a PERSONAL, OTP or SPAM hint
 * always wins, so a message the classifier put there is never sent even if it carries an amount.
 */
object AiOutboundGate {

    private val PHONE_SENDER = Regex("""^\+?\d[\d\s\-]{6,}$""")
    private val OTP_CUE = Regex(
        """(?i)\b(otp|one[- ]?time\s?password|verification code|security code|do not share|never share)\b""",
    )
    private val MONEY_CUE = Regex(
        """(?i)(?:inr|rs\.?|usd|eur|gbp|aed|sgd|[₹$€£])\s?\d[\d,]*(?:\.\d{1,2})?|\d[\d,]*(?:\.\d{1,2})?\s?(?:inr|rs\b)""",
    )

    fun categorize(sender: String, body: String, hint: OutboundCategory? = null): OutboundCategory {
        if (hint == OutboundCategory.PERSONAL || hint == OutboundCategory.OTP || hint == OutboundCategory.SPAM) return hint
        if (PHONE_SENDER.matches(sender.trim())) return OutboundCategory.PERSONAL
        if (OTP_CUE.containsMatchIn(body)) return OutboundCategory.OTP
        if (MONEY_CUE.containsMatchIn(body)) return OutboundCategory.FINANCIAL
        return hint ?: OutboundCategory.UNKNOWN
    }

    /** Masked SMS when sendable, or null when the category guard refuses it. */
    fun mask(sender: String, body: String, hint: OutboundCategory? = null): MaskedSms? =
        OutboundSanitizer.maskSmsOrNull(body, sender, categorize(sender, body, hint))
}
