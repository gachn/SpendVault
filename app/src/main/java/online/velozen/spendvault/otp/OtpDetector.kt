package online.velozen.spendvault.otp

import kotlin.math.ceil

/**
 * Finds one-time codes in SMS bodies and app notifications (SPEC §5.3, OTP-1 / OTP-2).
 *
 * Pure Kotlin, no Android dependencies, deterministic. The approach:
 *  1. Normalise the text (Devanagari digits, odd whitespace).
 *  2. Gate on OTP vocabulary (English, Hindi, Hinglish); promotional "use code X" text is dropped.
 *  3. Mask spans that only look like codes: amounts, balances, account / card masks, dates,
 *     times, phone and helpline numbers, percentages.
 *  4. Score every remaining 4–8 digit, split ("482 913") or alphanumeric token by its distance to
 *     the nearest OTP keyword and by structural cues ("OTP is X", "X is your code", "<#> X"),
 *     minus penalties for reference / order / ticket labels. The best token above the threshold
 *     wins.
 *  5. Extract issuer, purpose, validity, and for transaction OTPs amount and merchant.
 */
object OtpDetector {

    private const val ACCEPT_SCORE = 2.0
    private const val FULL_CONFIDENCE_SCORE = 4.0
    private const val KEYWORD_WINDOW = 60

    /**
     * @param body message text (SMS body, or notification title + text).
     * @param sender SMS originating address ("VM-HDFCBK-S", "+14155550100") or notification
     *   title / sender display name.
     * @param timestamp receive time, epoch millis.
     * @return the OTP, or null if the message holds none.
     */
    fun detect(body: String, sender: String, timestamp: Long, source: OtpSource = OtpSource.Sms): OtpResult? {
        val text = normalize(body)
        if (text.length < 6) return null

        val strong = STRONG_KEYWORD.findAll(text).map { it.range }.toList()
        val weak = WEAK_KEYWORD.findAll(text).map { it.range }.toList()
        val useTo = USE_N_TO.containsMatchIn(text)
        if (strong.isEmpty() && weak.isEmpty() && !useTo) return null
        if (strong.isEmpty() && !useTo && PROMO.containsMatchIn(text)) return null
        if (MEETING.containsMatchIn(text) && !OTP_CORE.containsMatchIn(text)) return null

        val masked = BooleanArray(text.length)
        for (re in HARD_MASKS) for (m in re.findAll(text)) {
            val g = (if (m.groups.size > 1) m.groups[1]?.range else null) ?: m.range
            for (i in g) masked[i] = true
        }

        val candidates = findCandidates(text, masked)
        if (candidates.isEmpty()) return null

        val best = candidates
            .map { it to score(text, it, strong, weak) }
            .filter { it.second >= ACCEPT_SCORE }
            .maxWithOrNull(compareBy<Pair<Candidate, Double>> { it.second }.thenByDescending { -it.first.start })
            ?: return null

        val (cand, score) = best
        val content = OtpIssuers.stripBrands(stripBoilerplate(text))
        val purpose = purposeOf(content)
        val validity = validityOf(text)
        val (amount, currency) = if (purpose == OtpPurpose.TRANSACTION) amountOf(text) else null to null
        val merchant = if (purpose == OtpPurpose.TRANSACTION) merchantOf(text) else null
        val issuer = issuerOf(text, sender, source, merchant)

        return OtpResult(
            code = cand.code,
            issuer = issuer,
            purpose = purpose,
            validityMinutes = validity,
            expiresAt = timestamp + (validity ?: OtpResult.DEFAULT_VALIDITY_MINUTES) * 60_000L,
            amount = amount,
            currency = currency,
            merchant = merchant,
            confidence = (score / FULL_CONFIDENCE_SCORE).coerceIn(0.0, 1.0).toFloat(),
            source = source,
            sender = sender,
            receivedAt = timestamp,
        )
    }

    // ---------------------------------------------------------------- normalisation

    internal fun normalize(body: String): String {
        val sb = StringBuilder(body.length)
        for (c in body) {
            sb.append(
                when (c) {
                    in '\u0966'..'\u096F' -> '0' + (c - '\u0966') // Devanagari digits
                    '\u00A0', '\u2007', '\u202F', '\t', '\r', '\n' -> ' '
                    '\u200B', '\u200C', '\u200D', '\uFEFF' -> continue
                    else -> c
                }
            )
        }
        return sb.toString().replace(MULTI_SPACE, " ").trim()
    }

    private val MULTI_SPACE = Regex(" {2,}")

    // ---------------------------------------------------------------- vocabulary

    private const val NL = "(?<![A-Za-z])" // no letter before
    private const val NR = "(?![A-Za-z])" // no letter after

    private val STRONG_KEYWORD = Regex(
        "(?i)$NL(?:OTPs?|O\\.T\\.P\\.?|one[\\s-]?time[\\s-]?(?:password|passcode|pass code|pin|code|pwd)" +
            "|(?:verification|verify|security|secure|login|log[\\s-]?in|sign[\\s-]?in|auth(?:entication|orization|orisation)?" +
            "|confirmation|access|activation|2FA|2-step|two[\\s-]?step|single[\\s-]?use)[\\s-]?code|passcode|2FA|two[\\s-]?factor|TOTP)$NR" +
            "|ओटीपी|ओ\\.टी\\.पी|वन टाइम पासवर्ड|सत्यापन कोड|<#>"
    )

    /** "Use 41827593 to confirm your account": an OTP even with no OTP word in the message. */
    private val USE_N_TO = Regex(
        "(?i)$NL(?:use|enter)\\s+\\d{4,8}\\s+(?:to|for)\\s+(?:verify|confirm|log\\s?in|sign\\s?in|authenticate|activate|register|validate|reset|complete)$NR"
    )
    private val AFTER_TO_VERIFY = Regex(
        "(?i)^\\s*(?:to|for)\\s+(?:verify|confirm|log\\s?in|sign\\s?in|authenticate|activate|register|validate|reset|complete)$NR"
    )
    private val BEFORE_USE_BARE = Regex("(?i)(?<![A-Za-z])(?:use|enter)\\s+$")

    /** Meeting passcodes (Zoom, Webex) are not OTPs unless the message also names an OTP. */
    private val MEETING = Regex("(?i)$NL(?:meeting\\s*id|zoom|webex|webinar|google meet|teams meeting|join (?:the )?(?:meeting|call)|conference id)$NR")
    private val OTP_CORE = Regex("(?i)$NL(?:OTPs?|one[\\s-]?time|(?:verification|security|login|sign[\\s-]?in)\\s?code)$NR|ओटीपी")

    private val WEAK_KEYWORD = Regex("(?i)$NL(?:code|pin|password|pwd|verify|verification)$NR|कोड|पासवर्ड|पिन")

    private val PROMO = Regex(
        "(?i)$NL(?:coupon|promo|offer|cashback|discount|voucher|sale|deal|flat\\s*\\d|use code|apply code|referral|refer|gift ?card|% off|off on)$NR"
    )

    /** Labels of identifiers that are never OTPs: "Ref No 1234", "complaint code is 5678". */
    private const val REF_STRONG =
        "ref(?:erence)?|utr|rrn|txn\\s*(?:id|no|#)|transaction\\s*(?:id|no|number|#)|order|request|req|ticket|complaint" +
            "|srn|policy|invoice|pnr|awb|tracking|booking|consignment|shipment|cheque|chq|consumer|customer\\s*id|cust\\s*id|crn" +
            "|user\\s*id|loan|employee|emp\\s*id|roll|registration\\s*(?:no|number)|application|coupon|promo|voucher|pin\\s*code|pincode" +
            "|dial[\\s-]?in|meeting|conference|room|token|flat|seat|coach|table|gate|terminal|locker|folio|claim|case"

    /** Words that only label an identifier when directly attached ("card 1234"), not in "account is 1234". */
    private const val REF_WEAK = "points?|reward|limit|imps|neft|rtgs|upi|vpa|account|a/c|acct|card|ending|mobile|ph|phone"

    private val REF_LABEL = Regex("(?i)$NL(?:$REF_STRONG|$REF_WEAK)$NR")

    // ---------------------------------------------------------------- masks

    private const val MONTH = "(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*"
    private const val CUR = "(?:rs\\.?|inr|₹|usd|us\\$|\\$|eur|€|£|gbp|aed|sgd|aud|cad)"

    private val HARD_MASKS: List<Regex> = listOf(
        // Amounts with a currency, before or after.
        Regex("(?i)(?<![A-Za-z])$CUR\\s*:?\\s*\\d[\\d,]*(?:\\.\\d+)?"),
        Regex("(?i)\\d[\\d,]*(?:\\.\\d+)?\\s*(?:/-|rs\\b|inr\\b|rupees|rupaye|रुपये|₹)"),
        Regex("(?i)(?<![A-Za-z])(?:amt|amount|rakam|राशि)\\.?\\s*(?:of)?\\s*:?\\s*\\d[\\d,]*(?:\\.\\d+)?"),
        // Balances without currency.
        Regex("(?i)(?<![A-Za-z])(?:avl|avbl|available|clr|closing|ledger|total|net|a/c|acct|wallet)\\.?\\s*bal(?:ance)?\\.?\\s*(?:is|:|-)?\\s*(\\d[\\d,]*(?:\\.\\d+)?)"),
        Regex("(?i)(?<![A-Za-z])bal(?:ance)?\\.?\\s*[:-]\\s*(\\d[\\d,]*(?:\\.\\d+)?)"),
        // Masks: XX1234, **1234, xxxx-1234, 98XXXXXX10, 4321XXXX.
        Regex("(?i)[x*•#]{2,}[\\s-]?\\d{2,6}"),
        Regex("(?i)(?<![A-Za-z0-9])\\d{2,6}[x*•]{2,}[x*•\\d]*"),
        Regex("(?i)(?<![A-Za-z])(?:a/?c|acct|account|card|ac|mobile|mob|phone|number|no)\\.?\\s*(?:no\\.?|number)?\\s*(?:ending|ending with|ending in|ends with|ends in|linked)?\\s*[:#-]?\\s*([x*]*\\d{3,})"),
        Regex("(?i)(?<![A-Za-z])(?:ending|ends)\\s*(?:with|in)?\\s*[:#-]?\\s*([x*]*\\d{2,6})"),
        Regex("(?i)(?<![A-Za-z])(?:last|final)\\s*(?:4|four|6|six)?\\s*digits?\\s*(?:of\\s*[a-z /]+)?\\s*[:#-]?\\s*(\\d{4,6})"),
        Regex("(?i)\\bBLOCK\\s+(?:[A-Z]+\\s+)?(\\d{4})\\b"),
        // Dates.
        Regex("(?<!\\d)\\d{1,2}[-/.]\\d{1,2}[-/.]\\d{2,4}(?!\\d)"),
        Regex("(?<!\\d)\\d{4}[-/.]\\d{1,2}[-/.]\\d{1,2}(?!\\d)"),
        Regex("(?i)(?<!\\d)\\d{1,2}(?:st|nd|rd|th)?[-\\s]?$MONTH[-\\s,']*\\d{2,4}(?!\\d)"),
        Regex("(?i)(?<![A-Za-z])$MONTH\\.?\\s+\\d{1,2}(?:st|nd|rd|th)?,?\\s+\\d{4}(?!\\d)"),
        Regex("(?i)(?<![A-Za-z])$MONTH['\\s-]+\\d{4}(?!\\d)"),
        // Times.
        Regex("(?<!\\d)\\d{1,2}:\\d{2}(?::\\d{2})?(?:\\s?[AaPp]\\.?[Mm]\\.?)?"),
        Regex("(?i)(?<!\\d)\\d{4}\\s?(?:hrs|hours|IST)(?![A-Za-z])"),
        // Phones and helplines.
        Regex("(?<!\\d)(?:\\+?91[-\\s]?|0)?[6-9]\\d{9}(?!\\d)"),
        Regex("(?<!\\d)(?:\\+?91[-\\s]?)?[6-9]\\d{4}[\\s-]\\d{5}(?!\\d)"),
        Regex("(?<!\\d)1[89]00[-\\s]?\\d{2,4}[-\\s]?\\d{3,4}(?!\\d)"),
        Regex("(?<![\\dA-Za-z])\\+\\d{1,3}[-\\s(]*\\d[\\d\\s()-]{6,16}\\d"),
        Regex("(?<!\\d)0\\d{2,4}[-\\s]\\d{6,8}(?!\\d)"),
        Regex(
            "(?i)(?<![A-Za-z])(?:call|dial|helpline|toll[\\s-]?free|customer\\s*care|cust\\s*care|whatsapp|cyber\\s*crime|cybercrime" +
                "|report(?:\\s+(?:it|fraud))?|ph|phone|tel|contact|sms|missed\\s*call)\\s*(?:us)?\\s*(?:on|at|to)?\\s*(?:no\\.?|number)?\\s*[:\\-]?\\s*" +
                "(\\+?\\d[\\d\\s-]{1,15}\\d)"
        ),
        Regex("(?i)(?<![A-Za-z])sms\\b[^.]{0,30}?\\bto\\s+(\\+?\\d{4,})"),
        // Percentages, pincodes, quantities.
        Regex("\\d+(?:\\.\\d+)?\\s?%"),
        Regex("(?i)(?<![A-Za-z])pin\\s?code\\s*[:-]?\\s*(\\d{6})"),
        Regex("(?i)(?<!\\d)\\d+\\s?(?:gb|mb|kb|kg|km|sms|mins of|points|pts|coins|units)(?![A-Za-z])"),
    )

    // ---------------------------------------------------------------- candidates

    private data class Candidate(val code: String, val start: Int, val end: Int, val kind: Kind)

    private enum class Kind(val base: Double) { DIGITS6(1.0), DIGITS(0.8), DIGITS7(0.7), SPLIT(0.8), SPACED(0.8), PREFIXED(1.0), ALNUM(0.6) }

    private val PREFIXED = Regex("(?<![A-Za-z0-9-])([A-Z]{1,3})-(\\d{4,8})(?![A-Za-z0-9])")
    private val SPLIT = Regex("(?<![\\d.,₹$/:A-Za-z-])(\\d{2,4})([\\s-])(\\d{2,4})(?:\\2(\\d{2,4}))?(?![\\d/:]|[.,]\\d|[A-Za-z])")
    /** One digit per group: "5 4 1 9 0 3". Only trusted right after an OTP label. */
    private val SPACED = Regex("(?<![\\d.,])\\d(?: \\d){3,7}(?!\\d|[.,]\\d| \\d)")
    private val DIGITS = Regex("(?<![0-9A-Za-z,₹$/=+])(?<!\\d\\.)\\d{4,8}(?![0-9A-Za-z]|[.,]\\d)")
    private val ALNUM = Regex("(?<![A-Za-z0-9@./=+-])(?=[A-Za-z0-9]{4,8}(?![A-Za-z0-9@-]))(?=[A-Za-z]*\\d)(?=\\d*[A-Za-z])[A-Za-z0-9]{4,8}(?![A-Za-z0-9@-])")
    private val SPLIT_ALNUM = Regex("(?<![A-Za-z0-9@./=+-])([A-Z0-9]{3,4})-([A-Z0-9]{3,4})(?![A-Za-z0-9@-])")
    private val UNIT_TOKEN = Regex("(?i)^\\d+(?:st|nd|rd|th|am|pm|hrs?|mins?|secs?|days?|gb|mb|kb|kg|km|rs|x|k|l|cr|lac|lakh|g|fa)$|^(?:upi|neft|imps|rtgs|covid|cvv|ifsc|otp|pin|sms|ref|gst)\\d+$|^[x*]+\\d+$|^\\d+[x*]+$")
    private val YEAR = Regex("^(?:19|20)\\d{2}$")

    private fun findCandidates(text: String, masked: BooleanArray): List<Candidate> {
        val out = mutableListOf<Candidate>()
        val used = BooleanArray(text.length)
        fun free(r: IntRange) = r.none { masked[it] || used[it] }
        fun take(r: IntRange) = r.forEach { used[it] = true }

        for (m in PREFIXED.findAll(text)) {
            val prefix = m.groupValues[1]
            if (prefix.all { it == 'X' }) continue
            if (prefix in setOf("UPI", "REF", "TXN", "ORD", "ID", "NO", "AC", "SR")) continue
            val digits = m.groups[2]!!.range
            if (!free(digits)) continue
            out += Candidate(m.groupValues[2], m.range.first, m.range.last + 1, Kind.PREFIXED)
            take(m.range)
        }
        for (m in SPLIT_ALNUM.findAll(text)) {
            val joined = m.groupValues[1] + m.groupValues[2]
            if (joined.length !in 6..8 || joined.none { it.isLetter() } || joined.none { it.isDigit() }) continue
            if (!free(m.range)) continue
            out += Candidate(joined, m.range.first, m.range.last + 1, Kind.ALNUM)
            take(m.range)
        }
        for (m in SPLIT.findAll(text)) {
            val groups = listOfNotNull(m.groupValues[1], m.groupValues[3], m.groups[4]?.value)
            val sizes = groups.map { it.length }.toSet()
            val total = groups.sumOf { it.length }
            if (sizes.size != 1 || total !in 4..8) continue
            if (!free(m.range)) continue
            out += Candidate(groups.joinToString(""), m.range.first, m.range.last + 1, Kind.SPLIT)
            take(m.range)
        }
        for (m in SPACED.findAll(text)) {
            if (!free(m.range)) continue
            out += Candidate(m.value.replace(" ", ""), m.range.first, m.range.last + 1, Kind.SPACED)
            take(m.range)
        }
        for (m in DIGITS.findAll(text)) {
            if (!free(m.range)) continue
            val kind = when (m.value.length) { 6 -> Kind.DIGITS6; 7 -> Kind.DIGITS7; else -> Kind.DIGITS }
            out += Candidate(m.value, m.range.first, m.range.last + 1, kind)
            take(m.range)
        }
        for (m in ALNUM.findAll(text)) {
            val v = m.value
            if (!free(m.range) || UNIT_TOKEN.matches(v)) continue
            val letters = v.count { it.isLetter() }
            val digits = v.length - letters
            val allLower = v.none { it.isUpperCase() }
            if (allLower && (digits < 2 || letters < 2)) continue
            if (v.length < 5 && digits < 2) continue
            out += Candidate(v, m.range.first, m.range.last + 1, Kind.ALNUM)
            take(m.range)
        }
        return out
    }

    // ---------------------------------------------------------------- scoring

    private val KW = "(?:OTPs?|O\\.T\\.P\\.?|code|pin|passcode|pass code|password|pwd|ओटीपी|कोड|पासवर्ड|पिन|<#>)"
    private val CONNECT = "(?:is|are|=|:|-|–|है|hai|h|as follows|no\\.?|number)"

    private val BEFORE_DIRECT = Regex("(?i)(?<![A-Za-z])$KW\\s*[)\\]]?\\s*(?:$CONNECT\\s*){0,2}[:\\-–]?\\s*[\"'“(\\[]?\\s*$")
    private val BEFORE_IS = Regex("(?i)(?<![A-Za-z])(?:is|are|:|=|है|hai|-)\\s*[:\\-–]?\\s*[\"'“(\\[]?\\s*$")
    private val BEFORE_USE = Regex("(?i)(?<![A-Za-z])(?:use|enter|type|quote|provide|share|tell|dein|batayein|बताएं)\\s+(?:the\\s+)?(?:(?:otp|code|pin)\\s*)?[:\\-]?\\s*$")
    private val AFTER_DIRECT = Regex(
        "(?i)^\\s*[\"'”)\\]]?\\s*[:\\-–]?\\s*(?:is|as|are|will be|=|है|hai|आपका|aapka|apka|your)(?![A-Za-z])[^.\\n]{0,45}?" +
            "(?<![A-Za-z])(?:OTPs?|one[\\s-]?time|verification|verify|security|login|log[\\s-]?in|sign[\\s-]?in|auth[a-z]*|confirmation" +
            "|access|passcode|code|pin|password|ओटीपी|कोड|पासवर्ड|पिन)(?![A-Za-z])"
    )
    private val AFTER_TO = Regex(
        "(?i)^\\s*[\"'”)\\]]?\\s*(?:to|for|se)\\s+(?:verify|login|log in|sign in|complete|authenticate|authori[sz]e|confirm|reset|proceed" +
            "|validate|access|approve|continue|activate|register|start|receive|collect|accept)"
    )
    private const val REF_SUFFIX = "\\s*(?:no\\.?|num(?:ber)?|id|#|code|ref(?:erence)?)?\\.?\\s*"
    private val REF_IMMEDIATE = Regex(
        "(?i)$NL(?:(?:$REF_STRONG)$NR$REF_SUFFIX(?:is)?|(?:$REF_WEAK)$NR$REF_SUFFIX)\\s*[:#-]?\\s*$"
    )
    private val REF_IMMEDIATE_BARE = Regex("(?i)$NL(?:$REF_STRONG|$REF_WEAK)$NR$REF_SUFFIX\\s*[:#-]?\\s*$")
    private val OTP_FOR_IS = Regex(
        "(?i)$NL(?:OTPs?|one[\\s-]?time password|verification code)\\s+(?:for|to)$NR[^.]{0,90}?(?<![A-Za-z])(?:is|:)\\s*$"
    )
    private val BEFORE_ENTER_CODE = Regex("(?i)(?<![A-Za-z])(?:enter|use|type)\\s+(?:this|the|following)\\s+(?:code|otp|pin)[^.]{0,25}?[:\\-]\\s*$")
    private val KW_ANY = Regex("(?i)$NL$KW$NR")

    private fun score(text: String, c: Candidate, strong: List<IntRange>, weak: List<IntRange>): Double {
        var s = c.kind.base

        val dStrong = strong.minOfOrNull { distance(it, c) } ?: Int.MAX_VALUE
        val dWeak = weak.minOfOrNull { distance(it, c) } ?: Int.MAX_VALUE
        val sentenceStart = sentenceStart(text, c.start)
        val strongInSentence = strong.any { it.first in sentenceStart until c.start }
        if (dStrong <= KEYWORD_WINDOW) s += 1.0 * (1.0 - dStrong.toDouble() / KEYWORD_WINDOW)
        else if (dWeak <= 30) s += 0.4 * (1.0 - dWeak.toDouble() / 30)
        if (strongInSentence) s = maxOf(s, c.kind.base + 0.3)
        val hasNearStrong = dStrong <= 80 || strongInSentence

        val before = text.substring(maxOf(0, c.start - 50), c.start)
        val after = text.substring(c.end, minOf(text.length, c.end + 60))

        var cue = 0.0
        if (BEFORE_DIRECT.containsMatchIn(before)) cue = maxOf(cue, 1.5)
        if (AFTER_DIRECT.containsMatchIn(after)) cue = maxOf(cue, 1.5)
        if (BEFORE_IS.containsMatchIn(before) &&
            (strongInSentence || (dWeak <= 30 && weak.any { it.first in sentenceStart until c.start }))
        ) cue = maxOf(cue, 1.2)
        if (BEFORE_ENTER_CODE.containsMatchIn(before)) cue = maxOf(cue, 1.5)
        if (hasNearStrong && BEFORE_USE.containsMatchIn(before)) cue = maxOf(cue, 1.2)
        if (hasNearStrong && AFTER_TO.containsMatchIn(after)) cue = maxOf(cue, 1.1)
        if (c.kind == Kind.PREFIXED) cue = maxOf(cue, 1.2)
        if (BEFORE_USE_BARE.containsMatchIn(before) && AFTER_TO_VERIFY.containsMatchIn(after)) cue = maxOf(cue, 1.5)
        // "OTP for <purpose ... request/application> is X": the label names the purpose, not X.
        val otpForIs = OTP_FOR_IS.containsMatchIn(text.substring(sentenceStart, c.start))
        if (otpForIs) cue = maxOf(cue, 1.5)
        s += cue

        // A label such as "Ref", "Order", "Ticket" just before the token, and no OTP word after it.
        val near = text.substring(maxOf(0, c.start - 28), c.start)
        if ((if (otpForIs) REF_IMMEDIATE_BARE else REF_IMMEDIATE).containsMatchIn(near)) {
            s -= 2.5
        } else {
            val lastRef = REF_LABEL.findAll(near).lastOrNull()
            if (lastRef != null) {
                val lastKw = KW_ANY.findAll(near).lastOrNull()
                if (cue == 0.0 && (lastKw == null || lastKw.range.first < lastRef.range.first)) s -= 0.8
            }
        }

        if (c.kind != Kind.ALNUM && c.code.length == 4 && YEAR.matches(c.code)) {
            val around = text.substring(maxOf(0, c.start - 20), minOf(text.length, c.end + 20))
            if (Regex("(?i)$MONTH|year|varsh|since|FY|AY|A\\.Y").containsMatchIn(around)) s -= 1.5
        }
        if (c.kind == Kind.ALNUM && dStrong > 40 && cue < 1.5) s -= 1.0
        if (c.kind == Kind.SPACED && cue < 1.5) s -= 1.5
        if (c.code.toSet().size == 1 && c.code.length >= 6) s -= 0.5 // 000000 / 999999 placeholders

        return s
    }

    private fun distance(r: IntRange, c: Candidate): Int = when {
        r.last < c.start -> c.start - r.last - 1
        r.first >= c.end -> r.first - c.end
        else -> 0
    }

    private val ABBREVIATIONS = setOf("rs", "no", "a/c", "ac", "mr", "ms", "mrs", "dr", "st", "ltd", "pvt", "inc", "co", "vs", "nos", "ref", "amt", "bal", "avl", "approx", "e.g", "i.e")

    /** Start of the sentence containing [pos]; "Rs." / "No." / "A/c." do not end a sentence. */
    private fun sentenceStart(text: String, pos: Int): Int {
        var i = pos - 1
        while (i > 0) {
            val ch = text[i]
            if ((ch == '.' || ch == '!' || ch == '?' || ch == '।') && (i + 1 >= text.length || text[i + 1] == ' ')) {
                if (ch != '.') return i + 1
                var j = i - 1
                while (j >= 0 && text[j] != ' ') j--
                val word = text.substring(j + 1, i).lowercase()
                if (word !in ABBREVIATIONS && !(word.length == 1 && word[0].isLetter())) return i + 1
            }
            i--
        }
        return 0
    }

    // ---------------------------------------------------------------- purpose

    private val BOILERPLATE_SENTENCE = Regex(
        "(?i)[^.!]*(?:never|do not|don't|dont|not to|do NOT|kabhi|kisi|किसी|न करें|bank (?:will )?never|never asks|beware|fraud|report)[^.!]*[.!]?"
    )

    private fun stripBoilerplate(text: String): String = text.replace(BOILERPLATE_SENTENCE, " ")

    private val P_RESET = Regex("(?i)$NL(?:reset|forgot|forgotten|recover|change (?:your |of )?(?:login )?(?:password|pin|mpin)|(?:password|pin|mpin) (?:change|reset)|set (?:your )?(?:new )?(?:upi )?(?:pin|mpin|password)|generat(?:e|ing)(?![A-Za-z])[^.]{0,40}?(?<![A-Za-z])(?:pin|mpin|ipin|password))")
    private val P_DELIVERY = Regex("(?i)$NL(?:deliver(?:y|ed|ing)?|parcel|package|courier|shipment|pick-?up|hand ?over|delivery (?:agent|executive|partner|boy)|rider|wish ?master|ekart|डिलीवरी)$NR")
    private val P_TXN = Regex(
        "(?i)$NL(?:txn|transaction|payment|pay(?:ing)?|purchase|debit(?:ed)?|spent|spend|e-?mandate|mandate|auto-?pay|autodebit|transfer|beneficiary|payee|withdraw(?:al)?|charge|recharge|ecom|e-?commerce|merchant|lenden|भुगतान|लेनदेन)$NR" +
            "|$NL(?:for|of|worth)\\s+$CUR\\s*\\d|$CUR\\s*\\d[\\d,]*(?:\\.\\d+)?\\s+(?:at|to|on|towards)$NR"
    )
    private val P_SIGNUP = Regex("(?i)$NL(?:regist(?:er|ering|ered|ration)|sign[\\s-]?up|create (?:an |your )?(?:new )?account|new account|account creation|onboard(?:ing)?|open(?:ing)? (?:an |your )?account|activat(?:e|ion)|verify (?:your )?(?:mobile|phone|number|email|e-mail)|enrol(?:l)?(?:ment)?)$NR")
    private val P_LOGIN = Regex("(?i)$NL(?:log[\\s-]?in|logging in|sign[\\s-]?in|signing in|log[\\s-]?on|logon|net ?banking|internet banking|access (?:your|to)|login karne)$NR")
    private val P_VERIFY = Regex("(?i)$NL(?:verif\\w*|kyc|e-?kyc|authenticat\\w*|aadhaar|aadhar|confirm\\w*|validat\\w*|update|link\\w*|consent|e-?sign|सत्यापन)$NR")

    internal fun purposeOf(content: String): OtpPurpose = when {
        P_RESET.containsMatchIn(content) -> OtpPurpose.PASSWORD_RESET
        P_DELIVERY.containsMatchIn(content) -> OtpPurpose.DELIVERY
        P_TXN.containsMatchIn(content) -> OtpPurpose.TRANSACTION
        P_SIGNUP.containsMatchIn(content) -> OtpPurpose.SIGN_UP
        P_LOGIN.containsMatchIn(content) -> OtpPurpose.LOGIN
        P_VERIFY.containsMatchIn(content) -> OtpPurpose.VERIFICATION
        else -> OtpPurpose.UNKNOWN
    }

    // ---------------------------------------------------------------- validity

    private const val UNIT = "(min(?:ute)?s?|mins?|m|sec(?:ond)?s?|secs?|s|hrs?|hours?|h|days?|मिनट|मिनिट|सेकंड|घंटे|घंटा)"
    private val VALIDITY = listOf(
        Regex("(?i)$NL(?:valid|validity|expires?|expiring|expiry|expire|use it|use)\\s*(?:is|for|in|within|till|upto|up to|of|only for|:)?\\s*(?:the\\s+)?(?:next\\s+)?(\\d{1,4})\\s*$UNIT(?![A-Za-z])"),
        Regex("(?i)$NL(?:within|in the next|next)\\s+(\\d{1,4})\\s*$UNIT(?![A-Za-z])"),
        Regex("(?i)(?<!\\d)(\\d{1,4})\\s*$UNIT\\s*(?:tak|ke liye|ke andar|के लिए|तक|में)?\\s*(?:hi\\s*)?(?:valid|vaild|मान्य|वैध)"),
    )

    internal fun validityOf(text: String): Int? {
        for (re in VALIDITY) {
            val m = re.find(text) ?: continue
            val n = m.groupValues[1].toIntOrNull() ?: continue
            val u = m.groupValues[2].lowercase()
            val minutes = when {
                u.startsWith("s") || u.startsWith("से") -> ceil(n / 60.0).toInt()
                u.startsWith("h") || u.startsWith("घं") -> n * 60
                u.startsWith("d") -> n * 1440
                else -> n
            }
            if (minutes in 1..7 * 1440) return minutes
        }
        return null
    }

    // ---------------------------------------------------------------- amount & merchant

    private val AMOUNT = Regex("(?i)(?<![A-Za-z])($CUR)\\s*:?\\s*(\\d[\\d,]*(?:\\.\\d{1,2})?)")

    internal fun amountOf(text: String): Pair<Double?, String?> {
        val m = AMOUNT.find(text) ?: return null to null
        val value = m.groupValues[2].replace(",", "").toDoubleOrNull() ?: return null to null
        val cur = when (m.groupValues[1].lowercase().trimEnd('.')) {
            "rs", "inr", "₹" -> "INR"
            "usd", "us$", "$" -> "USD"
            "eur", "€" -> "EUR"
            "£", "gbp" -> "GBP"
            else -> m.groupValues[1].uppercase()
        }
        return value to cur
    }

    private val MERCHANT = Regex(
        "(?i)(?<![A-Za-z])(?:at|to|towards|on|merchant(?:\\s+name)?\\s*:?|payee\\s*:?|paying)\\s+" +
            "([A-Za-z0-9][A-Za-z0-9&'*_@./ -]{1,40}?)" +
            "(?=\\s+(?:on|using|via|with|is|for|from|through|thru|vide|dated|date|at|valid|by|of|and|ref|txn|has|was|will|w\\.e\\.f|-)(?![A-Za-z])|\\s*[,;:(]|\\.(?:\\s|$)|\\s*$|\\s+$CUR)"
    )
    private val MERCHANT_STOP = Regex(
        "(?i)^(?:you|your|ur|anyone|any one|anybody|us|the bank|bank|be|complete|proceed|confirm|verify|authori[sz]e|authenticate|login|log in" +
            "|reset|change|approve|continue|access|validate|sign|register|card|a/c|account|ac|credit card|debit card|mobile|registered|this|it|share|other" +
            "|rs|inr|₹|\\d.*|x+\\d*|\\*+\\d*|[a-z]+ card|ending.*|[a-z]+ bank.*|hdfc.*|icici.*|sbi.*|axis.*|kotak.*|date|the|a|an|time|\\w+ (?:debit|credit) card.*|netbanking|upi)$"
    )

    internal fun merchantOf(text: String): String? {
        val amt = AMOUNT.find(text)
        val matches = MERCHANT.findAll(text).toList()
        val ordered = if (amt == null) matches else matches.sortedBy { if (it.range.first >= amt.range.first) it.range.first - amt.range.first else 1000 + amt.range.first - it.range.first }
        for (m in ordered) {
            val raw = m.groupValues[1].trim().trimEnd('.', '-', ' ')
            if (raw.length < 2 || MERCHANT_STOP.matches(raw)) continue
            if (raw.split(' ').size > 6) continue
            return raw
        }
        return null
    }

    // ---------------------------------------------------------------- issuer

    private val ISSUER_PATTERNS = listOf(
        Regex("(?i)(?:is|as)\\s+(?:your|ur|the)\\s+([A-Z][\\w&.'-]*(?:\\s+[A-Z][\\w&.'-]*){0,2})\\s+(?:OTP|one[\\s-]?time|verification|security|login|sign[\\s-]?in|confirmation|code|account|app)"),
        Regex("(?:^|[.!]\\s+|-\\s*)(?:Team\\s+)?([A-Z][\\w&.'-]*(?:\\s+[A-Z][\\w&.'-]*){0,2})\\s*$"),
        Regex("(?:Your|your|Dear)\\s+([A-Z][\\w&.'-]*(?:\\s+[A-Z][\\w&.'-]*){0,2})\\s+(?:OTP|code|verification|login|customer|user|account)"),
    )

    private val NOT_ISSUER = Regex("(?i)^(?:your|the|dear|customer|user|otp|code|do|never|please|valid|use|thanks|thank you|regards|team|sms|one|login|verification|security|it|this|not|if|we|share)$")

    private fun issuerOf(text: String, sender: String, source: OtpSource, merchant: String?): String? {
        OtpIssuers.fromHeader(sender)?.let { return it }

        val merchantRange = merchant?.let { m -> text.indexOf(m).takeIf { it >= 0 }?.let { it until it + m.length } }
        val mentions = OtpIssuers.mentions(text).filter { (pos, _) -> merchantRange == null || pos !in merchantRange }
        if (mentions.isNotEmpty()) {
            // Prefer a bank over a store name when both are named (card OTP for a store purchase).
            val bank = mentions.firstOrNull { (_, n) -> n.contains("Bank") || n == "SBI" || n == "SBI Card" || n == "Citibank" || n == "HSBC" || n == "American Express" }
            return (if (merchant != null && bank != null) bank else mentions.first()).second
        }

        if (source is OtpSource.AppNotification) OtpIssuers.fromPackage(source.packageName)?.let { return it }
        OtpIssuers.fromPackage(sender)?.let { return it }

        for (re in ISSUER_PATTERNS) {
            val m = re.find(text) ?: continue
            val raw = m.groupValues[1].trim()
            if (NOT_ISSUER.matches(raw) || raw.any { it.isDigit() }) continue
            return OtpIssuers.normalizeName(raw)
        }

        val header = OtpIssuers.headerCode(sender)
        if (header != null && source is OtpSource.Sms) return header
        val display = sender.trim()
        if (source is OtpSource.AppNotification && display.isNotEmpty() && display.count { it.isDigit() } < 5 && '@' !in display) return display
        return null
    }
}
