package online.velozen.spendvault.parser

import online.velozen.spendvault.ai.HeuristicPatternGenerator
import online.velozen.spendvault.parser.model.CompiledPattern
import online.velozen.spendvault.parser.model.MatchResult
import online.velozen.spendvault.parser.model.SmsMessage
import online.velozen.spendvault.privacy.OutboundCategory
import online.velozen.spendvault.privacy.OutboundSanitizer
import online.velozen.spendvault.privacy.PatternTemplate
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.regex.Pattern
import kotlin.random.Random

/**
 * [PatternIndex] must never change what [PatternEngine.match] returns; it may only skip
 * patterns that could not have matched. Checked against builtins, heuristic-learned and
 * template-built regexes over the inbox corpus, plus a speed check with a large pattern set.
 */
class PatternIndexTest {

    // ------------------------------------------------------------------ RequiredLiteral

    private fun lit(regex: String) = RequiredLiteral.of(regex)?.toString()

    @Test
    fun `required literal - simple cases`() {
        assertEquals("(?i)debited from a/c ", lit("(?i)debited from a/c (?<account>\\d+)"))
        assertEquals("credited to ", lit("credited to (?<party>.+)"))
        assertEquals("(?i)Avl Bal", lit("(?i)\\QAvl Bal\\E\\s+\\d+"))
        // Escaped punctuation counts as literal.
        assertEquals("(?i)a/c no. ", lit("(?i)a/c no\\. \\d+"))
    }

    @Test
    fun `required literal - optional chars are dropped`() {
        // "Rs." with optional dot: only "Rs" is required, which is < 3 chars.
        assertNull(lit("(?i)Rs\\.?\\d+"))
        // "debits?" -> "debit" is required.
        assertEquals("(?i)debit", lit("(?i)debits? \\d+"))
        // A{0,1} style quantifier drops the char.
        assertEquals("abc", lit("abcd{0,1}"))
    }

    @Test
    fun `required literal - gives up on what it cannot prove`() {
        assertNull(lit("(?i)debited|credited"))         // top-level alternation
        assertNull(lit("(?x)debited from"))              // comments mode
        assertNull(lit("abc(?i)debited"))                // mid-pattern flag
        assertNull(lit("\\x41BCDEF"))                    // hex escape
        assertNull(lit("\\p{L}+ debited"))               // unicode property
        assertNull(lit("(?i)débité"))                    // non-ASCII under (?i)
        assertNull(lit("[\\Q]\\E] abcdef"))               // \Q inside a class
        assertNull(lit("(?i).*?(?<dir>spent|debited)"))  // nothing literal at depth 0
    }

    @Test
    fun `required literal - group contents are ignored`() {
        assertEquals("(?i) on ", lit("(?i)(?:sent|paid) on (?<date>\\d+)"))
        assertEquals("xyz", lit("(abcdefgh)?xyz"))
    }

    // ------------------------------------------------------------------ corpus

    private data class Row(val category: String, val sender: String, val body: String)

    private val corpus: List<Row> by lazy {
        val stream = javaClass.classLoader!!.getResourceAsStream("inbox/heldout.tsv")
            ?: error("inbox/heldout.tsv missing")
        stream.bufferedReader().readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .mapNotNull { line ->
                val p = line.split('\t')
                if (p.size < 4) null else Row(p[0], p[1], p.subList(3, p.size).joinToString("\t"))
            }
    }

    private val extraBodies = listOf(
        "Rs.1,250.00 debited from a/c XX1234 at AMAZON. Avl bal Rs.5,000.00 Ref 998877",
        "INR 499.00 spent on HDFC Bank Card x4321 at SWIGGY on 2024-01-05. Avl Lmt: INR 50,000",
        "Your a/c no. XXXXXXXX1234 is credited by Rs.15,000.00 on 01-02-24 by NEFT SALARY ACME CORP",
        "ICICI Bank Acct XX123 debited for Rs 240.00 on 05-Jan-24; ZOMATO credited. UPI:401234567890",
        "Dear Customer, Rs.500 has been debited from account **4321 to VPA shop@okaxis on 12-12-24",
    )

    private val messages: List<SmsMessage> by lazy {
        val fromCorpus = corpus.map { SmsMessage(it.sender, it.body, 1_700_000_000_000L) }
        val extras = extraBodies.mapIndexed { i, b ->
            SmsMessage(listOf("VK-HDFCBK", "AX-ICICIB-S", "JD-SBIINB-T")[i % 3], b, 1_700_000_000_000L)
        }
        // Case-flipped copies exercise the (?i) literal check.
        val flipped = (fromCorpus + extras).map { it.copy(body = it.body.swapCase()) }
        fromCorpus + extras + flipped
    }

    private fun String.swapCase() = map { if (it.isUpperCase()) it.lowercaseChar() else it.uppercaseChar() }.joinToString("")

    /** Builtins + a heuristic and a template pattern learned from every financial corpus SMS. */
    private suspend fun realisticPatterns(): List<String?> {
        val bodies = corpus.filter { it.category == "TRANSACTION" }.map { it.sender to it.body } +
            extraBodies.map { "VK-HDFCBK" to it }
        val out = mutableListOf<String>()
        out += BuiltinPatterns.seeds.map { it.bodyRegex }
        val heuristic = HeuristicPatternGenerator()
        for ((sender, body) in bodies) {
            heuristic.generate(body, sender)?.let { out += it.bodyRegex }
            OutboundSanitizer.maskSmsOrNull(body, sender, OutboundCategory.FINANCIAL)?.let {
                runCatching { PatternTemplate.from(it).toBodyRegex() }.getOrNull()?.let(out::add)
            }
        }
        return out
    }

    @Test
    fun `required literal is sound on real patterns`() = runTest {
        val regexes = realisticPatterns()
        var withLiteral = 0
        for (src in regexes.filterNotNull()) {
            val literal = RequiredLiteral.of(src) ?: continue
            withLiteral++
            val re = Regex(src)
            for (m in messages) {
                if (re.containsMatchIn(m.body)) {
                    assertTrue("literal '$literal' of /$src/ missing in matched body: ${m.body}", literal.isIn(m.body))
                }
            }
        }
        // The prefilter is only useful if most learned patterns get a literal.
        assertTrue("only $withLiteral of ${regexes.size} patterns have a literal", withLiteral > regexes.size / 2)
    }

    // ------------------------------------------------------------------ PatternRegex

    @Test
    fun `optimize strips only a leading lazy dot-star`() {
        assertEquals("(?i)(?<amount>\\d+)", PatternRegex.optimize("(?i).*?(?<amount>\\d+)"))
        assertEquals("abc", PatternRegex.optimize(".*?abc"))
        assertEquals("(?i)a.*?b", PatternRegex.optimize("(?i)a.*?b"))
        assertEquals("(?i).*b", PatternRegex.optimize("(?i).*b"))      // greedy: left alone
        assertEquals(".*??x", PatternRegex.optimize(".*??x"))          // unusual: left alone
    }

    @Test
    fun `optimized regex finds the same match and groups`() = runTest {
        val groups = listOf("amount", "curr", "dir", "account", "party", "balance", "ref")
        var compared = 0
        for (src in realisticPatterns().filterNotNull()) {
            val original = Regex(src)
            val optimized = PatternRegex.compile(src)
            for (m in messages) {
                val a = original.find(m.body)
                val b = optimized.find(m.body)
                assertEquals("match presence differs for /$src/ on ${m.body}", a == null, b == null)
                if (a == null || b == null) continue
                compared++
                for (g in groups) {
                    assertEquals("group $g differs for /$src/ on ${m.body}", a.groupOrNull(g), b.groupOrNull(g))
                }
            }
        }
        assertTrue("expected some matches to compare, got $compared", compared > 50)
    }

    // ------------------------------------------------------------------ equivalence

    /** The pre-index algorithm, kept verbatim as the reference. */
    private fun linearMatchId(sms: SmsMessage, patterns: List<CompiledPattern>): Long? {
        for (p in patterns) {
            if (p.sender != null && !p.sender.containsMatchIn(sms.sender)) continue
            val m = p.body.find(sms.body) ?: continue
            Normalize.amountToMinor(m.groupOrNull("amount")) ?: continue
            return p.id
        }
        return null
    }

    private suspend fun bigPatternSet(rnd: Random, distractorSenders: Int): List<CompiledPattern> {
        val real = realisticPatterns().filterNotNull()
        val out = mutableListOf<CompiledPattern>()
        var id = 0L
        // Real patterns, half sender-agnostic, half bound to a real corpus sender (as heuristics do).
        val senders = corpus.map { it.sender }.distinct()
        for (src in real) {
            val sender = if (rnd.nextBoolean()) null else Regex(Pattern.quote(senders[rnd.nextInt(senders.size)]))
            out += CompiledPattern(id++, rnd.nextInt(10, 100), PatternRegex.compile(src), sender)
        }
        // Distractors: the same regexes bound to senders that never appear (cloud packs for other banks).
        repeat(distractorSenders) { s ->
            val sender = Regex("(?i)(?:^|-)FAKE${s.toString().padStart(4, '0')}(?:-|$)")
            repeat(10) {
                out += CompiledPattern(id++, rnd.nextInt(10, 100), PatternRegex.compile(real[rnd.nextInt(real.size)]), sender)
            }
        }
        return out.sortedByDescending { it.priority }
    }

    @Test
    fun `indexed match equals linear scan`() = runTest {
        val rnd = Random(42)
        val patterns = bigPatternSet(rnd, distractorSenders = 50)
        val engine = PatternEngine()
        var matched = 0
        for (m in messages) {
            val expected = linearMatchId(m, patterns)
            val actual: MatchResult? = engine.match(m, patterns)
            assertEquals("mismatch for ${m.sender}: ${m.body}", expected, actual?.patternId)
            if (actual != null) matched++
        }
        assertTrue("corpus should produce matches, got $matched", matched > 10)
    }

    @Test
    fun `small lists and one-off candidates still work`() {
        val engine = PatternEngine()
        val p = CompiledPattern(1, 50, Regex(BuiltinPatterns.seeds.first { it.name == "Generic debit/credit" }.bodyRegex), null)
        val sms = SmsMessage("VK-HDFCBK", extraBodies[0], 0L)
        assertNotNull(engine.match(sms, listOf(p)))
        val wrongSender = p.copy(sender = Regex("ICICIB"))
        assertNull(engine.match(sms, listOf(wrongSender)))
    }

    @Test
    fun `new list instance rebuilds index`() = runTest {
        val rnd = Random(7)
        val engine = PatternEngine()
        val a = bigPatternSet(rnd, 5)
        val sms = SmsMessage("VK-HDFCBK", extraBodies[0], 0L)
        val first = engine.match(sms, a)
        // Same content but the matching pattern removed: must not reuse the stale index.
        val b = a.filter { it.id != first?.patternId }
        assertEquals(linearMatchId(sms, b), engine.match(sms, b)?.patternId)
    }

    // ------------------------------------------------------------------ speed

    @Test
    fun `indexed match is faster on a large pattern set`() = runTest {
        val rnd = Random(1)
        val patterns = bigPatternSet(rnd, distractorSenders = 200) // ~2k+ patterns
        val engine = PatternEngine()
        engine.match(messages.first(), patterns) // build index

        fun time(block: () -> Unit): Long {
            val t = System.nanoTime(); block(); return System.nanoTime() - t
        }
        repeat(2) { // warm-up
            messages.forEach { engine.match(it, patterns) }
            messages.forEach { linearMatchId(it, patterns) }
        }
        val indexed = time { messages.forEach { engine.match(it, patterns) } }
        val linear = time { messages.forEach { linearMatchId(it, patterns) } }
        val perSmsUs = indexed / 1000.0 / messages.size
        println(
            "PatternIndex bench: ${patterns.size} patterns, ${messages.size} SMS — " +
                "indexed ${indexed / 1_000_000} ms (%.1f µs/SMS), linear ${linear / 1_000_000} ms".format(perSmsUs),
        )
        assertTrue("indexed ($indexed ns) should beat linear ($linear ns)", indexed < linear)
    }
}
