package online.velozen.spendvault.ai

import online.velozen.spendvault.parser.PatternEngine
import online.velozen.spendvault.parser.PatternRegex
import online.velozen.spendvault.parser.SenderPattern
import online.velozen.spendvault.parser.model.CompiledPattern
import online.velozen.spendvault.parser.model.GeneratedPattern
import online.velozen.spendvault.parser.model.SmsMessage
import online.velozen.spendvault.privacy.OutboundCategory
import online.velozen.spendvault.privacy.OutboundSanitizer
import online.velozen.spendvault.privacy.PatternTemplate
import java.math.BigDecimal
import java.util.regex.Pattern

/**
 * On-device, no-network pattern learner. docs/DESIGN.md §3.4.
 *
 * First choice is a masked [PatternTemplate]: the SMS goes through the PRIV-2 masker, the
 * template's field map types the tokens, and [PatternTemplate.toBodyRegex] builds the regex. The
 * result holds no text from the message beyond the template scaffolding, so it can be shared
 * (PRIV-1). It is kept only if it re-parses the source SMS to the same amount.
 *
 * When the template route fails (unusual layout, masker swallowed a field) it falls back to the
 * older span replacement: locate amount, direction verb and optional account / reference /
 * counterparty spans and quote the literal text between them. That regex embeds real message
 * text, so it carries no template and must stay on the device.
 *
 * Learned patterns match the sender by its DLT key ([SenderPattern]), so a template learned from
 * `VM-HDFCBK` also covers `JD-HDFCBK-S`.
 */
class HeuristicPatternGenerator : PatternGenerator {

    private val engine = PatternEngine()

    private val moneyRe = Regex("(?i)(?<curr>inr|rs\\.?|usd|eur|gbp|aed|[₹$€£])\\s?(?<amt>[\\d,]+(?:\\.\\d{1,2})?)")
    private val verbRe = Regex("(?i)\\b(?<dir>$VERBS)\\b")
    private val accountRe = Regex("(?i)(?:a/c|ac|acct|account|card)\\s*(?:no\\.?)?\\s*(?<acc>[xX*]*\\d{3,})")
    private val refRe = Regex("(?i)(?:ref|utr|rrn|txn)\\s*(?:no\\.?|id)?[:#\\s]*(?<r>[A-Za-z0-9]{4,})")
    private val partyRe = Regex("(?i)(?:to|at|from|vpa)\\s+(?<p>[A-Za-z0-9@][A-Za-z0-9@.\\-_ ]{1,38})")
    // ICICI UPI: "… debited for Rs X on …; MERCHANT credited. UPI:…"
    private val iciciPartyRe = Regex("(?i);\\s*(?<p>[A-Za-z][A-Za-z0-9 &._-]{1,38})\\s+(?:credited|received)\\b")
    private val upiRefRe = Regex("(?i)(?:upi|vpa)\\s*[:#]\\s*(?<r>[A-Za-z0-9]{4,})")

    override suspend fun generate(body: String, sender: String): GeneratedPattern? {
        val amount = moneyRe.find(body) ?: return null
        verbRe.find(body) ?: return null
        val expectedMinor = toMinor(amount.groups["amt"]!!.value) ?: return null
        val senderRegex = SenderPattern.forSender(sender)?.regex
        val name = "Learned: ${sender.take(16)}"

        fromTemplate(body, sender, senderRegex, expectedMinor)?.let { (regex, template) ->
            return GeneratedPattern(
                name = name,
                bodyRegex = regex,
                senderRegex = senderRegex,
                fieldNotes = "heuristic masked template",
                template = template,
            )
        }
        val regex = fromSpans(body) ?: return null
        if (!reparses(regex, senderRegex, sender, body, expectedMinor)) return null
        return GeneratedPattern(
            name = name,
            bodyRegex = regex,
            senderRegex = senderRegex,
            fieldNotes = "heuristic span-replacement",
        )
    }

    private fun fromTemplate(body: String, sender: String, senderRegex: String?, expectedMinor: Long): Pair<String, PatternTemplate>? {
        // The generator only sees messages the pipeline already treats as bank alerts.
        val masked = OutboundSanitizer.maskSmsOrNull(body, sender, OutboundCategory.FINANCIAL) ?: return null
        val template = PatternTemplate.from(masked)
        if ("amount" !in template.fieldMap) return null
        val regex = template.toBodyRegex()
        if (!regex.contains("(?<dir>")) return null
        if (!reparses(regex, senderRegex, sender, body, expectedMinor)) return null
        return regex to template
    }

    private fun reparses(regex: String, senderRegex: String?, sender: String, body: String, expectedMinor: Long): Boolean {
        val compiled = runCatching {
            CompiledPattern(0, 60, PatternRegex.compile(regex), senderRegex?.let { Regex(it) })
        }.getOrNull() ?: return false
        val r = engine.match(SmsMessage(sender, body, 0L), listOf(compiled)) ?: return false
        return r.transaction.amountMinor == expectedMinor
    }

    private fun toMinor(amount: String): Long? = runCatching {
        BigDecimal(amount.replace(",", "")).movePointRight(2).longValueExact()
    }.getOrNull()

    private fun fromSpans(body: String): String? {
        val amount = moneyRe.find(body) ?: return null
        val verb = verbRe.find(body) ?: return null

        // Each span = the source range to replace and the regex to substitute in.
        val spans = mutableListOf<Span>()
        spans += Span(amount.range, CURR_AMOUNT)
        spans += Span(verb.range, "(?<dir>$VERBS)")
        accountRe.find(body)?.groups?.get("acc")?.let { spans += Span(it.range, "(?<account>[xX*]*\\d{3,})") }
        refRe.find(body)?.groups?.get("r")?.let { spans += Span(it.range, "(?<ref>[A-Za-z0-9]{4,})") }
            ?: upiRefRe.find(body)?.groups?.get("r")?.let { spans += Span(it.range, "(?<ref>[A-Za-z0-9]{4,})") }
        partyRe.find(body)?.groups?.get("p")?.let { spans += Span(it.range, "(?<party>[A-Za-z0-9@.\\-_ ]{2,40}?)") }
            ?: iciciPartyRe.find(body)?.groups?.get("p")?.let {
                spans += Span(it.range, "(?<party>[A-Za-z][A-Za-z0-9 &._-]{1,38})")
            }

        // Order by start, drop overlaps (keep the earliest of any overlapping pair).
        val ordered = spans.sortedBy { it.range.first }
        val chosen = mutableListOf<Span>()
        var lastEnd = -1
        for (s in ordered) {
            if (s.range.first > lastEnd) {
                chosen += s
                lastEnd = s.range.last
            }
        }

        val sb = StringBuilder("(?i)")
        var cursor = 0
        for (s in chosen) {
            if (s.range.first > cursor) sb.append(quoteLiteral(body.substring(cursor, s.range.first)))
            sb.append(s.replacement)
            cursor = s.range.last + 1
        }
        // Trailing literal is dropped — the trailing portion (balance etc.) is optional.

        val regex = sb.toString()
        return regex.takeIf { runCatching { Regex(it) }.isSuccess }
    }

    /**
     * Quote literal text, letting runs of whitespace match flexibly. Boundary
     * whitespace is preserved as `\s+` so separators between a literal and an
     * adjacent capture group aren't lost.
     */
    private fun quoteLiteral(text: String): String {
        if (text.isEmpty()) return ""
        if (text.isBlank()) return "\\s+"
        val sb = StringBuilder()
        if (text.first().isWhitespace()) sb.append("\\s+")
        sb.append(
            text.trim().split(Regex("\\s+")).joinToString("\\s+") { Pattern.quote(it) },
        )
        if (text.last().isWhitespace()) sb.append("\\s+")
        return sb.toString()
    }

    private data class Span(val range: IntRange, val replacement: String)

    private companion object {
        const val VERBS =
            "debited|credited|spent|withdrawn|received|paid|sent|deposited|charged|refunded"
        const val CURR_AMOUNT =
            "(?<curr>inr|rs\\.?|usd|eur|gbp|aed|[₹$€£])\\s?(?<amount>[\\d,]+(?:\\.\\d{1,2})?)"
    }
}
