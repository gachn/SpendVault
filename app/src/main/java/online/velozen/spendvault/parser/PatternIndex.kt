package online.velozen.spendvault.parser

import online.velozen.spendvault.parser.model.CompiledPattern
import java.util.concurrent.ConcurrentHashMap

/**
 * Speeds up [PatternEngine.match] for large pattern sets without changing its result.
 *
 * Two cheap gates run before a pattern's body regex:
 *  1. **Sender bucket.** The patterns whose sender regex accepts a given sender string are
 *     computed once per distinct sender and cached, so a message only walks the patterns that
 *     can apply to it (plus the sender-agnostic ones). Priority order is preserved.
 *  2. **Required literal.** For each body regex, [RequiredLiteral.of] finds a literal that every
 *     match must contain. If the SMS body lacks it, the regex cannot match and is skipped.
 *
 * Both gates only ever skip patterns that could not have matched, so the first match (and the
 * extracted transaction) is identical to a linear scan over the full list.
 */
internal class PatternIndex(val source: List<CompiledPattern>) {

    private class Entry(val pattern: CompiledPattern, val literal: RequiredLiteral?)

    private val entries: List<Entry> = source.map { Entry(it, RequiredLiteral.of(it.body.pattern)) }

    private val bySender = ConcurrentHashMap<String, List<Entry>>()

    /** Patterns that may match a message from [sender] with [body], in priority order. */
    fun candidates(sender: String, body: String): Sequence<CompiledPattern> {
        val bucket = bySender[sender] ?: bucketFor(sender)
        return bucket.asSequence()
            .filter { it.literal == null || it.literal.isIn(body) }
            .map { it.pattern }
    }

    private fun bucketFor(sender: String): List<Entry> {
        val bucket = entries.filter { e -> e.pattern.sender?.containsMatchIn(sender) ?: true }
        // Bounded: a device sees a few hundred distinct senders; drop everything if it ever grows
        // past that (rebuilding a bucket is one pass over the sender regexes).
        if (bySender.size >= MAX_SENDERS) bySender.clear()
        bySender[sender] = bucket
        return bucket
    }

    companion object {
        private const val MAX_SENDERS = 2048
    }
}

/**
 * A literal that must appear in any text matched by a regex, found conservatively: only literal
 * characters at nesting depth 0 count, and the extractor gives up (returns null) on anything it
 * does not fully understand — top-level alternation, inline flags other than a leading `(?i)` /
 * `(?s)` / `(?m)` / `(?u)`, numeric/unicode escapes, non-ASCII literals under `(?i)`.
 */
internal class RequiredLiteral private constructor(val text: String, val ignoreCase: Boolean) {

    fun isIn(body: String): Boolean = body.contains(text, ignoreCase)

    override fun toString(): String = if (ignoreCase) "(?i)$text" else text

    companion object {
        private const val MIN_LENGTH = 3
        private const val META = ".^$|()[]{}*+?\\"
        private const val CLASS_ESCAPES = "dDsSwWbBAzZGhHvVR"

        fun of(regex: String): RequiredLiteral? = runCatching { extract(regex) }.getOrNull()

        private fun extract(regex: String): RequiredLiteral? {
            var i = 0
            var ignoreCase = false
            // Leading flag group, e.g. (?i) or (?is).
            if (regex.startsWith("(?")) {
                val close = regex.indexOf(')')
                val flags = if (close > 2) regex.substring(2, close) else ""
                if (flags.isNotEmpty() && flags.all { it.isLetter() }) {
                    if (flags.any { it !in "ismu" }) return null
                    ignoreCase = 'i' in flags
                    i = close + 1
                }
            }

            val runs = mutableListOf<String>()
            val run = StringBuilder()
            fun breakRun() {
                if (run.isNotEmpty()) runs += run.toString()
                run.setLength(0)
            }
            // A literal char that a following quantifier may make optional is removed from the run.
            fun applyQuantifier(next: Char, emittedLiteral: Boolean) {
                if (!emittedLiteral) return
                if (next == '?' || next == '*' || next == '{') {
                    if (run.isNotEmpty()) run.setLength(run.length - 1)
                }
                breakRun()
            }

            var depth = 0
            val n = regex.length
            while (i < n) {
                val c = regex[i]
                when {
                    c == '\\' -> {
                        if (i + 1 >= n) return null
                        val e = regex[i + 1]
                        if (e == 'Q') {
                            val end = regex.indexOf("\\E", i + 2).let { if (it < 0) n else it }
                            if (depth == 0) {
                                val quoted = regex.substring(i + 2, end)
                                i = if (end >= n) n else end + 2
                                // The last quoted char may be made optional by a quantifier.
                                run.append(quoted)
                                if (i < n && regex[i] in "?*+{") {
                                    applyQuantifier(regex[i], quoted.isNotEmpty())
                                }
                                continue
                            }
                            i = if (end >= n) n else end + 2
                            continue
                        }
                        if (e.isLetterOrDigit()) {
                            if (e !in CLASS_ESCAPES) return null // \x41, é, \p{..}, \k<..>, backrefs …
                            if (depth == 0) breakRun()
                            i += 2
                            continue
                        }
                        // Escaped punctuation is a literal.
                        i += 2
                        if (depth == 0) {
                            run.append(e)
                            if (i < n && regex[i] in "?*+{") applyQuantifier(regex[i], true)
                        }
                    }
                    c == '[' -> {
                        if (depth == 0) breakRun()
                        i = skipClass(regex, i) ?: return null
                    }
                    c == '(' -> {
                        if (depth == 0) {
                            breakRun()
                            // A bare inline flag group mid-pattern changes matching of what follows.
                            if (regex.startsWith("(?", i) && i + 2 < n && regex[i + 2].isLetter() &&
                                !regex.startsWith("(?<", i)
                            ) {
                                val close = regex.indexOf(')', i)
                                val colon = regex.indexOf(':', i)
                                if (close >= 0 && (colon < 0 || close < colon)) return null
                            }
                        }
                        depth++
                        i++
                    }
                    c == ')' -> {
                        depth--
                        if (depth < 0) return null
                        i++
                    }
                    c == '|' -> {
                        if (depth == 0) return null
                        i++
                    }
                    c in META -> {
                        // . ^ $ * + ? { } — never part of a literal.
                        if (depth == 0) breakRun()
                        if (c == '{') {
                            val close = regex.indexOf('}', i)
                            i = if (close < 0) n else close + 1
                        } else {
                            i++
                        }
                    }
                    else -> {
                        i++
                        if (depth == 0) {
                            run.append(c)
                            if (i < n && regex[i] in "?*+{") applyQuantifier(regex[i], true)
                        }
                    }
                }
            }
            if (depth != 0) return null
            breakRun()

            val best = runs.maxByOrNull { it.length } ?: return null
            if (best.length < MIN_LENGTH) return null
            if (ignoreCase && best.any { it.code > 0x7F }) return null
            return RequiredLiteral(best, ignoreCase)
        }

        /** Index just past the character class starting at [start], or null if unterminated. */
        private fun skipClass(regex: String, start: Int): Int? {
            var i = start + 1
            var depth = 1
            if (i < regex.length && regex[i] == '^') i++
            if (i < regex.length && regex[i] == ']') i++ // leading ] is literal
            while (i < regex.length) {
                when (regex[i]) {
                    '\\' -> {
                        if (regex.startsWith("\\Q", i)) return null // quoting inside a class: give up
                        i += 2
                    }
                    '[' -> { depth++; i++ }
                    ']' -> {
                        depth--
                        i++
                        if (depth == 0) return i
                    }
                    else -> i++
                }
            }
            return null
        }
    }
}
