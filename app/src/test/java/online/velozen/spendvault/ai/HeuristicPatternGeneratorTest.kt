package online.velozen.spendvault.ai

import kotlinx.coroutines.test.runTest
import online.velozen.spendvault.parser.PatternEngine
import online.velozen.spendvault.parser.PatternRegex
import online.velozen.spendvault.parser.model.CompiledPattern
import online.velozen.spendvault.parser.model.GeneratedPattern
import online.velozen.spendvault.parser.model.SmsMessage
import online.velozen.spendvault.parser.model.TxnDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HeuristicPatternGeneratorTest {

    private val gen = HeuristicPatternGenerator()
    private val engine = PatternEngine()

    private fun compile(g: GeneratedPattern) =
        CompiledPattern(1, 60, PatternRegex.compile(g.bodyRegex), g.senderRegex?.let { Regex(it) })

    private fun parse(g: GeneratedPattern, sender: String, body: String) =
        engine.match(SmsMessage(sender, body, 0L), listOf(compile(g)))

    private val sample =
        "Your A/c XX1234 is debited with INR 1,250.00 on 03-Dec-26 at AMAZON PAY. Avl Bal INR 12,000.50. Ref 998877665544"

    @Test
    fun `template pattern re-parses source and carries masked template`() = runTest {
        val g = gen.generate(sample, "VM-HDFCBK")
        assertNotNull(g)
        val t = g!!.template
        assertNotNull("expected template route", t)
        assertEquals("heuristic masked template", g.fieldNotes)
        // No real values in what could be uploaded.
        val json = t!!.toJson()
        for (leak in listOf("1234", "1,250", "12,000", "998877665544", "AMAZON")) {
            assertFalse("leaked $leak: $json", json.contains(leak))
        }
        val r = parse(g, "VM-HDFCBK", sample)!!
        assertEquals(125000L, r.transaction.amountMinor)
        assertEquals(TxnDirection.DEBIT, r.transaction.direction)
    }

    @Test
    fun `pattern generalises to other values and sender headers`() = runTest {
        val g = gen.generate(sample, "VM-HDFCBK")!!
        val other = "Your A/c XX9876 is debited with INR 75.00 on 04-Dec-26 at SWIGGY. Avl Bal INR 11,925.50. Ref 112233445566"
        val r = parse(g, "JD-HDFCBK-S", other)
        assertNotNull(r)
        assertEquals(7500L, r!!.transaction.amountMinor)
        assertNull("other bank must not match", parse(g, "VM-ICICIB", other))
    }

    @Test
    fun `existing unseen-format case still learns`() = runTest {
        val body = "Your card was charged with INR 320.50 for ELECTRICITY bill."
        val g = gen.generate(body, "AX-TPDDL")!!
        val r = parse(g, "AX-TPDDL", body)!!
        assertEquals(32050L, r.transaction.amountMinor)
        assertEquals(TxnDirection.DEBIT, r.transaction.direction)
    }

    @Test
    fun `no amount or no verb gives nothing`() = runTest {
        assertNull(gen.generate("Your OTP is 123456. Do not share.", "VM-HDFCBK"))
        assertNull(gen.generate("Offer: get INR 500 cashback on recharge", "VM-PROMO"))
    }

    @Test
    fun `phone sender keeps exact sender regex`() = runTest {
        val g = gen.generate(sample, "+919876543210")!!
        assertTrue(Regex(g.senderRegex!!).containsMatchIn("+919876543210"))
        assertFalse(Regex(g.senderRegex!!).containsMatchIn("+919876543211"))
    }
}
