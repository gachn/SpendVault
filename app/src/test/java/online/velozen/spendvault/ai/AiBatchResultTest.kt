package online.velozen.spendvault.ai

import online.velozen.spendvault.privacy.MaskedSms
import online.velozen.spendvault.privacy.OutboundCategory
import online.velozen.spendvault.privacy.OutboundSanitizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit tests for [AiBatchResult] parsing of (possibly batched) AI classification responses. */
class AiBatchResultTest {

    private val body = "Rs.1,250.00 debited from A/c XX4821 on 05-Mar-24 to SWIGGY. Avl Bal Rs.18,420.50"

    private fun sms(text: String = body): MaskedSms =
        OutboundSanitizer.maskSmsOrNull(text, "VM-HDFCBK", OutboundCategory.FINANCIAL)!!

    private fun items(n: Int): List<MaskedSms?> = List(n) { sms() }

    /** Field map naming the amount placeholder; the regex is built locally from it. */
    private val fields = """"fields": {"amount": "AMOUNT"}"""

    @Test fun `body regex is built locally from the field map and matches the real sms`() {
        val raw = """{"isFinancial": true, "name": "HDFC", "senderRegex": null, $fields}"""
        val r = AiBatchResult.parseBatch(items(1), raw)[0]!!
        val regex = Regex(r.bodyRegex!!)
        val m = regex.find(body)
        assertNotNull(m)
        assertEquals("1,250.00", m!!.groups["amount"]!!.value)
        assertNotNull(r.template)
    }

    @Test fun `a regex sent by the model is ignored`() {
        val raw = """{"isFinancial": true, "name": "A", "senderRegex": null, "bodyRegex": "(?<amount>x)", "fields": {}}"""
        val r = AiBatchResult.parseBatch(items(1), raw)[0]!!
        assertTrue(r.bodyRegex == null || !r.bodyRegex!!.contains("(?<amount>x)"))
    }

    @Test fun `refused items are not sent and map to null`() {
        val raw = """[{"isFinancial": true, "name": "A", "senderRegex": null, $fields}]"""
        val results = AiBatchResult.parseBatch(listOf(null, sms(), null), raw)
        assertEquals(3, results.size)
        assertNull(results[0])
        assertTrue(results[1]!!.isFinancial)
        assertNull(results[2])
    }

    @Test fun `single object shape for a count-1 batch`() {
        val raw = """{"isFinancial": true, "name": "HDFC Card", "senderRegex": null, "fields": {"amount": "AMOUNT"}}"""
        val results = AiBatchResult.parseBatch(items(1), raw)
        assertEquals(1, results.size)
        val r = results[0]!!
        assertTrue(r.isFinancial)
        assertEquals("HDFC Card", r.name)
        assertNull(r.senderRegex)
        assertNotNull(r.bodyRegex)
    }

    @Test fun `array shape maps positionally for a multi-sms batch`() {
        val raw = """
            [
              {"isFinancial": true, "name": "A", "senderRegex": null, "fields": {"amount": "AMOUNT"}},
              {"isFinancial": false, "name": null, "senderRegex": null, "bodyRegex": null}
            ]
        """.trimIndent()
        val results = AiBatchResult.parseBatch(items(2), raw)
        assertEquals(2, results.size)
        assertTrue(results[0]!!.isFinancial)
        assertEquals(false, results[1]!!.isFinancial)
        assertNull(results[1]!!.bodyRegex)
    }

    @Test fun `truncated array pads missing indices with null`() {
        val raw = """[{"isFinancial": true, "name": "A", "senderRegex": null, "fields": {"amount": "AMOUNT"}}]"""
        val results = AiBatchResult.parseBatch(items(3), raw)
        assertEquals(3, results.size)
        assertTrue(results[0]!!.isFinancial)
        assertNull(results[1])
        assertNull(results[2])
    }

    @Test fun `malformed json yields all-null results`() {
        val results = AiBatchResult.parseBatch(items(2), "not json at all")
        assertEquals(listOf(null, null), results)
    }

    @Test fun `invalid senderRegex is dropped but classification survives`() {
        val raw = """{"isFinancial": true, "name": "A", "senderRegex": "(unclosed[", $fields}"""
        val r = AiBatchResult.parseBatch(items(1), raw)[0]!!
        assertTrue(r.isFinancial)
        assertNull(r.senderRegex)
    }

    @Test fun `markdown fences and surrounding text around the array are ignored`() {
        val raw = "```json\n[{\"isFinancial\": false, \"name\": null, \"senderRegex\": null, \"bodyRegex\": null}]\n```"
        val results = AiBatchResult.parseBatch(items(1), raw)
        assertEquals(false, results[0]!!.isFinancial)
    }

    @Test fun `reminder is financial but flagged distinctly from a completed spend`() {
        val raw = """
            {"isFinancial": true, "isReminder": true, "name": null, "senderRegex": null, "bodyRegex": null}
        """.trimIndent()
        val r = AiBatchResult.parseBatch(items(1), raw)[0]!!
        assertTrue(r.isFinancial)
        assertTrue(r.isReminder)
        assertNull(r.bodyRegex)
    }

    @Test fun `isReminder defaults to false when absent`() {
        val raw = """{"isFinancial": true, "name": "A", "senderRegex": null, "fields": {"amount": "AMOUNT"}}"""
        val r = AiBatchResult.parseBatch(items(1), raw)[0]!!
        assertEquals(false, r.isReminder)
    }

    @Test fun `valid ISO currency code is parsed`() {
        val raw = """{"isFinancial": true, "name": "A", "senderRegex": null, "bodyRegex": null, "currency": "USD"}"""
        val r = AiBatchResult.parseBatch(items(1), raw)[0]!!
        assertEquals("USD", r.currency)
    }

    @Test fun `lowercase currency code is normalized to uppercase`() {
        val raw = """{"isFinancial": true, "name": "A", "senderRegex": null, "bodyRegex": null, "currency": "usd"}"""
        val r = AiBatchResult.parseBatch(items(1), raw)[0]!!
        assertEquals("USD", r.currency)
    }

    @Test fun `unrecognized currency code is dropped`() {
        val raw = """{"isFinancial": true, "name": "A", "senderRegex": null, "bodyRegex": null, "currency": "XYZ"}"""
        val r = AiBatchResult.parseBatch(items(1), raw)[0]!!
        assertNull(r.currency)
    }

    @Test fun `currency defaults to null when absent`() {
        val raw = """{"isFinancial": true, "name": "A", "senderRegex": null, "fields": {"amount": "AMOUNT"}}"""
        val r = AiBatchResult.parseBatch(items(1), raw)[0]!!
        assertNull(r.currency)
    }
}
