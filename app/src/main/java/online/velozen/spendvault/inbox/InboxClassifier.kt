package online.velozen.spendvault.inbox

import online.velozen.spendvault.parser.PatternRegex
import online.velozen.spendvault.parser.BuiltinPatterns
import online.velozen.spendvault.parser.FinancialSenderFilter
import online.velozen.spendvault.inbox.SenderId.DltType
import online.velozen.spendvault.inbox.SenderId.Kind

/**
 * On-device smart-inbox classifier (SPEC §5.2 INB-1/INB-2). Pure Kotlin, no Android
 * imports, deterministic, no ML.
 *
 * Pipeline, first decisive stage wins:
 *  1. user [SenderRule]s (matched on [SenderId.key], so one rule covers every operator prefix)
 *  2. OTP keyword + code-token heuristic (the full extractor lives in `otp/OtpDetector`)
 *  3. spam score (scam phrasing, links, unknown phone sender) — ≥ [SPAM_THRESHOLD]
 *  4. transaction: money + past-tense txn verb + account/channel cue, or a
 *     [BuiltinPatterns] seed match, or a balance alert from a known bank sender
 *  5. promotional: DLT `-P` suffix or strong promo phrasing
 *  6. bill / due-date reminders and service updates (delivery, booking, recharge, govt)
 *  7. saved contact or phone number ⇒ PERSONAL; DLT `-S/-T/-G` or other business sender
 *     ⇒ BILL_UPDATE; short codes ⇒ BILL_UPDATE
 *
 * Contacts are trusted: for a saved contact only rules and an explicit OTP keyword can
 * move the message out of PERSONAL.
 *
 * Thread-safe: holds only immutable state. Build a new instance when rules change.
 */
class InboxClassifier(rules: Collection<SenderRule> = emptyList()) {

    private val ruleByKey: Map<String, InboxCategory> =
        rules.filter { it.key.isNotEmpty() }.associate { it.key to it.category }

    /**
     * @param isContact sender is a saved phonebook contact.
     * @param otpDetected the dedicated OtpDetector already found a code; skips the built-in
     *   keyword heuristic and files the message under OTP (user rules still win).
     */
    fun classify(
        sender: String,
        body: String,
        isContact: Boolean = false,
        otpDetected: Boolean = false,
    ): InboxClassification {
        val id = SenderId.parse(sender)
        val text = body.trim()

        // 1. User rules.
        ruleByKey[id.key]?.let { return InboxClassification(it, 1.0f, "rule") }

        // 2. OTP.
        if (otpDetected) return InboxClassification(InboxCategory.OTP, 0.99f, "otp-detector")
        val otp = otpStrength(text, allowWeak = !isContact)
        if (otp > 0) {
            return InboxClassification(InboxCategory.OTP, if (otp >= 2) 0.97f else 0.85f, "otp")
        }

        if (isContact) return InboxClassification(InboxCategory.PERSONAL, 0.95f, "contact")

        val financialSender = id.kind == Kind.ALPHANUMERIC && FinancialSenderFilter.isFinancialSender(id.header)

        // 3. Spam.
        val spam = spamScore(id, text, financialSender)
        if (spam >= SPAM_THRESHOLD) {
            return InboxClassification(InboxCategory.SPAM, (0.6f + 0.07f * spam).coerceAtMost(0.98f), "spam")
        }

        val business = id.kind != Kind.PHONE && id.kind != Kind.EMPTY
        val promo = promoScore(text)

        // 4. Transaction.
        if (business && id.dltType != DltType.PROMOTIONAL && isTransaction(text, financialSender, promo)) {
            return InboxClassification(InboxCategory.TRANSACTION, if (financialSender) 0.95f else 0.88f, "txn")
        }

        // 5. Promotional.
        if (id.dltType == DltType.PROMOTIONAL) {
            return InboxClassification(InboxCategory.OFFER, 0.95f, "dlt-P")
        }
        val billish = billCue.containsMatchIn(text) || futureDebitCue.containsMatchIn(text)
        if (promo >= 4 || (promo >= 2 && !billish)) {
            return InboxClassification(InboxCategory.OFFER, if (promo >= 3) 0.9f else 0.8f, "promo")
        }

        // 6. Bills and updates.
        if (business && billish) {
            return InboxClassification(InboxCategory.BILL_UPDATE, 0.88f, "bill")
        }
        if (business && updateCue.containsMatchIn(text)) {
            return InboxClassification(InboxCategory.BILL_UPDATE, 0.8f, "update")
        }

        // 7. Fall-through by sender shape.
        return when (id.kind) {
            Kind.PHONE, Kind.EMPTY -> InboxClassification(InboxCategory.PERSONAL, 0.8f, "phone")
            Kind.SHORT_CODE -> InboxClassification(InboxCategory.BILL_UPDATE, 0.6f, "short-code")
            Kind.ALPHANUMERIC -> when {
                promo >= 1 && id.dltType == null -> InboxClassification(InboxCategory.OFFER, 0.6f, "promo-weak")
                id.dltType != null -> InboxClassification(InboxCategory.BILL_UPDATE, 0.7f, "dlt-${id.dltType.name[0]}")
                else -> InboxClassification(InboxCategory.BILL_UPDATE, 0.55f, "business")
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // OTP
    // ---------------------------------------------------------------------------------------

    /** 2 = strong keyword near a code, 1 = weak keyword near a code, 0 = not an OTP. */
    private fun otpStrength(text: String, allowWeak: Boolean): Int {
        val tokens = codeTokens(text)
        if (tokens.isEmpty()) return 0
        val strong = otpStrongKw.findAll(text).map { it.range }.toList()
        if (text.startsWith("<#>") && strong.isNotEmpty()) return 2
        if (tokens.any { t -> strong.any { near(t, it, 80) } }) return 2
        if (!allowWeak) return 0
        val weak = otpWeakKw.findAll(text).map { it.range }.toList()
        return if (tokens.any { t -> weak.any { near(t, it, 40) } }) 1 else 0
    }

    private fun near(a: IntRange, b: IntRange, window: Int): Boolean =
        a.first - b.last <= window && b.first - a.last <= window

    /** 4–8 digit tokens (or `G-123456` style) that are not amounts, dates, times or masks. */
    private fun codeTokens(text: String): List<IntRange> = codeToken.findAll(text).mapNotNull { m ->
        val r = m.groups[1]!!.range
        val before = text.substring(maxOf(0, r.first - 14), r.first).lowercase()
        val prev = text.getOrNull(r.first - 1)
        val next = text.getOrNull(r.last + 1)
        val next2 = text.getOrNull(r.last + 2)
        when {
            prev != null && prev in "/:,." -> null
            prev == '-' && text.getOrNull(r.first - 2)?.isDigit() == true -> null
            next != null && next in "/:-," && next2?.isDigit() == true -> null
            next == '.' && next2?.isDigit() == true -> null
            amountOrMaskBefore.containsMatchIn(before) -> null
            else -> r
        }
    }.toList()

    // ---------------------------------------------------------------------------------------
    // Spam
    // ---------------------------------------------------------------------------------------

    private fun spamScore(id: SenderId, text: String, financialSender: Boolean): Int {
        var s = 0
        if (lotteryCue.containsMatchIn(text)) s += 3
        val trustedHeader = id.dltType != null || financialSender
        if (threatCue.containsMatchIn(text)) s += if (trustedHeader) 1 else 3
        if (loanScamCue.containsMatchIn(text)) s += 2
        if (jobScamCue.containsMatchIn(text)) s += 3
        if (parcelScamCue.containsMatchIn(text)) s += 3
        if (coercionCue.containsMatchIn(text)) s += 3
        if (adultCue.containsMatchIn(text)) s += 3
        if (lookalikeUrlCue.containsMatchIn(text)) s += 6
        if (id.kind == Kind.PHONE && moneyCue.containsMatchIn(text) && businessVoiceCue.containsMatchIn(text)) s += 2
        if (urgencyCue.containsMatchIn(text)) s += 1
        if (callNumberCue.containsMatchIn(text)) s += 1
        if (urlCue.containsMatchIn(text)) {
            s += 1
            if (shadyUrlCue.containsMatchIn(text)) s += 2
        }
        if (id.kind == Kind.ALPHANUMERIC && !financialSender) {
            // Headers that name a bank or a scam hook but are not a known bank sender.
            if (bankBrandHeader.containsMatchIn(id.header)) s += 1
            if (scamHookHeader.containsMatchIn(id.header)) s += 2
        }
        s += when {
            id.kind == Kind.PHONE -> 2
            id.kind == Kind.EMPTY -> 1
            financialSender && id.isDltRegistered -> -4
            id.dltType == DltType.GOVERNMENT -> -4
            id.dltType != null -> -2
            id.isDltRegistered -> -1
            else -> 0
        }
        return s
    }

    // ---------------------------------------------------------------------------------------
    // Transactions
    // ---------------------------------------------------------------------------------------

    private fun isTransaction(text: String, financialSender: Boolean, promo: Int): Boolean {
        // A reminder of a future debit/credit is a bill/update, unless money also already moved.
        if (futureDebitCue.containsMatchIn(text) && !pastMoneyVerb.containsMatchIn(text)) return false
        val money = moneyCue.containsMatchIn(text)
        if (!money) return false
        val verb = txnVerb.containsMatchIn(text)
        val channel = channelCue.containsMatchIn(text)
        if (verb && channel) return true
        if (verb && financialSender && promo < 2) return true
        if (financialSender && balanceCue.containsMatchIn(text) && !billCue.containsMatchIn(text)) return true
        return promo < 2 && seedPatterns.any { it.containsMatchIn(text) }
    }

    // ---------------------------------------------------------------------------------------
    // Promotions
    // ---------------------------------------------------------------------------------------

    private fun promoScore(text: String): Int {
        var s = promoStrong.findAll(text).count() * 2
        s += promoWeak.findAll(text).map { it.value.lowercase() }.distinct().count()
        return s
    }

    companion object {
        const val SPAM_THRESHOLD = 4

        private const val CI = "(?i)"
        private const val CURRENCY = "(?:inr|rs[.:]?|usd|eur|gbp|aed|[₹$€£])"

        private val seedPatterns: List<Regex> by lazy {
            BuiltinPatterns.seeds.mapNotNull { runCatching { PatternRegex.compile(it.bodyRegex) }.getOrNull() }
        }

        // OTP
        private val otpStrongKw = Regex(
            "$CI\\b(?:otp|one[- ]?time[- ]?pass(?:word|code)?|verification code|security code|" +
                "auth(?:entication)? code|login code|confirmation code|passcode|2fa code|" +
                "code (?:to|for) (?:verify|login|log in|sign in|reset))\\b",
        )
        private val otpWeakKw = Regex("$CI\\b(?:code|pin|verify|verification)\\b")
        private val codeToken = Regex("(?:^|[^A-Za-z0-9])(?:G-)?(\\d{4,8}|\\d{3}[- ]\\d{3})(?![A-Za-z0-9])")
        private val amountOrMaskBefore = Regex(
            "$CI(?:$CURRENCY\\s?$|a/c\\s?(?:no\\.?)?\\s?$|ac\\s?$|acct\\s?$|card\\s?(?:no\\.?)?\\s?$|" +
                "ending\\s?(?:with\\s?)?$|x+$|\\*+$|ref\\s?(?:no\\.?)?\\s?$|pnr\\s?(?:no\\.?)?:?\\s?$|" +
                "order\\s?(?:id|no\\.?)?:?\\s?#?$|#$|year\\s?$|in\\s?$|by\\s?$|on\\s?$|till\\s?$)",
        )

        // Spam
        private val lotteryCue = Regex(
            "$CI(?:lottery|lucky draw|jackpot|you (?:have |'ve )?won|prize money|kbc|" +
                "congratulations[^.]{0,60}(?:won|selected|winner)|claim your (?:prize|reward|gift)|click[^.]{0,60}to claim)",
        )
        private val threatCue = Regex(
            "$CI(?:(?:kyc|pan|aadhaa?r)[^.]{0,40}(?:update|expire|expired|pending|suspend|block|not linked)|" +
                "(?:account|a/c|card|sim|connection|number)[^.]{0,30}(?:will be|is|has been|shall be) " +
                "(?:blocked|suspended|deactivated|disconnected|closed|discontinued)|" +
                "(?:electricity|power)[^.]{0,40}disconnect)",
        )
        private val loanScamCue = Regex(
            "$CI(?:(?:instant|easy|quick) (?:personal )?loan|loan (?:approved|sanctioned) (?:instantly|in \\d)|" +
                "without (?:cibil|documents|document)|no cibil|low cibil|bad cibil)",
        )
        private val jobScamCue = Regex(
            "$CI(?:work from home|part[- ]time job|earn\\s?$CURRENCY?\\s?[\\d,]+[^.]{0,20}(?:daily|per day|a day|weekly|per week)|" +
                "daily income|like (?:youtube )?videos|task based job|telegram task)",
        )
        private val parcelScamCue = Regex(
            "$CI(?:parcel|package|shipment|courier)[^.]{0,50}(?:held|on hold|pending|customs|undeliver|failed|returned)" +
                "[^\\n]{0,80}(?:http|www|click|link|pay)",
        )
        private val bankBrandHeader = Regex("SBI|HDFC|ICICI|AXIS|KOTAK|PNB|BANK|RBI")
        private val scamHookHeader = Regex("KYC|PRIZE|LOTT|REWARD|WINNER|LUCKY|REFUND|LOAN")
        private val urgencyCue = Regex(
            "$CI\\b(?:urgent(?:ly)?|immediately|today itself|(?:in|within) 24 ?h(?:ou)?rs?|tonight|act now|" +
                "expires? today|redeem now)\\b",
        )
        private val coercionCue = Regex(
            "$CI(?:\\barrest|legal action|illegal activit|\\bcbi\\b|police case|pay (?:a |the )?fine|" +
                "by mistake[^.]{0,60}(?:return|send back|refund))",
        )
        private val adultCue = Regex("$CI(?:hot girls|\\bescort|dating (?:service|app)|lonely|\\b18\\+)")

        /** Hyphenated host with a phishing word: `hdfc-secure-verify.top`, `incometax-refund-gov.in`. */
        private val lookalikeUrlCue = Regex(
            "$CI\\b[a-z0-9]+(?:-[a-z0-9]+)*-(?:secure|verify|kyc|claim|reward|rewards|refund|dispute|update|gov|bank|" +
                "login|support|help|cancel|unblock)(?:-[a-z0-9]+)*\\.[a-z]{2,6}\\b",
        )

        /** Corporate phrasing that a private phone number has no business using. */
        private val businessVoiceCue = Regex(
            "$CI(?:not you\\?|customer care|your (?:order|account|a/c|card|wallet)|dear (?:customer|user|sir|madam))",
        )
        private val callNumberCue = Regex("$CI(?:call|whatsapp|contact|sms)\\D{0,12}(?:\\+?91[- ]?)?[6-9]\\d{9}\\b")
        private val urlCue = Regex(
            "$CI(?:https?://|www\\.|\\b[a-z][a-z0-9-]+\\.(?:com|in|co|ly|me|xyz|top|click|link|info|online|site|app|live)(?:/|\\b))",
        )
        private val shadyUrlCue = Regex(
            "$CI(?:bit\\.ly|tinyurl|cutt\\.ly|is\\.gd|rb\\.gy|t\\.ly|goo\\.gl|wa\\.me|" +
                "\\.(?:xyz|top|click|info|online|site|buzz|cc|live|icu|shop|vip)\\b|https?://\\d{1,3}\\.\\d{1,3}\\.)",
        )

        // Transactions
        private val moneyCue = Regex(
            "$CI(?:$CURRENCY\\s?[\\d,]+(?:\\.\\d{1,2})?|(?:debited|credited) (?:by|with|for) [\\d,]+\\.\\d{1,2}\\b)",
        )
        private val txnVerb = Regex(
            "$CI\\b(?:debited|credited|spent|withdrawn|received|paid|sent|deposited|refunded|refund|charged|" +
                "transferred|purchase|txn|transaction|reversed|declined|used|using)\\b",
        )
        private val channelCue = Regex(
            "$CI(?:\\ba/c\\b|\\bacct?\\b|account|\\bcard\\b|\\bupi\\b|\\bvpa\\b|wallet|\\bneft\\b|\\bimps\\b|" +
                "\\brtgs\\b|\\bref\\b|\\brrn\\b|\\butr\\b|avl\\.? ?bal|available balance|\\batm\\b|[xX*]{2,}\\d{3,})",
        )
        private val pastMoneyVerb = Regex(
            "$CI(?<!be )(?<!been )\\b(?:debited|credited|paid|spent|withdrawn|received|sent|transferred)\\b",
        )
        private val balanceCue = Regex("$CI(?:av(?:ai)?l(?:able|b)?\\.?\\s*(?:bal|balance|lmt|limit)|balance (?:in|of|is))")
        private val futureDebitCue = Regex(
            "$CI(?:(?:will|shall) be (?:auto[- ]?)?(?:debited|deducted|charged|credited)|" +
                "(?:scheduled|due) (?:to be )?(?:debited|deducted|for (?:auto[- ]?debit|payment))|" +
                "(?:auto[- ]?pay|auto[- ]?debit|e?-?nach|standing instruction|mandate)\\b[^.]{0,40}\\b(?:on|due|scheduled|tomorrow)\\b)",
        )

        // Promotions
        private val promoStrong = Regex(
            "$CI(?:\\b\\d{1,3}\\s?% ?(?:off|cashback|discount)|\\bflat\\s?$CURRENCY?\\s?[\\d,]+\\s?(?:%\\s?)?off|" +
                "\\bupto\\s?\\d{1,3}\\s?%|\\bup to\\s?\\d{1,3}\\s?%|buy \\d+ get \\d+|\\bbogo\\b|" +
                "(?:use|apply) (?:promo |coupon )?code\\s?[A-Z0-9]{4,}|pre-?approved|\\bsale\\b(?! deed)|" +
                "shop now|order now|book now|grab (?:now|it|yours|the)|subscribe now|\\bt&c\\b|\\bt&cs?\\b|\\btnc\\b|" +
                "starting (?:at|@|from)\\s?$CURRENCY)",
        )
        private val promoWeak = Regex(
            "$CI\\b(?:offer|offers|discount|cashback|coupon|voucher|deal|deals|hurry|limited (?:time|period|stock)|" +
                "last (?:day|chance)|exclusive|free|lowest price|apply now|upgrade now|new arrivals|unlock|" +
                "special price|festive|bonanza|launch(?:ed|ing)?|unlimited|reward points|win)\\b",
        )

        // Bills & updates
        private val billCue = Regex(
            "$CI(?:due date|\\bdue on\\b|\\bdue by\\b|\\bis due\\b|\\bwas due\\b|amount due|amt\\.? due|total due|" +
                "min(?:imum)?\\.? (?:amt\\.? |amount )?due|\\bbill (?:of|for|amount|amt|no|number|dated)|\\bbill\\b[^.]{0,30}\\b(?:generated|due)\\b|" +
                "statement (?:for|generated|is generated|has been generated)|\\be-?bill\\b|pay (?:by|before)|" +
                "overdue|outstanding (?:amount|amt|balance|of)|late (?:fee|payment)|emi (?:of|for)\\b[^.]{0,40}\\bdue)",
        )
        private val updateCue = Regex(
            "$CI(?:delivered|shipped|dispatched|out for delivery|order (?:placed|confirmed|#|id)|" +
                "booking (?:confirmed|id|ref)|\\bpnr\\b|\\bticket\\b|appointment|\\brecharge|validity|expir(?:e|es|ed|y|ing)|" +
                "data (?:usage|consumed|limit|pack)|\\brenew|\\bpolicy\\b|premium|complaint|service request|" +
                "registered|application|\\bstatus\\b|updated|reminder|scheduled|aadhaa?r|\\bpan\\b|vaccin|" +
                "\\bchallan\\b|\\bcylinder\\b|\\bpickup\\b|\\btracking\\b|\\bflight\\b|\\bcheck-?in\\b|\\bboarding\\b|" +
                "\\bwelcome\\b|\\bthank you\\b|\\bthanks\\b)",
        )
    }
}
