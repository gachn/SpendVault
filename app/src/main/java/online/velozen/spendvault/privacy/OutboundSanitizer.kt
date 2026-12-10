@file:OptIn(MaskingInternals::class)

package online.velozen.spendvault.privacy

/**
 * The single exit for anything that leaves the device (SPEC §5.7, PRIV-2/4/6, SEC-4).
 *
 * - [maskSms] turns one financial SMS into a [MaskedSms]: names, account/card numbers, phones,
 *   emails, UPI IDs, references/UTRs, OTPs and addresses are masked; amounts, balances, merchants
 *   and dates become typed tokens with positions. Personal, OTP, spam (and anything not known to
 *   be financial) are refused, even masked.
 * - [prompt] assembles a [MaskedPayload], the only type the network layer accepts.
 *
 * Masking is deterministic: the same SMS always yields the same masked text and token ids, so a
 * masked prompt can be rebuilt later to resolve an AI reply.
 */
object OutboundSanitizer {

    sealed interface SmsResult {
        class Masked(val sms: MaskedSms) : SmsResult
        class Refused(val category: OutboundCategory, val reason: String) : SmsResult
    }

    /** PRIV-6 guard. Only financial SMS may go out; unknown fails closed. */
    fun isSendable(category: OutboundCategory): Boolean = category == OutboundCategory.FINANCIAL

    /**
     * Mask [body] from [sender] for sending. [knownNames] are the user's contact names (PRIV-4:
     * "zero names from contacts"); context heuristics catch other names.
     */
    fun maskSms(
        body: String,
        sender: String,
        category: OutboundCategory,
        knownNames: Collection<String> = emptyList(),
    ): SmsResult {
        if (!isSendable(category)) {
            return SmsResult.Refused(category, "category $category is never sent (PRIV-6)")
        }
        val r = MaskEngine.mask(body, MaskEngine.Mode.FULL, knownNames)
        return SmsResult.Masked(MaskedSms(normalizeSender(sender), r.text, r.tokens, Unmasker(r.values)))
    }

    /** [maskSms], returning null when refused. */
    fun maskSmsOrNull(
        body: String,
        sender: String,
        category: OutboundCategory,
        knownNames: Collection<String> = emptyList(),
    ): MaskedSms? = (maskSms(body, sender, category, knownNames) as? SmsResult.Masked)?.sms

    /** Build an outbound payload. Every string added through the builder is masked first. */
    fun prompt(
        purpose: OutboundPurpose,
        knownNames: Collection<String> = emptyList(),
        block: MaskedPayload.Builder.() -> Unit,
    ): MaskedPayload = MaskedPayload.Builder(purpose, knownNames).apply(block).build()

    /**
     * Sender ID as shared in templates: DLT prefix (`VM-`, `AD-`…) and suffix (`-S`, `-T`…)
     * removed. A sender that is a phone number is masked; it should never reach here (personal
     * SMS are refused) but this keeps the guarantee local.
     */
    fun normalizeSender(sender: String): String {
        val trimmed = sender.trim()
        val core = Regex("^[A-Za-z]{2}-(.+?)(?:-[A-Za-z])?$").find(trimmed)?.groupValues?.get(1) ?: trimmed
        return if (core.count { it.isDigit() } >= 4) "{PHONE}" else core.uppercase()
    }
}
