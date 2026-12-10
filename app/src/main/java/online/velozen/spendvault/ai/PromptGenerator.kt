package online.velozen.spendvault.ai

import online.velozen.spendvault.data.db.RawSmsEntity
import online.velozen.spendvault.privacy.MaskedPayload
import online.velozen.spendvault.privacy.MaskedSms
import online.velozen.spendvault.privacy.OutboundPurpose
import online.velozen.spendvault.privacy.OutboundSanitizer

/**
 * Builds the "learn this SMS format" prompt (SPEC PRIV-3).
 *
 * The model never sees a raw SMS. Each message is category-checked ([AiOutboundGate], PRIV-6) and
 * masked ([OutboundSanitizer], PRIV-2); the model gets the masked text with typed placeholders
 * such as `{AMOUNT}` and `{ACCT}`, and answers with a field map ("amount" -> "AMOUNT"). The
 * parsing regex is then built on the device from the masked template ([AiBatchResult]), so the
 * model is never asked to write a regex against text it cannot see.
 */
object PromptGenerator {

    /**
     * [items] is aligned with the input list: null where the category guard refused the SMS
     * (personal, OTP, spam, unknown). [payload] is null when nothing is sendable.
     */
    class Prepared(val items: List<MaskedSms?>, val payload: MaskedPayload?) {
        val sendable: List<MaskedSms> get() = items.filterNotNull()
    }

    /** Message used for the clipboard flow when no selected SMS may leave the device. */
    const val NOTHING_SENDABLE =
        "None of the selected messages can be sent to an AI: personal and OTP messages never leave the device."

    fun prepare(smsList: List<RawSmsEntity>): Prepared {
        val items = smsList.map { AiOutboundGate.mask(it.sender, it.body) }
        val sendable = items.filterNotNull()
        return Prepared(items, if (sendable.isEmpty()) null else build(sendable))
    }

    /**
     * Masked prompt text for the clipboard ("copy to your AI app") flow. The masked items are
     * remembered in [lastCopiedItems] so the reply pasted back can be resolved against them.
     * Direct API callers use [prepare] / [build] instead.
     */
    fun generate(smsList: List<RawSmsEntity>): String {
        val prepared = prepare(smsList)
        lastCopiedItems = prepared.items
        return prepared.payload?.text ?: NOTHING_SENDABLE
    }

    /** Masked items of the last [generate] call (process lifetime only). */
    @Volatile
    var lastCopiedItems: List<MaskedSms?>? = null
        private set

    fun build(items: List<MaskedSms>): MaskedPayload = OutboundSanitizer.prompt(OutboundPurpose.AI_PATTERN_LEARN) {
        instruction("You are a parser assistant for SpendVault, an Android app that reads bank and wallet SMS.\n")
        instruction(
            "Personal details in each SMS were replaced on the device with placeholders in braces: " +
                "{AMOUNT} amount, {BAL} balance, {ACCT} account or card, {MERCHANT} shop or business, " +
                "{NAME} person, {DATE} date, {TIME} time, {REF} reference, {UPI} UPI ID, {PHONE} phone, " +
                "{EMAIL} email, {URL} link, {OTP} code, {ADDR} address, {NUM} other number. " +
                "A second placeholder of the same kind gets a suffix, as in {AMOUNT_2}.\n\n",
        )
        if (items.size == 1) {
            instruction("SMS:\n")
            instruction("Sender: ").data(items.first().senderId).instruction("\n")
            instruction("Body: \"").sms(items.first()).instruction("\"\n\n")
        } else {
            instruction("SMS list:\n")
            items.forEachIndexed { idx, sms ->
                instruction("${idx + 1}. Sender: ").data(sms.senderId).instruction(", Body: \"").sms(sms).instruction("\"\n")
            }
            instruction("\n")
        }
        instruction(
            "For each SMS, first decide isFinancial: true only if it is an actual bank, wallet or card debit, " +
                "credit or transaction alert. isFinancial is false for marketing, loan offers, delivery updates, " +
                "government notices and any other non-transaction SMS.\n\n",
        )
        instruction(
            "Next decide isReminder: true if the SMS describes money that WILL move in the future (will be " +
                "deducted, is due on, scheduled, autopay or mandate notice before the charge). isReminder is false " +
                "for completed transactions with past-tense verbs such as debited, credited, spent, charged.\n\n",
        )
        instruction(
            "When isFinancial is true and isReminder is false, give a fields map naming which placeholder holds " +
                "each value, using the placeholder name without braces:\n" +
                "- amount: the transaction amount (required)\n" +
                "- account: the account or card of the user (optional)\n" +
                "- party: the merchant or person on the other side (optional)\n" +
                "- balance: the balance after the transaction (optional)\n" +
                "- ref: the transaction reference (optional)\n" +
                "- date: the transaction date (optional)\n" +
                "Leave out a field when the SMS has no such value. Never invent placeholders.\n\n",
        )
        instruction(
            "Also give currency: the three-letter ISO currency code of the amount (for example INR, USD, AED), decided from the " +
                "sender, any explicit code or symbol and the local format. A bare symbol like \$ or Rs is ambiguous " +
                "without that context. Use null only if you cannot tell.\n\n",
        )
        val schema =
            "{ \"isFinancial\": true or false, \"isReminder\": true or false, " +
                "\"name\": \"clean name for this format, like HDFC Bank UPI, or null\", " +
                "\"senderRegex\": \"regex for the sender, or null\", " +
                "\"fields\": { \"amount\": \"AMOUNT\", \"account\": \"ACCT\", \"party\": \"MERCHANT\" }, " +
                "\"currency\": \"currency code or null\" }"
        if (items.size == 1) {
            instruction("Respond ONLY with one JSON object in this shape:\n$schema\n")
        } else {
            instruction("Respond ONLY with a JSON array of exactly ${items.size} objects, one per SMS in the same order, each in this shape:\n$schema\n")
            instruction("Do not truncate, do not use placeholders like ..., and do not omit entries.\n")
        }
        instruction("No markdown code blocks, explanation or other text. Just the raw JSON.")
    }
}
