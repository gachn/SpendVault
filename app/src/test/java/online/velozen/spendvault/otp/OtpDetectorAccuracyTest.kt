package online.velozen.spendvault.otp

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Corpus-wide targets from SPEC §11, plus field-level accuracy for issuer, purpose, validity, amount, merchant. */
class OtpDetectorAccuracyTest {

    private val samples = OtpCorpus.samples
    private val results = samples.associateWith { OtpCorpus.detect(it) }

    @Test
    fun corpusHasEnoughSamples() {
        assertTrue("corpus size ${samples.size}", samples.size >= 300)
        assertTrue(samples.count { !it.isPositive } >= 100)
        val categories = samples.map { it.category.substringBefore('-') }.toSet()
        assertTrue(categories.containsAll(listOf("bank", "upi", "ecom", "gov", "intl", "hindi", "neg")))
    }

    @Test
    fun codeExtractionAccuracyAtLeast98Percent() {
        val positives = samples.filter { it.isPositive }
        val correct = positives.count { results[it]?.code == it.code }
        val accuracy = correct.toDouble() / positives.size
        report("code", correct, positives.size)
        for (file in OtpCorpus.files) {
            val set = OtpCorpus.load(file)
            val pos = set.filter { it.isPositive }
            val neg = set.filter { !it.isPositive }
            report("$file code", pos.count { OtpCorpus.detect(it)?.code == it.code }, pos.size)
            report("$file negatives without FP", neg.count { OtpCorpus.detect(it) == null }, neg.size)
        }
        positives.filter { results[it]?.code != it.code }
            .forEach { println("  MISS ${it.id}: expected ${it.code}, got ${results[it]?.code} | ${it.body}") }
        assertTrue("code accuracy $accuracy", accuracy >= 0.98)
    }

    @Test
    fun amountFalsePositiveRateBelowHalfPercent() {
        val negatives = samples.filter { !it.isPositive }
        val anyFp = negatives.filter { results[it] != null }
        // An "amount false positive" is a code that is really a money amount in the message.
        val amountFp = negatives.filter { s ->
            val code = results[s]?.code ?: return@filter false
            Regex("(?i)(?:rs\\.?|inr|₹|\\$)\\s*" + Regex.escape(code)).containsMatchIn(s.body.replace(",", "")) ||
                Regex(Regex.escape(code) + "(?:\\.\\d+)?\\s*(?:rs|inr|/-)").containsMatchIn(s.body.replace(",", ""))
        }
        // Positives must not return the transaction amount instead of the code either.
        val amountAsCode = samples.filter { it.isPositive && it.amount != null }
            .count { s -> results[s]?.code?.toDoubleOrNull()?.let { abs(it - s.amount!!) < 0.01 } == true }

        report("negatives without FP", negatives.size - anyFp.size, negatives.size)
        anyFp.forEach { println("  FP ${it.id}: ${results[it]?.code} | ${it.body}") }
        val amountRate = (amountFp.size + amountAsCode).toDouble() / samples.size
        println("amount false positives: ${amountFp.size} negatives + $amountAsCode positives / ${samples.size} = ${"%.2f".format(amountRate * 100)}%")
        assertTrue("amount FP rate $amountRate", amountRate < 0.005)
        assertTrue("overall FP rate on negatives ${anyFp.size}/${negatives.size}", anyFp.size.toDouble() / negatives.size < 0.02)
    }

    @Test
    fun fieldAccuracy() {
        fun <T> field(name: String, min: Double, expected: (OtpSample) -> T?, actual: (OtpResult) -> T?, eq: (T, T?) -> Boolean = { a, b -> a == b }) {
            val labelled = samples.filter { it.isPositive && expected(it) != null && results[it] != null }
            val ok = labelled.count { eq(expected(it)!!, actual(results[it]!!)) }
            report(name, ok, labelled.size)
            labelled.filterNot { eq(expected(it)!!, actual(results[it]!!)) }
                .forEach { println("  $name ${it.id}: expected ${expected(it)}, got ${actual(results[it]!!)} | ${it.body}") }
            assertTrue("$name accuracy $ok/${labelled.size}", labelled.isEmpty() || ok.toDouble() / labelled.size >= min)
        }
        field("issuer", 0.95, { it.issuer }, { it.issuer })
        field("purpose", 0.90, { it.purpose }, { it.purpose })
        field("validity", 0.95, { it.validity }, { it.validityMinutes })
        field("amount", 0.95, { it.amount }, { it.amount }) { a, b -> b != null && abs(a - b) < 0.01 }
        field("merchant", 0.90, { it.merchant }, { it.merchant }) { a, b -> b != null && b.equals(a, ignoreCase = true) }
    }

    private fun report(name: String, ok: Int, total: Int) =
        println("OTP corpus $name: $ok/$total = ${"%.2f".format(if (total == 0) 100.0 else ok * 100.0 / total)}%")
}
