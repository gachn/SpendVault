@file:OptIn(MaskingInternals::class)

package online.velozen.spendvault.privacy

/**
 * One SMS after PRIV-2 masking. Only [OutboundSanitizer.maskSms] creates these, and only for
 * [OutboundCategory.FINANCIAL] messages (PRIV-6), so holding a [MaskedSms] proves both.
 *
 * [text] is safe to send. [unmasker] holds the real values and must stay on the device.
 */
class MaskedSms @MaskingInternals internal constructor(
    /** Sender ID with carrier prefix/suffix stripped (`VM-HDFCBK-S` -> `HDFCBK`); digits masked. */
    val senderId: String,
    val text: String,
    val tokens: List<MaskToken>,
    val unmasker: Unmasker,
) {
    fun tokensOf(type: TokenType): List<MaskToken> = tokens.filter { it.type == type }
    fun token(id: String): MaskToken? = Unmasker.normalizeId(id).let { n -> tokens.firstOrNull { it.id == n } }
    override fun toString(): String = "MaskedSms($senderId: $text)"
}

/**
 * The only type the network layer accepts (PRIV-4). Built exclusively by
 * [OutboundSanitizer.prompt]: every string that goes into it passes through the masker first.
 *
 * [text] is the full outbound body. [restore] fills tokens from the prompt's own data/instruction
 * segments back into a response; per-SMS tokens are resolved through [smsItems]' unmaskers.
 */
class MaskedPayload @MaskingInternals internal constructor(
    val purpose: OutboundPurpose,
    val text: String,
    val smsItems: List<MaskedSms>,
    private val dataUnmasker: Unmasker,
) {
    val length: Int get() = text.length

    /**
     * Restore placeholders that came from this payload's data/instruction segments.
     *
     * A payload that carries SMS returns [response] unchanged: each SMS numbers its tokens from
     * `{AMOUNT}` again, so a data-segment id could collide with an SMS id the model echoes back.
     * SMS replies are resolved per item through [smsItems] instead.
     */
    fun restore(response: String): String = if (smsItems.isEmpty()) dataUnmasker.restore(response) else response

    override fun toString(): String = "MaskedPayload($purpose, ${text.length} chars, ${smsItems.size} sms)"

    /**
     * Assembles a payload. Instruction and data strings are scrubbed of identifiers (accounts,
     * phones, emails, UPI IDs, references, OTPs, digit runs of 4+, known contact names) before they
     * are appended; SMS go in only as already-masked [MaskedSms].
     */
    class Builder @MaskingInternals internal constructor(
        private val purpose: OutboundPurpose,
        private val knownNames: Collection<String>,
    ) {
        private val out = StringBuilder()
        private val sms = mutableListOf<MaskedSms>()
        private val counter = TokenCounter()
        private val values = LinkedHashMap<String, String>()

        /** Fixed instruction text written by us. Still scrubbed, as defence in depth. */
        fun instruction(text: String): Builder = append(text)

        /** App-derived data (merchant names, sender IDs, totals). Amounts and merchants kept; identifiers masked. */
        fun data(text: String): Builder = append(text)

        /** Append an SMS that was masked by [OutboundSanitizer.maskSms]. */
        fun sms(masked: MaskedSms): Builder {
            sms += masked
            out.append(masked.text)
            return this
        }

        private fun append(text: String): Builder {
            val result = MaskEngine.mask(text, MaskEngine.Mode.IDENTIFIERS, knownNames, counter)
            values.putAll(result.values)
            out.append(result.text)
            return this
        }

        @OptIn(MaskingInternals::class)
        internal fun build(): MaskedPayload =
            MaskedPayload(purpose, out.toString(), sms.toList(), Unmasker(values.toMap()))
    }
}
