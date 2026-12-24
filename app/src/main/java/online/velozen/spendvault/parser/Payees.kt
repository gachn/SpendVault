package online.velozen.spendvault.parser

import online.velozen.spendvault.parser.model.SmsMessage

/** Brokers and fund platforms: money sent to them is invested, not spent. */
object InvestmentPayee {
    private val pattern = Regex(
        "(?i)\\b(?:zerodha?|indmoney(?!\\s*credit|\\d)|indian\\s*clearing\\s*corp\\w*|nse\\s*clearing|paytm\\s*money|groww|upstox|" +
            "kuvera|angel\\s*(?:one|broking)|smallcase|dhan|mutual\\s*funds?|bse\\s*limited)\\b",
    )

    fun matches(party: String): Boolean = pattern.containsMatchIn(party)
}

/**
 * A biller thanking the user for a payment ("Payment of Rs. 800 for your broadband connection has
 * been received"). The bank reports the same payment as a debit, and nothing reached the user, so
 * recording it would invent income. Bank messages always name one of the user's accounts or cards.
 */
object MerchantReceipt {
    private val receipt = Regex(
        "(?is)\\bpayment\\s+(?:of|for)\\b.{0,160}?\\b(?:has\\s+been\\s+|was\\s+|is\\s+)?(?:successfully\\s+)?received\\b|" +
            "\\b(?:we\\s+have\\s+)?received\\s+(?:your|a)\\s+payment\\b|\\bthank\\s+you\\s+for\\s+(?:your|the)\\s+payment\\b",
    )
    private val ownAccount = Regex("(?i)\\b(?:a/c|acc?t?|account|card)\\b[^\\n]{0,24}?\\d{3,}|\\bcredited\\b")

    fun matches(sms: SmsMessage): Boolean = receipt.containsMatchIn(sms.body) && !ownAccount.containsMatchIn(sms.body)
}
