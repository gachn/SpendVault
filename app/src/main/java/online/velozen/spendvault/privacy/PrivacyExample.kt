package online.velozen.spendvault.privacy

/**
 * The worked example on Settings → "Privacy & data sharing": a sample bank SMS run through the
 * real [OutboundSanitizer], so the screen shows exactly what an AI call or a shared pattern carries.
 * Uses a fixed fictional message; never the user's own data.
 */
object PrivacyExample {

    const val SAMPLE_SENDER = "VM-HDFCBK-S"
    const val SAMPLE_SMS =
        "Rs.2,340.00 debited from A/c XX4410 on 08-12-26 to VPA swiggy@icici. " +
            "Avl Bal Rs.48,212.55. Ref 634512987654. Not you? Call 18002586161 - HDFC Bank"

    data class Example(
        val original: String,
        val sender: String,
        /** What the AI parser receives: digits, account and reference numbers replaced by tokens. */
        val maskedText: String,
        /** The upload body for "Share message patterns": a template with field names, no values. */
        val patternJson: String,
    )

    fun build(): Example? {
        val masked = OutboundSanitizer.maskSmsOrNull(SAMPLE_SMS, SAMPLE_SENDER, OutboundCategory.FINANCIAL)
            ?: return null
        return Example(
            original = SAMPLE_SMS,
            sender = masked.senderId,
            maskedText = masked.text,
            patternJson = PatternTemplate.from(masked).toJson(),
        )
    }
}
