package online.velozen.spendvault.privacy

/** Hands out `TYPE`, `TYPE_2`, `TYPE_3`… ids; shared across segments of one payload so ids stay unique. */
internal class TokenCounter {
    private val counts = HashMap<TokenType, Int>()
    fun next(type: TokenType): String {
        val n = (counts[type] ?: 0) + 1
        counts[type] = n
        return if (n == 1) type.tag else "${type.tag}_$n"
    }
}

/**
 * The detection + replacement engine behind [OutboundSanitizer]. Pure Kotlin, no Android.
 *
 * Rules run in priority order; a span that overlaps an already accepted span is dropped, so an
 * earlier, more specific rule wins (an email is never half-eaten by the URL rule, a balance is
 * never re-typed as an amount). Context rules (names, merchants) are truncated at the first
 * accepted span or stop word instead of being dropped. A final catch-all masks any remaining
 * run of 4+ digits, which is what makes the "no digit run >= 4 survives" guarantee hold.
 */
internal object MaskEngine {

    enum class Mode {
        /** PRIV-2 for SMS: every variable span becomes a typed token. */
        FULL,

        /**
         * For app-derived data (merchant lists, totals, sender IDs) and instruction text: mask
         * identifiers only. Amounts, balances, dates and merchant names are what the AI is asked
         * about, so they are detected (to protect them from the digit catch-all) but kept.
         */
        IDENTIFIERS,
    }

    class Result(val text: String, val tokens: List<MaskToken>, val values: Map<String, String>)

    private class Span(val start: Int, val end: Int, val type: TokenType, val keep: Boolean)

    private enum class Kind { PLAIN, CONTEXT_NAME, CONTEXT_MERCHANT, CONTEXT_PARTY }

    private class Rule(
        val type: TokenType,
        val regex: Regex,
        val group: Int = 0,
        val kind: Kind = Kind.PLAIN,
    )

    // ── Vocabulary ──────────────────────────────────────────────────────────────────────────

    private const val CUR = """(?:INR|Rs\.?|₹|USD|US\$|\$|AED|EUR|GBP|SGD)"""
    private const val NUMBER = """\d[\d,]*(?:\.\d{1,2})?"""
    private const val MONTH = """(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Sept|Oct|Nov|Dec)[a-z]*"""
    private const val WORD = """[A-Za-z0-9&][A-Za-z0-9&'._*\-]*"""

    /** Words that end (or invalidate) a captured name / merchant. Compared lower-case, punctuation stripped. */
    private val STOP_WORDS = setOf(
        "on", "at", "via", "using", "ref", "refno", "reference", "avl", "avbl", "available", "bal", "balance",
        "for", "is", "has", "have", "was", "with", "a/c", "ac", "acct", "account", "upi", "imps", "neft", "rtgs",
        "dt", "date", "not", "if", "call", "sms", "info", "the", "your", "you", "and", "in", "of", "from", "to",
        "by", "card", "bank", "credited", "debited", "rs", "inr", "txn", "transaction", "utr", "rrn", "towards",
        "customer", "user", "cardholder", "member", "sir", "madam", "valued", "dear", "team", "a", "an", "it",
        "vpa", "id", "no", "number", "ending", "your's", "yours", "kindly", "please", "pls", "thank", "thanks",
        "will", "be", "been", "are", "this", "that", "total", "amount", "amt", "limit", "lmt", "mob", "mobile",
        "chq", "cheque", "atm", "pos", "net", "banking", "netbanking", "self", "wallet", "app", "now", "today",
        "successful", "successfully", "done", "received", "sent", "paid", "spent", "transferred", "-", "&",
        "clear", "clr", "here", "click", "visit", "report", "block", "dispute", "helpline", "toll", "free", "msg",
        "tid", "order", "emi", "due", "min", "statement", "stmt",
    )

    /** Uppercase words that make a captured party a business rather than a person. */
    private val MERCHANT_HINTS = setOf(
        "LTD", "LIMITED", "PVT", "PRIVATE", "STORE", "STORES", "MART", "ENTERPRISES", "ENTERPRISE", "TRADERS",
        "SERVICES", "SERVICE", "RESTAURANT", "CAFE", "PETROL", "PUMP", "FUELS", "HOSPITAL", "PHARMACY", "MEDICAL",
        "MEDICOS", "INDIA", "TECHNOLOGIES", "TECH", "SOLUTIONS", "COM", "IN", "RETAIL", "FOODS", "FOOD", "HOTEL",
        "SUPERMARKET", "BAZAAR", "BAZAR", "MARKET", "AGENCY", "AGENCIES", "CORPORATION", "CORP", "INDUSTRIES",
        "TRAVELS", "TRAVEL", "MOTORS", "ELECTRONICS", "FASHION", "PAYMENTS", "BILLDESK", "RAZORPAY", "PAYU",
        "SWIGGY", "ZOMATO", "AMAZON", "FLIPKART", "NETFLIX", "UBER", "OLA", "MYNTRA", "BIGBASKET", "BLINKIT",
        "ZEPTO", "AIRTEL", "JIO", "VODAFONE", "BSNL", "IRCTC", "MAKEMYTRIP", "PAYTM", "PHONEPE", "GPAY", "GOOGLE",
        "APPLE", "SPOTIFY", "HOTSTAR", "DMART", "RELIANCE", "TATA", "STARBUCKS", "DOMINOS", "MCDONALDS", "KFC",
        "DECATHLON", "NYKAA", "AJIO", "MEESHO", "BOOKMYSHOW", "RAPIDO", "DUNZO", "LENSKART", "CROMA", "HPCL",
        "BPCL", "IOCL", "SHELL", "LIC", "ACT", "TATAPLAY", "YOUTUBE", "MICROSOFT", "ADOBE",
    )

    // ── Rules, in priority order ───────────────────────────────────────────────────────────

    private val identifierRules: List<Rule> = listOf(
        // Contact info first so the URL rule never claims the domain half of an address.
        Rule(TokenType.EMAIL, Regex("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9\-]+(?:\.[A-Za-z0-9\-]+)*\.[A-Za-z]{2,}""")),
        Rule(TokenType.UPI, Regex("""[A-Za-z0-9._\-]{2,}@[A-Za-z][A-Za-z0-9]+""")),
        Rule(
            TokenType.URL,
            Regex(
                """(?i:https?://|www\.)\S+|\b[a-z0-9\-]+(?:\.[a-z0-9\-]+)*\.(?:com|in|io|ly|net|org|app|bank)\b(?:/\S*)?""",
            ),
        ),
        Rule(
            TokenType.OTP,
            Regex("""(?i)\b(?:otp|one[- ]time password|verification code|security code|passcode)\b\D{0,25}?(?<![\d.,])(\d{4,8})(?!\d)"""),
            group = 1,
        ),
        Rule(
            TokenType.OTP,
            Regex("""(?i)(?<!\d)(\d{4,8})(?!\d)\s+is\s+(?:your|the)\s+(?:otp|one[- ]time|verification|security)"""),
            group = 1,
        ),
        // Balance before amount: "Avl Bal Rs 1,234.00" is a balance, not the txn amount.
        Rule(
            TokenType.BAL,
            Regex(
                """(?i)\b(?:avl\.?\s*bal(?:ance)?|avbl\.?\s*bal(?:ance)?|available\s+bal(?:ance)?|a/c\s+bal(?:ance)?|""" +
                    """clr\.?\s*bal(?:ance)?|closing\s+bal(?:ance)?|bal(?:ance)?|avl\.?\s*lmt|avl\.?\s*limit|""" +
                    """available\s+(?:credit\s+)?limit)\b[\s:.\-]*(?:is\s*)?[\s:]*(?:$CUR\s*)?(-?$NUMBER)""",
            ),
            group = 1,
        ),
        Rule(TokenType.AMOUNT, Regex("""(?i)$CUR\s?($NUMBER)"""), group = 1),
        Rule(TokenType.AMOUNT, Regex("""(?i)(?<![\d.,])($NUMBER)\s?(?:INR|Rs)\b"""), group = 1),
        Rule(
            TokenType.AMOUNT,
            Regex("""(?i)\b(?:debited|credited|spent|paid|received|withdrawn|transferred|deposited|refunded)\s+(?:with|by|for|of)?\s*($NUMBER)"""),
            group = 1,
        ),
        Rule(TokenType.AMOUNT, Regex("""(?i)\bamount\s*(?:of|:)?\s*($NUMBER)"""), group = 1),
        // Full card numbers, then masked tails, then "A/c no 1234".
        Rule(TokenType.ACCT, Regex("""(?<!\d)\d{4}[ \-]\d{4}[ \-]\d{4}[ \-]\d{1,4}(?!\d)""")),
        Rule(TokenType.ACCT, Regex("""(?i)(?<![A-Za-z0-9])\d*[x*]+[x*\-\d]*\d{2,}(?![A-Za-z0-9])""")),
        Rule(
            TokenType.ACCT,
            Regex("""(?i)\b(?:a/c|acct|account|ac|card)\.?\s*(?:no\.?|number)?\s*(?:ending(?:\s+(?:with|in))?)?\s*[:#.\-]?\s*(\d{3,})"""),
            group = 1,
        ),
        Rule(TokenType.ACCT, Regex("""(?i)\bending\s*(?:with|in)?\s*(\d{3,})"""), group = 1),
        // "A/c ...4763" and the card tail in "SMS BLOCK 998 to ...".
        Rule(TokenType.ACCT, Regex("""(?<![.\d])\.{2,}\s?\d{3,6}(?!\d)""")),
        Rule(TokenType.ACCT, Regex("""(?i)\bBLOCK\s+(\d{3,6})(?!\d)"""), group = 1),
        Rule(
            TokenType.REF,
            Regex(
                """(?i)\b(?:ref(?:erence)?|utr|rrn|txn|transaction|trxn|txnid|tid|order)\.?\s*(?:no|number|id|#)?\.?\s*[:#.\-]?\s*""" +
                    """([A-Za-z0-9]*\d[A-Za-z0-9]{3,})""",
            ),
            group = 1,
        ),
        Rule(TokenType.REF, Regex("""(?i)\b(?:upi|imps|neft|rtgs)[:/\s\-]*([A-Za-z0-9]*\d{6,}[A-Za-z0-9]*)"""), group = 1),
        Rule(TokenType.DATE, Regex("""(?<!\d)\d{4}-\d{2}-\d{2}(?!\d)""")),
        Rule(TokenType.DATE, Regex("""(?<!\d)\d{1,2}[\-/.]\d{1,2}[\-/.]\d{2,4}(?!\d)""")),
        Rule(TokenType.DATE, Regex("""(?i)(?<!\d)\d{1,2}(?:st|nd|rd|th)?[\-\s]?$MONTH(?:[\-\s,']*\d{2,4})?\b""")),
        Rule(TokenType.DATE, Regex("""(?i)\b$MONTH\s+\d{1,2},?\s+\d{4}\b""")),
        Rule(TokenType.TIME, Regex("""(?i)(?<!\d)\d{1,2}:\d{2}(?::\d{2})?(?:\s?[AP]M)?(?![\d])""")),
        Rule(TokenType.PHONE, Regex("""(?<![\dA-Za-z])(?:\+91[\s\-]?|0)?[6-9]\d{9}(?!\d)""")),
        Rule(TokenType.PHONE, Regex("""(?<![\dA-Za-z])(?:\+91[\s\-]?)?[6-9]\d{4}[\s\-]\d{5}(?!\d)""")),
        Rule(TokenType.PHONE, Regex("""(?<!\d)18[06]0[\s\-]?\d{3,4}[\s\-]?\d{3,4}(?!\d)""")),
        Rule(TokenType.PHONE, Regex("""(?<!\d)0\d{2,4}[\s\-]\d{6,8}(?!\d)""")),
        Rule(
            TokenType.PHONE,
            Regex("""(?i)\b(?:call|sms|whatsapp|contact|dial|helpline|missed call)\b\D{0,15}?(\d[\d\s\-]{3,}\d)"""),
            group = 1,
        ),
        Rule(
            TokenType.ADDRESS,
            Regex("""(?i)\b(?:flat|house|h\.?\s?no|plot|door\s?no|shop\s?no)\.?\s*(?:no\.?)?\s*[\w/\-]+(?:[ ,]+[A-Za-z0-9/\-]+){0,6}"""),
        ),
        Rule(TokenType.ADDRESS, Regex("""(?i)\b(?:pin\s?code|pin)\s*[:\-]?\s*(\d{6})\b"""), group = 1),
    )

    private val contextRules: List<Rule> = listOf(
        Rule(
            TokenType.NAME,
            Regex("""(?i:\b(?:dear|hi|hello)\b(?:\s+(?:mr|mrs|ms|dr|shri|smt)\b\.?)?)\s+($WORD(?:\s+$WORD){0,2})"""),
            group = 1,
            kind = Kind.CONTEXT_NAME,
        ),
        Rule(
            TokenType.NAME,
            Regex("""(?i:\b(?:mr|mrs|ms|dr|shri|smt)\b\.?)\s+($WORD(?:\s+$WORD){0,2})"""),
            group = 1,
            kind = Kind.CONTEXT_NAME,
        ),
        // "...; PRIYA PATEL credited."
        Rule(
            TokenType.NAME,
            Regex("""[;:]\s*([A-Z][A-Za-z.]+(?:\s+[A-Z][A-Za-z.]+){0,2})\s+(?=credited\b)"""),
            group = 1,
            kind = Kind.CONTEXT_PARTY,
        ),
        // HDFC style "NEFT Cr-HDFC0001234-KAVYA NAIR".
        Rule(
            TokenType.NAME,
            Regex("""(?i:\b(?:NEFT|IMPS|RTGS)\s*(?:Cr|Dr)?)-[A-Za-z0-9{}_]+-([A-Za-z][A-Za-z .&'\-]{1,40})"""),
            group = 1,
            kind = Kind.CONTEXT_PARTY,
        ),
        // ICICI / Kotak style "UPI/P2A/412345678901/RAHUL SHARMA".
        Rule(
            TokenType.NAME,
            Regex("""(?i:\b(?:UPI|IMPS|NEFT|RTGS))/(?:[A-Za-z0-9{}_]+/){0,3}([A-Za-z][A-Za-z .&'\-]{1,40})"""),
            group = 1,
            kind = Kind.CONTEXT_PARTY,
        ),
        // "RAHUL SHARMA has sent you Rs 500".
        Rule(
            TokenType.NAME,
            Regex("""\b([A-Z][A-Za-z.]+(?:\s+[A-Z][A-Za-z.]+){0,2})\s+(?=(?:has|have)\s+(?:sent|paid|transferred|requested|credited))"""),
            group = 1,
            kind = Kind.CONTEXT_PARTY,
        ),
        Rule(
            TokenType.NAME,
            Regex(
                """(?i:\b(?:paid\s+to|sent\s+to|received\s+from|trf\s+to|transfer(?:red)?\s+to|credited\s+by|debited\s+for|""" +
                    """from|to|by|towards|for|beneficiary|payee|remitter)\b)\s*:?\s*(?i:VPA\s+)?($WORD(?:\s+$WORD){0,4})""",
            ),
            group = 1,
            kind = Kind.CONTEXT_PARTY,
        ),
        Rule(
            TokenType.MERCHANT,
            Regex("""(?i:\b(?:at|on|@|in|via|info)\b)\s*[:\-]?\s*($WORD(?:\s+$WORD){0,4})"""),
            group = 1,
            kind = Kind.CONTEXT_MERCHANT,
        ),
    )

    private val catchAll = Rule(TokenType.NUM, Regex("""[A-Za-z0-9]*\d{4,}[A-Za-z0-9]*"""))

    /** Types kept literal in [Mode.IDENTIFIERS]; detected only so the catch-all leaves them alone. */
    private val keptInIdentifierMode = setOf(TokenType.AMOUNT, TokenType.BAL, TokenType.DATE, TokenType.TIME)

    // ── Engine ──────────────────────────────────────────────────────────────────────────────

    fun mask(
        text: String,
        mode: Mode,
        knownNames: Collection<String> = emptyList(),
        counter: TokenCounter = TokenCounter(),
    ): Result {
        val spans = detect(text, mode, knownNames)
        val out = StringBuilder(text.length)
        val tokens = mutableListOf<MaskToken>()
        val values = LinkedHashMap<String, String>()
        var cursor = 0
        for (span in spans) {
            if (span.keep) continue
            out.append(text, cursor, span.start)
            val id = counter.next(span.type)
            val maskedStart = out.length
            out.append('{').append(id).append('}')
            tokens += MaskToken(id, span.type, span.start, span.end, maskedStart, out.length)
            values[id] = text.substring(span.start, span.end)
            cursor = span.end
        }
        out.append(text, cursor, text.length)
        return Result(out.toString(), tokens, values)
    }

    private fun detect(text: String, mode: Mode, knownNames: Collection<String>): List<Span> {
        val accepted = mutableListOf<Span>()

        fun overlaps(s: Int, e: Int) = accepted.any { s < it.end && it.start < e }
        fun insideAccepted(i: Int) = accepted.any { i >= it.start && i < it.end }

        fun runPlain(rule: Rule) {
            for (m in rule.regex.findAll(text)) {
                val g = m.groups[rule.group] ?: continue
                val s = g.range.first
                val e = g.range.last + 1
                if (e <= s || overlaps(s, e)) continue
                val keep = mode == Mode.IDENTIFIERS && rule.type in keptInIdentifierMode
                accepted += Span(s, e, rule.type, keep)
            }
        }

        knownNamesRule(knownNames)?.let(::runPlain)
        identifierRules.forEach(::runPlain)
        if (mode == Mode.FULL) {
            for (rule in contextRules) {
                // Not findAll: a match is often trimmed or rejected ("on {DATE} at AMAZON" stops
                // at the date), and its unused tail may hold the next cue ("at AMAZON"). Resume
                // right after a rejected match's start so that cue still gets its turn.
                var from = 0
                while (from < text.length) {
                    val m = rule.regex.find(text, from) ?: break
                    from = m.range.first + 1
                    val g = m.groups[rule.group] ?: continue
                    val s = g.range.first
                    if (insideAccepted(s)) continue
                    val e = trimContext(text, s, g.range.last + 1, accepted) ?: continue
                    if (overlaps(s, e)) continue
                    val type = classify(text.substring(s, e), rule.kind) ?: continue
                    accepted += Span(s, e, type, keep = false)
                    from = maxOf(from, e)
                }
            }
        }
        // Catch-all runs on the gaps between accepted spans, so a digit run that only partly
        // overlaps an earlier span is still masked.
        val gaps = mutableListOf<IntRange>()
        var from = 0
        for (span in accepted.sortedBy { it.start }) {
            if (span.start > from) gaps += from until span.start
            from = maxOf(from, span.end)
        }
        if (from < text.length) gaps += from until text.length
        for (gap in gaps) {
            val piece = text.substring(gap.first, gap.last + 1)
            for (m in catchAll.regex.findAll(piece)) {
                accepted += Span(gap.first + m.range.first, gap.first + m.range.last + 1, TokenType.NUM, keep = false)
            }
        }
        return accepted.sortedBy { it.start }
    }

    /**
     * Shrink a captured party to its real extent: stop before the first accepted span, the first
     * stop word, or after a word that ends a clause (`,` `.` `;`). Returns the new end, or null if
     * nothing usable is left (e.g. "to your a/c" -> "your" is a stop word).
     */
    private fun trimContext(text: String, start: Int, end0: Int, accepted: List<Span>): Int? {
        var end = end0
        accepted.filter { it.start in (start + 1) until end }.minOfOrNull { it.start }?.let { end = it }

        var i = start
        var lastGood = -1
        while (i < end) {
            while (i < end && text[i].isWhitespace()) i++
            if (i >= end) break
            var j = i
            while (j < end && !text[j].isWhitespace()) j++
            val raw = text.substring(i, j)
            val core = raw.trimEnd('.', ',', ';', ':', ')', '!', '?', '\'', '"')
            if (core.isEmpty() || core.contains('{') || core.lowercase().trim('(', '\'') in STOP_WORDS) break
            if (core.all { it.isDigit() || it == ',' || it == '.' }) break
            lastGood = i + core.length
            if (core.length != raw.length && raw.last() in ".,;:!?") break
            i = j
        }
        return lastGood.takeIf { it > start }
    }

    private fun classify(party: String, kind: Kind): TokenType? {
        val words = party.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return null
        // A lower-case start is running prose ("to unsubscribe"), not a party.
        if (words.first().first().isLowerCase()) return null
        if (kind == Kind.CONTEXT_NAME) return TokenType.NAME
        val upperWords = words.map { it.uppercase().trim('.', ',', '*') }
        val looksBusiness = upperWords.any { it in MERCHANT_HINTS } ||
            party.any { it.isDigit() || it == '*' || it == '_' || it == '&' } ||
            words.size > 3
        return when {
            looksBusiness -> TokenType.MERCHANT
            kind == Kind.CONTEXT_MERCHANT -> TokenType.MERCHANT
            else -> TokenType.NAME
        }
    }

    private fun knownNamesRule(names: Collection<String>): Rule? {
        val variants = names.asSequence()
            .map { it.trim() }
            .filter { it.length >= 3 }
            .flatMap { full -> sequenceOf(full) + full.split(Regex("\\s+")).filter { it.length >= 4 } }
            .map { it.lowercase() }
            .distinct()
            .sortedByDescending { it.length }
            .toList()
        if (variants.isEmpty()) return null
        val alt = variants.joinToString("|") { Regex.escape(it).replace(" ", "\\E\\s+\\Q") }
        return Rule(TokenType.NAME, Regex("""(?i)(?<![A-Za-z])(?:$alt)(?![A-Za-z])"""))
    }
}
