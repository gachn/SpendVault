package online.velozen.spendvault.parser

import online.velozen.spendvault.parser.model.Channel
import online.velozen.spendvault.parser.model.TxnDirection

/** What a recognised bank SMS actually says happened. */
enum class SmsKind {
    /** Ordinary movement on a bank account. */
    BANK,

    /** A purchase on a credit card. */
    CARD_SPEND,

    /** A purchase that was reversed or refunded to a credit card. */
    CARD_REFUND,

    /** The card issuer confirming it received a bill payment. */
    CARD_PAYMENT_IN,

    /** A bank account paying a credit card, where the SMS names the card. */
    CARD_PAYMENT_OUT,

    /** Mentions money, but none moved: reminders, failures, confirmations of an earlier alert. */
    NOT_A_TRANSACTION,
}

/** Facts read from one bank SMS. Amounts are minor units; [party] is the raw, uncleaned name. */
data class BankRead(
    val kind: SmsKind,
    val amountMinor: Long = 0,
    val currency: String = "INR",
    val direction: TxnDirection = TxnDirection.DEBIT,
    val accountKey: String? = null,
    val party: String? = null,
    val reference: String? = null,
    val channel: Channel = Channel.UNKNOWN,
    /** Masked tail of the other account, or of the card being paid, when the SMS names it. */
    val otherAccount: String? = null,
    /** True when the bank normally sends a separate spend alert for the same purchase. */
    val mayRepeatAlert: Boolean = false,
)

/**
 * Reads the fixed layouts Indian banks use, where the generic regex patterns guess wrong: they
 * mistake the available limit for the amount, a bill reminder for a spend, or the "SMS BLOCK"
 * footer for the merchant. Anything not recognised returns null and falls through to
 * [PatternEngine]. Pure Kotlin, fully on-device.
 */
object BankSmsReader {

    private const val CUR = "(?<cur>TOKEN)"
    private const val AMT = "(?<amt>\\d[\\d,]*(?:\\.\\d{1,2})?)"
    private const val TAIL = "[xX*\\s]*(?<acct>\\d{3,5})"

    private class Layout(
        val kind: SmsKind,
        regex: String,
        val direction: TxnDirection = TxnDirection.DEBIT,
        val channel: Channel? = null,
        val mayRepeatAlert: Boolean = false,
    ) {
        val regex = Regex("(?is)" + regex.replace("TOKEN", Normalize.CURRENCY_TOKEN))
    }

    private val layouts = listOf(
        // ── Card spends ────────────────────────────────────────────────────────────────────
        // Axis: "Spent INR 2\nAxis Bank Card no. XX1234\n<time>\nMERCHANT\nAvl Limit: …"
        Layout(
            SmsKind.CARD_SPEND,
            "^\\s*Spent\\s+$CUR\\s?$AMT\\s*\\n[^\\n]*?Card\\s*no\\.?\\s*$TAIL\\s*\\n[^\\n]*\\n(?<party>[^\\n]*)\\n\\s*Av",
            channel = Channel.CARD,
        ),
        // Axis, older: "Spent\nCard no. XX1234\nINR 2068.82\n<time>\nMERCHANT\nAvl Lmt …"
        Layout(
            SmsKind.CARD_SPEND,
            "^\\s*Spent\\s*\\n[^\\n]*?Card\\s*no\\.?\\s*$TAIL\\s*\\n\\s*$CUR\\s?$AMT\\s*\\n[^\\n]*\\n(?<party>[^\\n]*)\\n\\s*Av",
            channel = Channel.CARD,
        ),
        // HDFC: "Spent Rs.337 On HDFC Bank Card 1234 At SHOP On 2026-…" / "Rs.X spent on … Card x1234 at …"
        Layout(
            SmsKind.CARD_SPEND,
            "(?:Spent\\s+$CUR\\s?$AMT|(?<cur2>TOKEN)\\s?(?<amt2>\\d[\\d,]*(?:\\.\\d{1,2})?)\\s+spent)\\s+on\\s+[^\\n]{0,24}?Card\\s*$TAIL\\s+at\\s+(?<party>.{1,60}?)\\s+on\\s+\\d",
            channel = Channel.CARD,
        ),
        // ICICI: "INR X spent using ICICI Bank Card XX1234 on 18-Mar-26 on SHOP. Avl Limit"
        Layout(
            SmsKind.CARD_SPEND,
            "$CUR\\s?$AMT\\s+spent\\s+using\\s+[^\\n]{0,24}?Card\\s*$TAIL\\s+on\\s+[\\w-]+\\s+(?:on|at)\\s+(?<party>.{1,60}?)\\.\\s*Av",
            channel = Channel.CARD,
        ),
        // Amex: "You've spent INR X on your AMEX card ** 12345 at SHOP on 18 February 2026"
        Layout(
            SmsKind.CARD_SPEND,
            "You.{0,3}ve\\s+spent\\s+$CUR\\s?$AMT\\s+on\\s+your\\s+[^\\n]{0,24}?card\\s*$TAIL\\s+at\\s+(?<party>.{1,60}?)\\s+on\\s+\\d",
            channel = Channel.CARD,
        ),
        // AU: "INR X spent at UPI/NAME on AU Bank Credit Card x1234 20-12-2026"
        Layout(
            SmsKind.CARD_SPEND,
            "$CUR\\s?$AMT\\s+spent\\s+at\\s+(?<party>.{1,60}?)\\s+on\\s+[^\\n]{0,24}?Card\\s*$TAIL",
            channel = Channel.CARD,
        ),
        // HSBC: "HSBC Credit Card xx1234 used at SHOP for INR X on 22/12/26"
        Layout(
            SmsKind.CARD_SPEND,
            "Card\\s*$TAIL\\s+used\\s+at\\s+(?<party>.{1,60}?)\\s+for\\s+$CUR\\s?$AMT\\s+on\\s",
            channel = Channel.CARD,
        ),
        // Axis autopay: "Autopay txn for INR X was successfully processed on your … Card no. XX1234 … at SHOP on"
        Layout(
            SmsKind.CARD_SPEND,
            "Autopay\\s+txn\\s+for\\s+$CUR\\s?$AMT\\s+was\\s+successfully\\s+processed\\s+on\\s+your\\s+[^\\n]{0,24}?Card\\s*no\\.?\\s*$TAIL.*?\\bat\\s+(?<party>.{1,60}?)\\s+on\\s+\\d",
            channel = Channel.CARD,
            mayRepeatAlert = true,
        ),
        // ICICI autopay: "processed the payment of INR X for SHOP, as per the Standing Instruction … Card 1234"
        Layout(
            SmsKind.CARD_SPEND,
            "processed\\s+the\\s+payment\\s+of\\s+$CUR\\s?$AMT\\s+for\\s+(?<party>.{1,60}?),\\s*as\\s+per\\s+the\\s+Standing\\s+Instruction.*?Credit\\s+Card\\s*$TAIL",
            channel = Channel.CARD,
            mayRepeatAlert = true,
        ),

        // ── Money back on a card ───────────────────────────────────────────────────────────
        Layout(
            SmsKind.CARD_REFUND,
            "Transaction\\s+of\\s+$CUR\\s?$AMT\\s+on\\s+[^\\n]{0,24}?Card\\s*no\\.?\\s*$TAIL.*?\\bat\\s+(?<party>.{1,60}?)\\s+has\\s+been\\s+reversed",
            TxnDirection.CREDIT, Channel.CARD,
        ),
        Layout(
            SmsKind.CARD_REFUND,
            "Txn\\s+reversal\\s+of\\s+$CUR\\s?$AMT\\s+at\\s+(?<party>.{1,60}?)\\s+was\\s+successful.*?Card\\s*no\\.?\\s*$TAIL",
            TxnDirection.CREDIT, Channel.CARD,
        ),

        // ── A bank account paying a card ───────────────────────────────────────────────────
        // HSBC: "A/c 012-345***-678 has been debited with INR X- on 02OCT as payment to … Card ending with 1234"
        Layout(
            SmsKind.CARD_PAYMENT_OUT,
            "A/c\\s+[\\d*xX-]*?(?<acct>\\d{3,4})\\s+(?:has\\s+been|is)\\s+debited\\s+with\\s+$CUR\\s?$AMT[^\\n]*?as\\s+payment\\s+to(?:wards)?\\s[^\\n]*?card\\s+ending\\s+(?:with\\s+)?(?<other>\\d{4})",
        ),

        // ── Bank transfers that name the other side ────────────────────────────────────────
        // HSBC NEFT out: "A/c … is debited with INR X- on 06DEC with UTR R as NEFT via Online to HDFC A/c ***1234 NAME . Avl Bal"
        Layout(
            SmsKind.BANK,
            "A/c\\s+[\\d*xX-]*?(?<acct>\\d{3,4})\\s+is\\s+debited\\s+with\\s+$CUR\\s?$AMT[^\\n]*?\\bUTR\\s+(?<ref>\\w{8,})\\s+as\\s+(?:NEFT|RTGS|IMPS)[^\\n]*?\\sto\\s+[^\\n]*?A/c\\s+[xX*]*(?<other>\\d{3,4})\\s*(?<party>[^\\n]*?)\\s*\\.\\s*Av",
            channel = Channel.NEFT,
        ),
        // HSBC NEFT in: "… is credited with INR X+ on … with UTR R as NEFT from BANK A/c ***1234 of NAME . Your Avl Bal"
        Layout(
            SmsKind.BANK,
            "A/c\\s+[\\d*xX-]*?(?<acct>\\d{3,4})\\s+is\\s+credited\\s+with\\s+$CUR\\s?$AMT[^\\n]*?\\bUTR\\s+(?<ref>\\w{8,})\\s+as\\s+(?:NEFT|RTGS|IMPS)\\s+from\\s+[^\\n]*?A/c\\s+[xX*]*(?<other>\\d{3,4})\\s+of\\s+(?<party>[^\\n]*?)\\s*\\.\\s*(?:Your\\s+)?Av",
            TxnDirection.CREDIT, Channel.NEFT,
        ),
        // HDFC UPI: "Sent Rs.X\nFrom HDFC Bank A/C *1234\nTo NAME\nOn …\nRef N"
        Layout(
            SmsKind.BANK,
            "Sent\\s+$CUR\\s?$AMT\\s*\\n\\s*From\\s+[^\\n]*?A/C\\s*$TAIL\\s*\\n\\s*To\\s+(?<party>[^\\n]+?)\\s*\\n\\s*On\\s[^\\n]*\\n\\s*Ref\\s*(?<ref>\\d{6,})",
            channel = Channel.UPI,
        ),
        // HDFC UPI to an account: "Rs. X debited from a/c *1234 on D to a/c **5678 (UPI Ref No. N)"
        Layout(
            SmsKind.BANK,
            "$CUR\\s?$AMT\\s+debited\\s+from\\s+[^\\n]{0,16}?a/c\\s*$TAIL\\s+on\\s+\\S+\\s+to\\s+a/c\\s+[xX*]*(?<other>\\d{3,4})[^\\n]*?Ref\\s*No\\.?\\s*(?<ref>\\d{6,})",
            channel = Channel.UPI,
        ),
        // HDFC IMPS out: "IMPS INR X\nsent from HDFC Bank A/c XX1234 on D\nTo A/c xxx5678\nRef-N"
        Layout(
            SmsKind.BANK,
            "IMPS\\s+$CUR\\s?$AMT\\s+sent\\s+from\\s+[^\\n]{0,16}?A/c\\s*$TAIL\\s+on\\s+\\S+\\s+To\\s+A/c\\s+[xX*]*(?<other>\\d{3,4})\\s+Ref\\s*-?\\s*(?<ref>\\d{6,})",
            channel = Channel.IMPS,
        ),
        // HDFC deposit: "INR X deposited in HDFC Bank A/c XX1234 on D for NARRATION.Avl bal"
        Layout(
            SmsKind.BANK,
            "$CUR\\s?$AMT\\s+deposited\\s+in\\s+[^\\n]{0,16}?A/c\\s*$TAIL\\s+on\\s+\\S+\\s+for\\s+(?<narration>[^\\n]+?)\\s*\\.?\\s*Avl",
            TxnDirection.CREDIT,
        ),
        // HDFC mandate: "INR X deducted from HDFC Bank A/C No 1234 towards NAME UMRN: …"
        Layout(
            SmsKind.BANK,
            "$CUR\\s?$AMT\\s+(?:deducted\\s+from|debited\\s+to)\\s+[^\\n]{0,16}?A/C\\s*(?:No\\.?)?\\s*$TAIL\\s+towards\\s+(?<party>[^\\n]{1,60}?)\\s+(?:/\\s*\\d+\\s+)?(?:with\\s+)?UMRN:?\\s*(?<ref>\\w{8,})",
            mayRepeatAlert = true,
        ),
        // ICICI account to account: "Acct XXX123 debited with INR X on D. Acct XXX456 credited.UPI:N"
        Layout(
            SmsKind.BANK,
            "Acct\\s*$TAIL\\s+debited\\s+(?:with|for)\\s+$CUR\\s?$AMT\\s+on\\s+\\S+?[.&]?\\s+(?:and\\s+)?Acct\\s+[xX*]*(?<other>\\d{3,4})\\s+credited[^\\n]*?(?<ref>\\d{9,})",
            channel = Channel.UPI,
        ),
        // ICICI UPI out: "Acct XX123 debited for Rs X on D; NAME credited. UPI:N"
        Layout(
            SmsKind.BANK,
            "Acct\\s*$TAIL\\s+debited\\s+for\\s+$CUR\\s?$AMT\\s+on\\s+[\\w-]+\\s*[;&]\\s*(?<party>[^\\n;]{1,60}?)\\s+credited\\.?\\s*(?:UPI|IMPS)[:\\s]*(?<ref>\\d{6,})",
            channel = Channel.UPI,
        ),
        // ICICI UPI in: "Acct XX123 is credited with Rs X on D from NAME. UPI:N"
        Layout(
            SmsKind.BANK,
            "Acct\\s*$TAIL\\s+is\\s+credited\\s+with\\s+$CUR\\s?$AMT\\s+on\\s+\\S+\\s+from\\s+(?<party>[^\\n]{1,60}?)\\.\\s*UPI[:\\s]*(?<ref>\\d{6,})",
            TxnDirection.CREDIT, Channel.UPI,
        ),
        // ICICI, newer UPI: "Account XX123 is debited for Rs X on D at T for payment to NAME from UPI App. UPI Ref. No.: N"
        Layout(
            SmsKind.BANK,
            "Account\\s*$TAIL\\s+is\\s+debited\\s+(?:for|with)\\s+$CUR\\s?$AMT\\s+on\\s[^\\n]*?\\bfor\\s+payment\\s+to\\s+(?<party>[^\\n]{1,60}?)\\s+(?:from|via)\\s+UPI\\b[^\\n]*?Ref\\.?\\s*No\\.?[:\\s]*(?<ref>\\d{6,})",
            channel = Channel.UPI,
        ),
        // "Account XX123 is credited with Rs X on D at T for payment received from NAME via UPI App. UPI Ref. No.: N"
        Layout(
            SmsKind.BANK,
            "Account\\s*$TAIL\\s+is\\s+credited\\s+with\\s+$CUR\\s?$AMT\\s+on\\s[^\\n]*?\\bpayment\\s+received\\s+from\\s+(?<party>[^\\n]{1,60}?)\\s+(?:from|via)\\s+UPI\\b[^\\n]*?Ref\\.?\\s*No\\.?[:\\s]*(?<ref>\\d{6,})",
            TxnDirection.CREDIT, Channel.UPI,
        ),
        // Union Bank mobile transfer: "A/c*1234 Dr Rs X on D T by MB N Fv.NAME, Bal Rs Y"
        Layout(
            SmsKind.BANK,
            "A/c\\s*$TAIL\\s+Dr\\.?\\s+$CUR\\s?$AMT\\s+on\\s[^\\n]*?\\bby\\s+\\w+\\s+(?<ref>\\d{9,})\\s+Fv\\.?\\s*(?<party>[^\\n,]{1,60}?)\\s*,\\s*Bal",
            channel = Channel.UPI,
        ),
        // ICICI IMPS in: "Account XX123 is credited with Rs X on D by Account linked to mobile number XXXXX12345. IMPS Ref. no. N"
        Layout(
            SmsKind.BANK,
            "Account\\s*$TAIL\\s+is\\s+credited\\s+with\\s+$CUR\\s?$AMT\\s+on\\s+\\S+\\s+by\\s+(?<party>Account\\s+linked\\s+to\\s+mobile\\s+number\\s+\\w+)\\.\\s*IMPS\\s+Ref\\.?\\s*no\\.?\\s*(?<ref>\\d{6,})",
            TxnDirection.CREDIT, Channel.IMPS,
        ),
        // ICICI credit with narration: "Account XX123 credited:Rs. X on D. Info NARRATION. Available Balance"
        Layout(
            SmsKind.BANK,
            "Account\\s*$TAIL\\s+credited:\\s*$CUR\\s?$AMT\\s+on\\s+[\\w-]+\\.\\s*Info:?\\s*(?<narration>[^\\n]+?)\\.\\s*Available",
            TxnDirection.CREDIT,
        ),
        // Federal IMPS out: "Debited Rs X from a/c X1234 on D via IMPS to XX567.Ref N"
        Layout(
            SmsKind.BANK,
            "Debited\\s+$CUR\\s?$AMT\\s+from\\s+a/c\\s*$TAIL\\s+on\\s[^\\n]*?via\\s+(?:IMPS|NEFT|UPI)\\s+to\\s+[xX*]*(?<other>\\d{3,4})[^\\n]*?Ref\\s*(?<ref>\\d{6,})",
            channel = Channel.IMPS,
        ),
        // Federal, older: "a/c X1234 (is) debited for Rs.X on D and (a/c) XX567 credited (IMPS Ref no. N)"
        Layout(
            SmsKind.BANK,
            "a/c\\.?\\s*(?:no\\.?)?\\s*$TAIL\\s+(?:is\\s+)?debited\\s+for\\s+$CUR\\s?$AMT\\s+on\\s+\\S+\\s+and\\s+(?:a/c\\s+)?[xX*]*(?<other>\\d{3,4})\\s+credited[^\\n]*?Ref\\s*no\\.?\\s*(?<ref>\\d{6,})",
            channel = Channel.IMPS,
        ),
        // SBI: "Your Ac Xx1234 debited Rs.X for transfer to NAME Ac Xx5678 dt D Ref R."
        Layout(
            SmsKind.BANK,
            "\\bA/?c\\s*$TAIL\\s+debited\\s+$CUR\\s?$AMT\\s+for\\s+transfer\\s+to\\s+(?<party>[^\\n]{1,60}?)\\s+A/?c\\s+[xX*]*(?<other>\\d{3,4})\\s[^\\n]*?Ref\\s*(?<ref>\\w{8,})",
            channel = Channel.IMPS,
        ),
        // HDFC UPI in: "Rs.X credited to HDFC Bank A/c XX1234 on D from VPA name@bank (UPI N)"
        Layout(
            SmsKind.BANK,
            "$CUR\\s?$AMT\\s+credited\\s+to\\s+[^\\n]{0,16}?A/c\\s*$TAIL\\s+on\\s+\\S+\\s+from\\s+VPA\\s+(?<party>\\S+@\\w+)\\s*\\(UPI\\s*(?<ref>\\d{6,})",
            TxnDirection.CREDIT, Channel.UPI,
        ),
    )

    /** An issuer saying it received a bill payment. Wording varies too much for one layout. */
    private val cardPaymentCue = Regex(
        "(?is)\\bpayment\\b.{0,60}?\\b(?:received|credited)\\b.{0,60}?\\b(?:credit\\s+card|your\\s+card|amex\\s+card|card\\s+ending)" +
            "|received\\s+(?:a|your)\\s+payment\\s+of\\b.{0,40}?\\bcredit\\s+card",
    )
    private val cardPaymentAmount = Regex("(?i)payment\\s+of\\s+(${Normalize.CURRENCY_TOKEN})\\s?(\\d[\\d,]*(?:\\.\\d{1,2})?)")
    private val cardTail = Regex("(?i)\\bcard\\s*(?:account\\s*)?(?:no\\.?|ending(?:\\s+(?:with|in))?)?\\s*(?:\\d?[x*]+)?\\s*(\\d{4,5})\\b")
    private val cardPaymentRef = Regex("(?i)(?:ref(?:erence)?\\s*(?:no\\.?|#|:)*|utr)\\s*[:#.]*\\s*([A-Z0-9]{8,})")

    private val notMoved = listOf(
        // The bank says the debit did not happen.
        "\\bnot\\s+(?:been\\s+)?debited\\b",
        "\\b(?:transaction|txn|payment|debit|autopay|mandate)\\b[^\\n.]{0,80}\\b(?:has\\s+failed|failed|was\\s+unsuccessful|unsuccessful|not\\s+successful|(?:was|is|been)\\s+declined)\\b",
        "\\b(?:unsuccessful|failed)\\s+(?:payment|transaction)",
        "\\btransaction\\s+(?:of\\b.{0,30}?\\bis\\s+)?declined\\b",
        "\\bpayment\\s+attempt\\b.{0,120}?\\bunsuccessful\\b",
        "\\bunable\\s+to\\s+confirm\\s+(?:txn|transaction)\\b",
        // Card statements (CardBillParser reads those), bill reminders and upcoming standing instructions.
        "^\\s*Payment\\s+of\\b.{0,90}?\\bCard\\b.{0,40}?\\bis\\s+due\\s+on\\b",
        "\\bto\\s+be\\s+debited\\s+from\\s+your\\b.{0,120}?\\bis\\s+due\\b",
        "\\bstatement\\s+for\\s+(?:your\\s+)?[^\\n]{0,30}?\\bcard\\b.{0,60}?\\b(?:has\\s+been|is)\\s+generated\\b",
        "\\bcard\\b.{0,30}?\\bstatement\\s+is\\s+sent\\s+to\\b",
        // HSBC acknowledges a card bill payment before posting it; the bank debit already recorded it.
        "\\bpayment\\s+request\\s+of\\b.{0,120}?\\breceived\\b.{0,160}?\\bonce\\s+posted\\b",
        "\\brequest\\s+to\\s+skip\\s+payment\\b",
        "\\boverdue\\b",
        // "Your NEFT reached the other account": the debit alert already recorded it.
        "\\bNEFT\\s+transaction\\s+with\\s+reference\\s+number\\b.{0,120}?\\bcredited\\s+to\\b",
        "\\bNEFT\\s+money\\s+transfer\\s+Txn\\s+No\\b.{0,120}?\\bcredited\\s+to\\b",
        // Foreign remittance still at the correspondent bank; the rupee credit follows.
        "\\bnostro\\b",
        "\\bmandate\\)?\\b.{0,80}?\\breceived\\s+today\\s+for\\s+processing\\b",
    ).map { Regex("(?is)$it") }

    private val oneTimeCode = Regex("(?i)\\b(?:otp|one[- ]time\\s+pass(?:word|code))\\b")

    fun read(body: String): BankRead? {
        if (oneTimeCode.containsMatchIn(body)) return null
        if (notMoved.any { it.containsMatchIn(body) }) return BankRead(SmsKind.NOT_A_TRANSACTION)
        readCardPayment(body)?.let { return it }
        for (layout in layouts) {
            val m = layout.regex.find(body) ?: continue
            val amount = Normalize.amountToMinor(m.groupOrNull("amt") ?: m.groupOrNull("amt2")) ?: continue
            val narration = m.groupOrNull("narration")?.let(Narration::parse)
            return BankRead(
                kind = layout.kind,
                amountMinor = amount,
                currency = Normalize.currency(m.groupOrNull("cur") ?: m.groupOrNull("cur2")),
                direction = layout.direction,
                accountKey = Normalize.maskAccount(m.groupOrNull("acct")),
                party = cleanParty(m.groupOrNull("party")) ?: narration?.party,
                reference = m.groupOrNull("ref") ?: narration?.reference,
                channel = layout.channel ?: Normalize.channel(m.groupOrNull("narration") ?: ""),
                otherAccount = m.groupOrNull("other")?.let(Normalize::maskAccount),
                mayRepeatAlert = layout.mayRepeatAlert,
            )
        }
        return null
    }

    private fun readCardPayment(body: String): BankRead? {
        if (!cardPaymentCue.containsMatchIn(body)) return null
        val amount = cardPaymentAmount.find(body) ?: return null
        val tail = cardTail.findAll(body).lastOrNull()?.groupValues?.get(1) ?: return null
        val minor = Normalize.amountToMinor(amount.groupValues[2])?.takeIf { it > 0 } ?: return null
        return BankRead(
            kind = SmsKind.CARD_PAYMENT_IN,
            amountMinor = minor,
            currency = Normalize.currency(amount.groupValues[1]),
            direction = TxnDirection.CREDIT,
            accountKey = Normalize.maskAccount(tail),
            party = CARD_PAYMENT_PARTY,
            reference = cardPaymentRef.find(body)?.groupValues?.get(1)?.takeIf { r -> r.any(Char::isDigit) },
            channel = Channel.CARD,
        )
    }

    /** "UPI/NAME" → "NAME", "..SHOP_" → "SHOP"; null when nothing readable is left. */
    private fun cleanParty(raw: String?): String? = raw
        ?.replace(Regex("(?i)^\\s*UPI/"), "")
        ?.trim(' ', '.', ',', '_', '-', '*', '\r')
        ?.takeIf { p -> p.any(Char::isLetterOrDigit) }

    const val CARD_PAYMENT_PARTY = "Card bill payment"
}

/**
 * The free-text narration banks attach to a credit: "NEFT Cr-IFSC-SENDER-RECEIVER-REF",
 * "NEFT-REF-SENDER", "ACH*COMPANY*REF", "Interest paid".
 */
internal data class Narration(val party: String?, val reference: String?) {
    companion object {
        private val transfer = Regex("(?i)^\\s*(?:NEFT|RTGS|IMPS|FT|UPI)\\b")
        private val cr = Regex("(?i)^\\s*(?:NEFT|RTGS|IMPS)\\s*Cr\\s*-\\s*[^-]*-")
        private val title = Regex("(?i)^(?:mr|mrs|ms|m/s|dr)\\.?\\s+")

        fun parse(raw: String): Narration {
            val text = raw.trim()
            val refs = BankReference.all(text)
            return when {
                cr.containsMatchIn(text) ->
                    Narration(name(text.replaceFirst(cr, "").substringBefore('-')), refs.firstOrNull())
                transfer.containsMatchIn(text) -> {
                    val parts = text.split('-').drop(1).filter { p -> p.isNotBlank() && p.count(Char::isDigit) < 5 }
                    Narration(parts.firstOrNull()?.let(::name), refs.firstOrNull())
                }
                text.startsWith("ACH*", true) || text.startsWith("BIL*", true) ->
                    Narration(name(text.split('*').getOrNull(1).orEmpty()), refs.firstOrNull())
                text.startsWith("IRM*", true) -> Narration("Foreign remittance", refs.firstOrNull())
                // Drop a leading batch code: "A2AINT01-EMPLOYER NAME", "12345 : NAME"
                else -> Narration(name(text.replace(Regex("^(?:\\d+\\s*:\\s*|(?=[A-Z]*\\d)[A-Z0-9]+-)"), "").substringBefore("-X").take(40)), refs.firstOrNull())
            }
        }

        private fun name(s: String): String? =
            s.trim().replace(title, "").trim(' ', '*', '-', '.').takeIf { n -> n.any(Char::isLetter) }
    }
}

/** Bank reference numbers (UPI/IMPS RRN, NEFT UTR) that appear on both legs of one transfer. */
object BankReference {
    private val upi = Regex("(?i)(?:UPI|IMPS|RRN|Ref)\\b[^\\n\\d]{0,12}(\\d{12})\\b")
    private val utr = Regex("\\b([A-Z]{4}[A-Z]?\\d{10,18}|N\\d{15})\\b")

    fun all(body: String): Set<String> =
        (upi.findAll(body) + utr.findAll(body)).mapTo(LinkedHashSet()) { it.groupValues[1] }
}
