package online.velozen.spendvault.ai

import online.velozen.spendvault.data.db.RawSmsEntity
import online.velozen.spendvault.privacy.OutboundCategory
import online.velozen.spendvault.privacy.SmsCorpus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The AI call sites only ever send masked, category-checked text (SPEC §5.7). */
class OutboundPromptTest {

    private val digitRun = Regex("""\d{4,}""")
    private val placeholder = Regex("""\{[A-Z]+(?:_\d+)?}""")

    private fun raw(id: Long, sender: String, body: String) = RawSmsEntity(
        id = id, sender = sender, body = body, receivedAt = 0L, contentHash = "h$id", status = "PENDING_AI",
    )

    @Test fun `pattern prompt instructions add no placeholders beyond the sms own`() {
        val sms = SmsCorpus.generate(perTemplate = 1).take(20).mapIndexed { i, s -> raw(i.toLong(), s.sender, s.body) }
        val prepared = PromptGenerator.prepare(sms)
        val payload = prepared.payload!!
        val sent = prepared.items.filterNotNull()
        val expected = sent.flatMap { m -> placeholder.findAll(m.text).map { it.value }.toList() }.toSet()
        val inPrompt = placeholder.findAll(payload.text).map { it.value }.toSet()
        // The instruction text explains {AMOUNT} etc., so it may only mention token types the SMS use.
        assertTrue("unexpected: ${inPrompt - expected}", (inPrompt - expected).all { it.removeSurrounding("{", "}").none(Char::isDigit) })
        assertNull(digitRun.find(payload.text))
    }

    @Test fun `personal and otp messages are refused before the prompt`() {
        val personal = raw(1, "+919876543210", "Hey, sent you Rs 500 for dinner, check your account")
        val otp = raw(2, "VM-HDFCBK", "123456 is your OTP for txn of Rs 2,000 at AMAZON. Do not share.")
        val bank = raw(3, "VM-HDFCBK", "Rs.1,250.00 debited from A/c XX4821 on 05-Mar-24 to SWIGGY.")
        val prepared = PromptGenerator.prepare(listOf(personal, otp, bank))
        assertNull(prepared.items[0])
        assertNull(prepared.items[1])
        assertNotNull(prepared.items[2])
        val text = prepared.payload!!.text
        assertFalse(text.contains("dinner"))
        assertFalse(text.contains("123456"))
        assertFalse(text.contains("4821"))
    }

    @Test fun `nothing sendable yields no payload`() {
        val p = PromptGenerator.prepare(listOf(raw(1, "+919876543210", "Rs 500 paid, thanks")))
        assertNull(p.payload)
        assertEquals(PromptGenerator.NOTHING_SENDABLE, PromptGenerator.generate(listOf(raw(1, "9876543210", "hi"))))
    }

    @Test fun `gate category hint for personal always wins`() {
        assertEquals(
            OutboundCategory.PERSONAL,
            AiOutboundGate.categorize("VM-HDFCBK", "Rs 500 debited", OutboundCategory.PERSONAL),
        )
        assertNull(AiOutboundGate.mask("VM-HDFCBK", "Rs 500 debited", OutboundCategory.SPAM))
    }

    @Test fun `data prompts mask identifiers in names`() {
        val p = MerchantConsolidation.buildPrompt(listOf("SWIGGY", "UPI-rahul@okaxis", "AMZN 99887766"))
        assertFalse(p.text.contains("rahul@okaxis"))
        assertNull(digitRun.find(p.text))
        assertTrue(p.text.contains("SWIGGY"))
        // The reply is restored on the device so aliases match stored names exactly.
        val tokens = placeholder.findAll(p.text).map { it.value }.toList()
        assertTrue(tokens.isNotEmpty())
        assertTrue(p.restore(tokens.joinToString(" ")).contains("rahul@okaxis"))
    }
}
