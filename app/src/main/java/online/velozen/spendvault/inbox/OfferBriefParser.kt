package online.velozen.spendvault.inbox

import java.math.BigDecimal
import java.time.LocalDate

enum class OfferKind { DISCOUNT, CASHBACK, BUY_GET, FREEBIE, LOAN, CREDIT_CARD, COUPON, OTHER }

/** What one promotional SMS offers, in the few words an Offers card has room for. */
data class OfferBrief(
    val kind: OfferKind,
    /** "Flat 50% off · up to ₹100"; never the whole message. */
    val headline: String,
    /** "On orders above ₹999"; null when the text adds nothing useful. */
    val detail: String? = null,
    val percent: Int? = null,
    /** Money off / cashback, or the amount on offer for [OfferKind.LOAN]. */
    val amountMinor: Long? = null,
    /** Most the percentage can be worth ("up to ₹100"). */
    val capMinor: Long? = null,
    val minOrderMinor: Long? = null,
    val code: String? = null,
    val expiresOn: LocalDate? = null,
)

/**
 * Turns a promotional SMS into an [OfferBrief]. Pure Kotlin, on-device, no network.
 *
 * It only repeats what the text says: a number counts as a discount only next to "off",
 * "discount", "save" or "cashback", and a word as a coupon only next to "code" or "coupon".
 * Anything else falls back to the first useful sentence, so a wrong claim is never made up.
 *
 * Every regex has bounded quantifiers and the input is capped: a hostile message stays cheap.
 */
object OfferBriefParser {

    /** [receivedOn] anchors "tonight" and dates without a year. */
    fun parse(body: String, receivedOn: LocalDate): OfferBrief {
        val lines = clean(body)
        val text = lines.replace('\n', ' ')
        val expiresOn = OfferExpiry.find(text, receivedOn)
        lending(text)?.let { return it.copy(expiresOn = expiresOn) }
        val code = couponCode(text)
        val brief = discount(text) ?: freebie(text) ?: plain(lines, code)
        return brief.copy(code = code, expiresOn = expiresOn)
    }

    // ---- Clean-up ----

    /** Drops links and writes every amount as "₹1,999", so the patterns below see one form. */
    private fun clean(body: String): String {
        var t = body
        if (t.length > MAX_LENGTH) {
            // Cut between words: half a coupon code would be a wrong one.
            t = t.take(MAX_LENGTH)
            t = t.take(t.lastIndexOfAny(charArrayOf(' ', '\n')).coerceAtLeast(0))
        }
        t = link.replace(t) { m -> m.value.last().takeIf { it in ".!?," }?.toString() ?: " " }
        t = blanks.replace(t, " ")
        t = lineBreaks.replace(t, "\n")
        t = money.replace(t) { m ->
            val unit = (m.groupValues[3] + m.groupValues[4]).lowercase()
            val factor = when {
                unit.startsWith("c") -> 1_00_00_000L
                unit.startsWith("l") -> 1_00_000L
                unit.startsWith("k") -> 1_000L
                else -> 1L
            }
            rupees(minor(m.groupValues[1] + m.groupValues[2]) * factor)
        }
        t = bareMoney.replace(t) { m -> rupees(minor(m.groupValues[1])) }
        return spaceBeforeMark.replace(t, "$1").trim()
    }

    private fun minor(number: String): Long = BigDecimal(number.replace(",", "")).movePointRight(2).toLong()

    /** 50000000 → "₹5,00,000" (Indian grouping, paise only when there are any). */
    internal fun rupees(minor: Long): String {
        val whole = (minor / 100).toString()
        val head = whole.dropLast(3)
        val grouped = if (head.isEmpty()) whole else {
            head.reversed().chunked(2).joinToString(",").reversed() + "," + whole.takeLast(3)
        }
        val paise = minor % 100
        return "₹" + grouped + if (paise > 0) "." + paise.toString().padStart(2, '0') else ""
    }

    // ---- Discounts ----

    private class Claim(
        val start: Int,
        val end: Int,
        val kind: OfferKind,
        /** "Flat", "Up to", "Min.", "Extra" or "". */
        val prefix: String,
        /** "50%", "40–60%", "₹500" or "Buy 1 get 1 free". */
        val value: String,
        val percent: Int? = null,
        val amountMinor: Long? = null,
    ) {
        val label: String
            get() {
                val suffix = when (kind) {
                    OfferKind.DISCOUNT -> "off"
                    OfferKind.CASHBACK -> "cashback"
                    else -> ""
                }
                return listOf(prefix, value, suffix).filter { it.isNotEmpty() }.joinToString(" ")
            }
    }

    private fun discount(text: String): OfferBrief? {
        val claims = claims(text) ?: return null
        val main = claims.firstOrNull { it.prefix != EXTRA } ?: claims.firstOrNull() ?: return null
        val cap = if (main.percent != null) cap(text, main, claims) else null
        val minOrder = minOrder(text, claims)
        val scope = scope(text, main.end) ?: cap?.let { scope(text, it.second) }

        val more = claims.firstOrNull { it !== main && (it.prefix == EXTRA || it.kind != main.kind) }
        val moreScope = more?.let { scope(text, it.end) }
        // A second benefit with its own condition goes to the supporting line, next to that condition.
        val moreInHeadline = more != null && cap == null && moreScope == null
        val condition = buyCount.find(text.substring(maxOf(0, main.start - 45), main.start))
            ?.let { "When you buy ${count(it.groupValues[1])}" }

        return OfferBrief(
            kind = main.kind,
            headline = buildString {
                append(main.label)
                if (cap != null) append(" · up to ").append(rupees(cap.first))
                if (more != null && moreInHeadline) append(" + ").append(more.label.lowerFirst())
            },
            detail = joinDetail(
                condition,
                scopeAndMinimum(scope, minOrder),
                if (more == null || moreInHeadline) null else listOfNotNull(more.label, moreScope?.lowerFirst()).joinToString(" "),
            ),
            percent = main.percent,
            amountMinor = main.amountMinor,
            capMinor = cap?.first,
            minOrderMinor = minOrder?.amountMinor,
        )
    }

    /** All claims in text order; null when the discount depends on something we cannot word. */
    private fun claims(text: String): List<Claim>? {
        val all = ArrayList<Claim>()
        buyGet.findAll(text).forEach { m ->
            val free = m.groupValues[3].isNotEmpty()
            // "Buy 2 get 1 at 50% off": neither "get 1" nor "50% off" is true on its own.
            if (!free && pricedAfter.containsMatchIn(text.substring(m.range.last + 1))) return null
            val label = "Buy ${count(m.groupValues[1])} get ${count(m.groupValues[2])}" + if (free) " free" else ""
            all += Claim(m.range.first, m.range.last + 1, OfferKind.BUY_GET, "", label)
        }
        percentRange.findAll(text).forEach { m ->
            val from = m.groupValues[2].toInt()
            val to = m.groupValues[3].toInt()
            if (from in 1 until to && to <= 100) {
                all += Claim(
                    m.range.first, m.range.last + 1, OfferKind.DISCOUNT, prefix(m.groupValues[1]), "$from–$to%", percent = to,
                )
            }
        }
        valueThenWord.findAll(text).forEach { m ->
            valueClaim(m, prefix = 1, percent = 2, amount = 3, word = 4)?.let(all::add)
        }
        wordThenValue.findAll(text).forEach { m ->
            valueClaim(m, prefix = 2, percent = 3, amount = 4, word = 1)?.let(all::add)
        }
        val kept = ArrayList<Claim>()
        all.sortedBy { it.start }.forEach { c -> if (kept.isEmpty() || c.start >= kept.last().end) kept += c }
        return kept
    }

    /** The named arguments are group numbers of [m]. */
    private fun valueClaim(m: MatchResult, prefix: Int, percent: Int, amount: Int, word: Int): Claim? {
        val pct = m.groupValues[percent].toIntOrNull()
        val amt = m.groupValues[amount].takeIf { it.isNotEmpty() }?.let(::minor)
        val value = when {
            pct != null -> if (pct in 1..100) "$pct%" else return null
            amt != null -> if (amt > 0) rupees(amt) else return null
            else -> return null
        }
        return Claim(
            m.range.first, m.range.last + 1,
            kind = if (m.groupValues[word].startsWith("c", ignoreCase = true)) OfferKind.CASHBACK else OfferKind.DISCOUNT,
            prefix = prefix(m.groupValues[prefix]),
            value = value,
            percent = pct,
            amountMinor = amt,
        )
    }

    private fun prefix(word: String): String = when (word.lowercase().take(2)) {
        "fl" -> "Flat"
        "up" -> "Up to"
        "mi", "at" -> "Min."
        "ex", "ad" -> EXTRA
        else -> ""
    }

    private fun count(word: String): String = when (word.lowercase()) {
        "one" -> "1"
        "two" -> "2"
        "three" -> "3"
        "four" -> "4"
        "five" -> "5"
        else -> word
    }

    /** "50% off up to ₹100" / "50% off. Max discount ₹100" → the limit and where its text ends. */
    private fun cap(text: String, main: Claim, claims: List<Claim>): Pair<Long, Int>? {
        val after = text.substring(main.end)
        val m = capUpTo.find(after)?.takeIf { !orderWordLast.containsMatchIn(it.groupValues[1]) } ?: capMax.find(after) ?: return null
        val end = main.end + m.range.last + 1
        // "20% off + up to ₹100 cashback" is a second benefit, not a limit on the first.
        if (claims.any { it.start >= main.end && it.start < end && it.kind != main.kind }) return null
        return minor(m.groupValues[2]) to end
    }

    // ---- Minimum order ----

    private enum class Relation { ABOVE, MINIMUM, OF }

    private class Minimum(val amountMinor: Long, val noun: String, val relation: Relation, val orMore: Boolean) {
        val tail: String
            get() = (if (relation == Relation.ABOVE) "above " else "of ") + rupees(amountMinor) + if (orMore) "+" else ""
        val phrase: String
            get() = if (relation == Relation.MINIMUM) "min. $noun ${rupees(amountMinor)}" else "on ${noun}s $tail"
    }

    private fun minOrder(text: String, claims: List<Claim>): Minimum? {
        for ((regex, relation) in minimums) {
            for (m in regex.findAll(text)) {
                // "Min ₹500 off" is the discount itself.
                if (claims.any { m.range.first < it.end && it.start <= m.range.last }) continue
                val amount = minor(m.groupValues[1]).takeIf { it > 0 } ?: continue
                val context = text.substring(maxOf(0, m.range.first - 30), m.range.last + 1)
                val noun = orderNoun.findAll(context).lastOrNull()?.groupValues?.get(1)?.lowercase()
                // "Save over ₹500" is a boast, "orders over ₹500" a condition.
                if (noun == null && m.value.startsWith("over", ignoreCase = true)) continue
                return Minimum(amount, noun ?: "spend", relation, relation == Relation.OF && m.groupValues[2].isNotEmpty())
            }
        }
        return null
    }

    // ---- Supporting line ----

    /** "On winter wear": what directly follows the claim, up to the end of the phrase. */
    private fun scope(text: String, from: Int): String? {
        val m = scopeStart.find(text.substring(from, minOf(text.length, from + 80))) ?: return null
        val words = phrase(text.substring(from + m.range.last + 1), maxWords = 7, stop = scopeStop)
        if (words.isEmpty() || words.any { it.lowercase() in notAScope }) return null
        if (words.size == 1 && words[0].equals("you", ignoreCase = true)) return null
        val lead = m.groupValues[1].lowercase().let { if (it == "your") "on your" else it }
        return "$lead ${unshout(words)}".upperFirst()
    }

    /** Words of one phrase: it ends at punctuation, at an amount or at a [stop] word. */
    private fun phrase(text: String, maxWords: Int, stop: Set<String>): List<String> {
        val words = ArrayList<String>()
        var length = 0
        for (raw in text.take(80).split(' ')) {
            val word = raw.trimStart('(', '*').trimEnd('.', ',', '!', '?', ';', ':', '*', ')', '|')
            length += word.length + 1
            if (word.isEmpty() || words.size == maxWords || length > MAX_SCOPE) break
            if (word.lowercase() in stop || word.any { it == '₹' || it == '%' } || word.none { it.isLetterOrDigit() || it == '&' }) break
            words += word
            if (raw.last() != word.last()) break
        }
        while (words.isNotEmpty() && words.last().lowercase() in dangling) words.removeAt(words.lastIndex)
        return words
    }

    private fun unshout(words: List<String>): String {
        val s = words.joinToString(" ")
        return if (words.size > 1 && s == s.uppercase()) s.lowercase() else s
    }

    private fun scopeAndMinimum(scope: String?, min: Minimum?): String? = when {
        // "On orders up to ₹500": a bare "On orders" says nothing.
        min == null -> scope?.takeIf { it.lowercase() !in bareOrders }
        scope == null -> min.phrase
        min.relation == Relation.MINIMUM || !scope.contains(min.noun, ignoreCase = true) -> "$scope · ${min.phrase}"
        else -> "$scope ${min.tail}"
    }

    private fun joinDetail(vararg parts: String?): String? =
        parts.filterNotNull().joinToString(" · ") { it.lowerFirst() }.takeIf { it.isNotEmpty() }?.upperFirst()

    private fun freebie(text: String): OfferBrief? {
        val label = freeDelivery.find(text)?.let { "Free ${it.groupValues[1].lowercase()}" } ?: run {
            val m = freeThing.find(text) ?: return null
            val words = phrase(text.substring(m.range.last + 1), maxWords = 3, stop = scopeStop + freeStop)
            if (words.isEmpty()) return null
            (if (m.groupValues[1].isEmpty()) "Free " else count(m.groupValues[1]) + " free ") + unshout(words)
        }
        val min = minOrder(text, emptyList())
        return OfferBrief(OfferKind.FREEBIE, label, joinDetail(min?.phrase), minOrderMinor = min?.amountMinor)
    }

    // ---- Loans and cards ----

    /** Borrowing is named as such; a fee waiver or cashback in the same text is not the offer. */
    private fun lending(text: String): OfferBrief? {
        val preApproved = preApproved.containsMatchIn(text)
        loan.find(text)?.let { m ->
            val type = loanType.find(text)?.groupValues?.get(1)?.lowercase()
            val noun = when {
                type != null -> "$type loan"
                m.value.startsWith("loan", ignoreCase = true) -> "loan"
                m.value.startsWith("overdraft", ignoreCase = true) -> "overdraft"
                else -> "credit line"
            }
            val sum = loanThenSum.find(text) ?: sumThenLoan.find(text)
            val amount = sum?.let { minor(it.groupValues[2]) }?.takeIf { it > 0 }
            val upTo = if (sum?.groupValues?.get(1).orEmpty().startsWith("up", ignoreCase = true)) "up to " else ""
            val label = if (preApproved) "Pre-approved $noun" else "${noun.upperFirst()} offer"
            return OfferBrief(
                kind = OfferKind.LOAN,
                headline = if (amount == null) label else "$label · $upTo${rupees(amount)}",
                detail = interest.find(text)?.let { r ->
                    val exact = r.groupValues[1].lowercase().let { it.isEmpty() || it == "at" }
                    val monthly = r.groupValues[3].endsWith("m", ignoreCase = true) || r.groupValues[3].endsWith("month", ignoreCase = true)
                    "${if (exact) "At" else "From"} ${r.groupValues[2]}% ${if (monthly) "p.m." else "p.a."}"
                },
                amountMinor = amount,
            )
        }
        if (cardOffers.none { it.containsMatchIn(text) }) return null
        return OfferBrief(
            kind = OfferKind.CREDIT_CARD,
            headline = when {
                lifetimeFree.containsMatchIn(text) -> "Lifetime free credit card"
                preApproved -> "Pre-approved credit card"
                else -> "Credit card offer"
            },
        )
    }

    // ---- Coupon code ----

    private fun couponCode(text: String): String? {
        // With an OTP around, a "code" is a secret and not a coupon.
        if (secretCode.containsMatchIn(text)) return null
        for (m in codeAfterCue.findAll(text)) {
            val token = m.groupValues[2]
            val next = text.getOrNull(m.range.last + 1)
            val hasDigit = token.any { it.isDigit() }
            // "code SAVE-NOW", "code BIG_50": the first half is not the code.
            if (next == '_' || next == '-' && !hasDigit) continue
            // "PROMO SALE", "COUPON FEST": without the word "code" only a digit makes it one.
            if (!hasDigit && !m.groupValues[1].contains("code", ignoreCase = true)) continue
            if (isCoupon(token)) return token
        }
        return useToken.findAll(text).map { it.groupValues[1] }.firstOrNull { c -> c.any { it.isDigit() } && isCoupon(c) }
    }

    private fun isCoupon(token: String): Boolean = when {
        // Digits alone are a phone number, an OTP or an account.
        token.none { it.isLetter() } || maskedAccount.matches(token) || dayOrTime.matches(token) -> false
        token.uppercase() in notACode -> false
        else -> token.any { it.isDigit() } || token == token.uppercase()
    }

    // ---- Fallback ----

    /** No recognised benefit: the first sentence that says something, without the boilerplate. */
    private fun plain(lines: String, code: String?): OfferBrief {
        val headline = StringBuilder()
        for (sentence in sentences(greeting.replace(lines, ""))) {
            val s = boilerplate.find(sentence)?.let { sentence.take(it.range.first).trim() } ?: sentence
            if (s.count { it.isLetterOrDigit() } < 3 || callToAction.matches(s)) continue
            if (headline.isNotEmpty()) headline.append(' ')
            headline.append(s)
            if (headline.length >= MIN_HEADLINE) break
        }
        val short = shorten(trimTail(headline.toString()))
        return when {
            // The code has its own chip; a sentence around it would only repeat it.
            code != null && (short.isEmpty() || short.contains(code)) -> OfferBrief(OfferKind.COUPON, "Coupon for you")
            short.isEmpty() -> OfferBrief(OfferKind.OTHER, "New offer")
            else -> OfferBrief(OfferKind.OTHER, short.upperFirst())
        }
    }

    private fun sentences(lines: String): List<String> {
        val out = ArrayList<String>()
        var start = 0
        for (i in lines.indices) {
            val c = lines[i]
            val next = lines.getOrNull(i + 1)
            if (c == '\n' || (c in ".!?" && (next == null || next == ' ' || next == '\n'))) {
                out += lines.substring(start, i + 1).trim()
                start = i + 1
            }
        }
        out += lines.substring(start).trim()
        return out
    }

    /** Drops a signature and what a removed link leaves behind ("Book now at:"). */
    private fun trimTail(sentence: String): String {
        var s = signature.replace(sentence, "").takeIf { it.length >= MIN_HEADLINE } ?: sentence
        while (true) {
            val t = danglingLink.replace(s.trimEnd(' ', '.', '!', ',', ':', ';', '-', '–', '|', '>', '*'), "")
            if (t == s) return s
            s = t
        }
    }

    private fun shorten(s: String): String {
        if (s.length <= MAX_HEADLINE) return s
        val cut = s.take(MAX_HEADLINE)
        val space = cut.lastIndexOf(' ')
        return (if (space > MAX_HEADLINE / 2) cut.take(space) else cut).trimEnd(' ', ',', '.', '-', ':') + "…"
    }

    private fun String.upperFirst() = replaceFirstChar { it.uppercaseChar() }
    private fun String.lowerFirst() = replaceFirstChar { it.lowercaseChar() }

    private const val MAX_LENGTH = 1200
    private const val MAX_HEADLINE = 64
    private const val MIN_HEADLINE = 20
    private const val MAX_SCOPE = 42
    private const val EXTRA = "Extra"

    private const val CI = "(?i)"
    /** An amount as [clean] writes it; the look-ahead keeps "₹500" from matching as "₹50". */
    private const val AMT = "₹((?:\\d{1,2}(?:,\\d{2}){0,5},\\d{3}|\\d{1,3})(?:\\.\\d{2})?)(?!,?\\d|\\.\\d)"
    private const val PREFIX =
        "(?:\\b(flat|up ?to|min(?:imum)?|at ?least|extra|additional)\\b\\.? ?(?:(?:an?|extra|additional|instant) ){0,2})?"
    private const val VALUE = "(?:(?<!\\d)(?<!\\d[.,–-])(\\d{1,3}) ?%|$AMT)"
    private const val NUM = "(\\d|one|two|three|four|five)"

    private val link = Regex(
        "(?:(?i:https?://|www\\.)|\\b(?:[a-z0-9-]{1,30}\\.){1,3}(?:com|in|co|ly|io|me|app|net|org|shop|store)\\b)\\S{0,300}",
    )
    private val blanks = Regex("[ \\t\\r\\u00A0\\u200B-\\u200D\\uFEFF]{1,200}")
    private val lineBreaks = Regex(" ?\\n[ \\n]{0,50}")
    private val spaceBeforeMark = Regex(" ([.!?,])(?= |\\n|$)")
    private val money = Regex(
        "$CI(?:(?<![a-z])(?:rs\\.?|inr|rupees)|₹) ?(\\d{1,3}(?:,\\d{2,3}){1,4}|\\d{1,9})(?!\\d)(\\.\\d{1,2}(?!\\d))?" +
            "(?: ?(lakhs?|lacs?|crores?|cr)\\b|([lk])\\b)?(?: ?/-)?",
    )
    private val bareMoney = Regex("(?<![\\d₹.,/-])(\\d{1,3}(?:,\\d{2,3}){1,4}|\\d{2,7}) ?/-")

    private val valueThenWord = Regex(
        "$CI$PREFIX$VALUE\\*? ?(?:(?:instant|flat|extra|additional|direct|assured|guaranteed|bank) ){0,2}(off|discount|cash ?back)\\b",
    )
    private val wordThenValue = Regex(
        "$CI\\b(savings? of|save|discount(?: of)?|cash ?back(?: of)?) $PREFIX$VALUE(?: (?:off|discount)\\b)?",
    )
    private val percentRange = Regex(
        "$CI(?:\\b(flat|up ?to|min(?:imum)?)\\.? )?(?<![\\d.,])(\\d{1,2}) ?%? ?(?:-|–|to) ?(\\d{1,3}) ?% ?(?:off|discount)\\b",
    )
    private val buyGet = Regex("$CI\\bbuy (?:any )?$NUM\\b[^.!?₹%\\d]{0,25}\\bget (?:any )?$NUM\\b((?: \\w{1,12}){0,2} free\\b)?")
    private val pricedAfter = Regex("$CI^(?: \\w{1,12}){0,2} (?:(?:at|for|@) ?(?:just |flat )?[\\d₹]|\\d{1,3} ?%)")
    private val buyCount = Regex("$CI\\bbuy (?:any )?([2-9]|two|three|four|five)\\b[^.!?₹%]{0,30}$")

    private val capUpTo = Regex("$CI^([^.!?₹%]{0,40}?)\\bup ?to (?:an? )?(?:max(?:imum)? (?:of )?)?$AMT(?! ?(?:off|discount|cash))")
    private val capMax = Regex(
        "$CI^([^₹%]{0,100}?)\\b(?:max(?:imum|\\.)?|capped at)(?: (?:discount|cash ?back|savings?|benefit|off))?[:.]? ?(?:of |is |up ?to )?$AMT",
    )
    private val orderWordLast = Regex("$CI\\b(?:orders?|purchases?|bills?|values?|spends?|transactions?) $")

    private val minimums = listOf(
        Regex(
            "$CI\\b(?:above|over|more than|exceeding) (?:a )?(?:(?:order|purchase|spend|bill|cart|total|value|of) ){0,3}$AMT",
        ) to Relation.ABOVE,
        Regex(
            "$CI\\bmin(?:imum)?\\.? ?(?:(?:order|purchase|spends?|bill|cart|booking|transaction|recharge|payment|value|amount|of|is|for)" +
                "\\b[:-]? ?){0,4}$AMT",
        ) to Relation.MINIMUM,
        Regex(
            "$CI\\b(?:orders?|purchases?|payments?|recharges?|spends?|bills?|bookings?|transactions?|shop) " +
                "(?:(?:of|for|worth) )?$AMT( ?\\+| (?:or|and|&) (?:more|above))?",
        ) to Relation.OF,
    )
    private val orderNoun = Regex("$CI\\b(order|purchase|payment|recharge|spend|bill|booking|transaction)s?\\b")
    private val bareOrders = setOf("on order", "on orders", "on purchase", "on purchases")

    private val scopeStart = Regex("$CI^\\*? (on|at|for|with|across|your) ")
    private val scopeStop = setOf(
        "ends", "end", "ending", "till", "until", "upto", "up", "valid", "use", "using", "apply", "shop", "buy", "this", "today",
        "tonight", "tomorrow", "now", "only", "just", "before", "by", "hurry", "offer", "t&c", "t&cs", "when", "if", "is", "are",
        "get", "starting", "starts", "from", "above", "over", "min", "minimum", "max", "maximum", "limited",
    )
    private val notAScope = setOf("code", "coupon", "promo", "hours", "hrs", "days", "day", "period", "time", "next")
    private val freeStop = setOf("on", "with", "for", "at", "worth", "and", "in", "of", "to", "after", "every", "your", "a")
    private val dangling = setOf("and", "&", "of", "the", "a", "an", "on", "for", "with", "your", "all", "in", "at", "to", "or", "our")

    private val freeDelivery = Regex("$CI\\bfree ((?:home )?delivery|shipping)\\b")
    private val freeThing = Regex("$CI\\b(?:get|enjoy|claim|avail|book|and|plus|with) (?:an? |your )?(?:(\\d{1,2}|one|two|three) )?free ")

    private val preApproved = Regex("$CI\\bpre-? ?approved\\b")
    private val loan = Regex("$CI\\b(?:loans?|credit line|line of credit|overdraft)\\b")
    private val loanType = Regex(
        "$CI\\b(personal|home|car|gold|business|education|student|two[- ]wheeler|bike|top[- ]up|instant) loans?\\b",
    )
    private val loanThenSum = Regex("$CI\\b(?:loans?|credit line|line of credit|overdraft)\\b[^.!?₹]{0,30}?\\b(of|up ?to|worth|for) $AMT")
    private val sumThenLoan = Regex("$CI(?:\\b(up ?to |of |for |an? ))?$AMT (?:\\w{1,15} ){0,2}(?:loan|credit line|overdraft)\\b")
    private val interest = Regex(
        "$CI(?:\\b(from|starting(?: at| from)?|starts (?:at|from)|as low as|at) |@ ?)?(?<![\\d.])(\\d{1,2}(?:\\.\\d{1,2})?) ?%\\*? ?" +
            "(p\\.? ?[am]\\b|per (?:annum|month))",
    )

    private val lifetimeFree = Regex("$CI\\blife ?time[- ]free\\b")
    /** A card being offered, unlike "10% off with HDFC credit cards". */
    private val cardOffers = listOf(
        Regex("$CI\\b(?:life ?time[- ]free|pre-? ?approved|apply (?:now )?for|eligible for)\\b[^.!?₹%]{0,50}\\bcredit card\\b"),
        Regex(
            "$CI\\b(?:get|own) (?:an?|your|the) (?:(?!with|on|using|by|via|off|and|from|discount|cash)\\w{1,15} ){0,3}credit card\\b",
        ),
        Regex(
            "$CI\\bcredit card\\b[^.!?]{0,50}\\b(?:life ?time[- ]free|approved|apply (?:now|today|online|here)|(?:no|zero|nil) (?:joining|annual)|limit)\\b",
        ),
        Regex("$CI\\b(?:credit|card) limit\\b"),
    )

    private val secretCode = Regex("$CI\\b(?:otp|one[- ]time|verification|passcode|password|login code|security code)\\b")
    private val codeAfterCue = Regex(
        "$CI\\b((?:(?:coupon|promo|voucher) ?)?codes?|coupons?|promos?|vouchers?)(?: is)? ?[:=–-]? ?[\"'“‘(\\[*]{0,2}([a-z0-9]{3,15}(?:-\\d{1,6})?)(?![a-z0-9])",
    )
    /** "Use SAVE50 at checkout". */
    private val useToken = Regex("\\b(?i:use|apply) ([A-Z0-9]{4,15}) (?:(?i:to|for|at|and|on)\\b|&)")
    private val maskedAccount = Regex("[Xx]{1,12}\\d{2,6}")
    private val dayOrTime = Regex("$CI\\d{1,2}(?:st|nd|rd|th|am|pm|hrs)")
    /** Words that follow "code" in capital-letter messages. */
    private val notACode = setOf(
        "BELOW", "ABOVE", "GIVEN", "HERE", "NOW", "TODAY", "TONIGHT", "VALID", "TILL", "UNTIL", "EXPIRES", "EXPIRE", "EXPIRING", "EXPIRED",
        "FOR", "FROM", "WITH", "AND", "THE", "THIS", "THAT", "YOUR", "YOU", "YOURS", "WHILE", "WHEN", "BEFORE", "AFTER", "DURING", "ONLY",
        "INSIDE", "WAITING", "WILL", "WORTH", "CODE", "CODES", "COUPON", "COUPONS", "PROMO", "OFFER", "OFFERS", "REQUIRED", "NEEDED",
        "NECESSARY", "APPLY", "APPLIED", "SENT", "SHARED", "USE", "GET", "ALL", "ARE", "HAS", "HAVE", "CAN", "MAY", "NOT", "ANY", "ENDS",
        "CHECKOUT", "SHOP", "SAVE", "SALE", "FLAT", "OFF", "UPTO", "VIA", "LIVE", "AVAILABLE", "ACTIVE", "ACTIVATED", "UNLOCKED",
        "RESERVED", "EXCLUSIVE",
    )

    private val greeting = Regex("$CI^(?:dear|hi|hello|hey|namaste)\\b[^,!.:?\\n]{0,30}[,!:.-]{1,3} ?")
    private val boilerplate = Regex(
        "$CI\\b(?:(?:to )?(?:opt[- ]?out|unsubscribe|stop (?:sms|receiving|getting))|(?:sms|send|reply|text) (?:stop|no|dnd)|1909|" +
            "t ?& ?cs?|tnc|terms|conditions apply)\\b",
    )
    private val callToAction = Regex(
        "$CI(?:shop|order|buy|click|tap|visit|book|call|know more|apply|download|hurry|grab|recharge|pay|explore|install)" +
            "(?: (?:now|here|today|it|yours)){0,2}[ .!:>-]{0,4}",
    )
    private val signature = Regex("$CI [-–~] ?(?:team )?\\w[\\w&]{1,14}(?: \\w{1,12})?[.!]?$")
    private val danglingLink = Regex("$CI[ ,](?:now at|at|on|via|visit|click|here|from|link|(?:shop|order|buy|book|apply) now)$")
}
