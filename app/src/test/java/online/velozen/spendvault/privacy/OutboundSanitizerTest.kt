package online.velozen.spendvault.privacy

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OutboundSanitizerTest {

    private val corpus = SmsCorpus.generate()
    private val digitRun = Regex("""\d{4,}""")

    private fun mask(s: SmsCorpus.Sample, names: Collection<String> = emptyList()): MaskedSms =
        OutboundSanitizer.maskSmsOrNull(s.body, s.sender, OutboundCategory.FINANCIAL, names)
            ?: error("financial SMS refused")

    private fun nameParts(name: String) = name.split(' ').filter { it.length >= 3 }

    @Test fun `corpus has at least 100 messages covering every template`() {
        assertTrue(corpus.size >= 100)
        assertEquals(SmsCorpus.TEMPLATE_COUNT, corpus.map { it.template }.distinct().size)
    }

    @Test fun `no digit run of 4 or more survives masking`() {
        val leaks = corpus.mapNotNull { s ->
            val m = mask(s)
            digitRun.find(m.text)?.let { "T${s.template}: '${it.value}' in ${m.text}" }
        }
        assertTrue(leaks.joinToString("\n"), leaks.isEmpty())
    }

    @Test fun `no person name survives masking, without a contact list`() {
        val leaks = corpus.flatMap { s ->
            val m = mask(s)
            s.names.flatMap(::nameParts)
                .filter { Regex("(?i)(?<![A-Za-z])${Regex.escape(it)}(?![A-Za-z])").containsMatchIn(m.text) }
                .map { "T${s.template}: '$it' in ${m.text}" }
        }
        assertTrue(leaks.joinToString("\n"), leaks.isEmpty())
    }

    @Test fun `no contact name survives masking when contacts are supplied`() {
        val leaks = corpus.flatMap { s ->
            val m = mask(s, SmsCorpus.NAMES)
            s.names.flatMap(::nameParts)
                .filter { m.text.contains(it, ignoreCase = true) }
                .map { "T${s.template}: '$it' in ${m.text}" }
        }
        assertTrue(leaks.joinToString("\n"), leaks.isEmpty())
    }

    @Test fun `unmask restores the original message exactly`() {
        for (s in corpus) {
            val m = mask(s)
            assertEquals("T${s.template}", s.body, m.unmasker.restore(m.text))
        }
    }

    @Test fun `token positions point at the original values`() {
        for (s in corpus) {
            val m = mask(s)
            for (t in m.tokens) {
                assertEquals(s.body.substring(t.sourceStart, t.sourceEnd), m.unmasker.value(t.id))
                assertEquals(t.placeholder, m.text.substring(t.maskedStart, t.maskedEnd))
            }
        }
    }

    @Test fun `amount and account fields round trip through the field map`() {
        val failures = corpus.mapNotNull { s ->
            val m = mask(s)
            val fields = PatternTemplate.from(m).fieldMap
            val filled = m.unmasker.fill(fields)
            when {
                filled["amount"] != s.amount -> "T${s.template}: amount ${filled["amount"]} != ${s.amount} :: ${m.text}"
                s.accountDigits != null && filled["account"]?.endsWith(s.accountDigits) != true ->
                    "T${s.template}: account ${filled["account"]} !~ ${s.accountDigits} :: ${m.text}"
                else -> null
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun `regex built from the template extracts the real amount`() {
        val failures = corpus.mapNotNull { s ->
            val m = mask(s)
            val regex = PatternTemplate.from(m).toBodyRegex()
            val match = Regex(regex).find(s.body)
            when {
                match == null -> "T${s.template}: no match :: $regex"
                match.groups["amount"]?.value != s.amount -> "T${s.template}: amount ${match.groups["amount"]?.value} != ${s.amount}"
                else -> null
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun `regex from one message matches another message of the same template`() {
        val byTemplate = corpus.groupBy { it.template }
        val misses = byTemplate.mapNotNull { (t, samples) ->
            val masked = mask(samples[0])
            val regex = Regex(PatternTemplate.from(masked).toBodyRegex())
            val other = samples[1]
            val m = regex.find(other.body)
            if (m?.groups?.get("amount")?.value == other.amount) null
            else "T$t: ${masked.text}\n    vs ${other.body}\n    got ${m?.groups?.get("amount")?.value}"
        }
        // Templates are allowed to vary (e.g. a merchant line with no cue word stays literal),
        // but most should generalise.
        assertTrue(misses.joinToString("\n"), misses.size <= 4)
    }

    @Test fun `masking is deterministic`() {
        val s = corpus.first()
        assertEquals(mask(s).text, mask(s).text)
    }

    @Test fun `personal, otp, spam and unknown messages are refused`() {
        for (c in listOf(OutboundCategory.PERSONAL, OutboundCategory.OTP, OutboundCategory.SPAM, OutboundCategory.UNKNOWN)) {
            val r = OutboundSanitizer.maskSms("Hi, see you at 5", "+919876543210", c)
            assertTrue(c.name, r is OutboundSanitizer.SmsResult.Refused)
            assertNull(OutboundSanitizer.maskSmsOrNull("x", "y", c))
        }
        assertFalse(OutboundSanitizer.isSendable(OutboundCategory.PROMOTIONAL))
        assertTrue(OutboundSanitizer.isSendable(OutboundCategory.FINANCIAL))
    }

    @Test fun `typed tokens appear for the main fields`() {
        val m = OutboundSanitizer.maskSmsOrNull(
            "Rs.1,250.00 debited from A/c XX4321 on 05-12-24 to RAHUL SHARMA. UPI Ref 412345678901. Avl Bal Rs.10,500.00",
            "VM-HDFCBK-S",
            OutboundCategory.FINANCIAL,
        )!!
        assertEquals(
            "Rs.{AMOUNT} debited from A/c {ACCT} on {DATE} to {NAME}. UPI Ref {REF}. Avl Bal Rs.{BAL}",
            m.text,
        )
        assertEquals("HDFCBK", m.senderId)
        assertEquals("1,250.00", m.unmasker.value("{AMOUNT}"))
    }

    @Test fun `emails, upi ids, phones and otps are masked`() {
        val m = OutboundSanitizer.maskSmsOrNull(
            "OTP 482913 for Rs 99 to shop.owner@okaxis. Help: help@bank.co.in or 9876543210",
            "VM-BANK",
            OutboundCategory.FINANCIAL,
        )!!
        assertEquals("OTP {OTP} for Rs {AMOUNT} to {UPI}. Help: {EMAIL} or {PHONE}", m.text)
    }

    @Test fun `payload data segments mask identifiers but keep amounts and merchants`() {
        val p = OutboundSanitizer.prompt(OutboundPurpose.AI_MERCHANT_CONSOLIDATION) {
            instruction("Group these merchants:\n")
            data("1. SWIGGY STORE 12345\n2. Zomato\nTotal ₹12,500.00 on 2024-12-05, contact a@b.com")
        }
        assertTrue(p.text, p.text.contains("SWIGGY STORE {NUM}"))
        assertTrue(p.text, p.text.contains("₹12,500.00"))
        assertTrue(p.text, p.text.contains("2024-12-05"))
        assertTrue(p.text, p.text.contains("{EMAIL}"))
        assertEquals("SWIGGY STORE 12345", p.restore("SWIGGY STORE {NUM}"))
    }

    @Test fun `payload carries masked sms verbatim`() {
        val sms = mask(corpus.first())
        val p = OutboundSanitizer.prompt(OutboundPurpose.AI_PATTERN_LEARN) {
            instruction("Classify:\n")
            sms(sms)
        }
        assertTrue(p.text.endsWith(sms.text))
        assertEquals(listOf(sms), p.smsItems)
        assertNull(digitRun.find(p.text))
    }

    @Test fun `ai field map overrides defaults only with known tokens`() {
        val m = OutboundSanitizer.maskSmsOrNull(
            "Rs 500 debited from A/c XX1234 to SWIGGY and Rs 20 fee. Avl Bal Rs 1000",
            "VM-X",
            OutboundCategory.FINANCIAL,
        )!!
        val t = PatternTemplate.from(m, mapOf("amount" to "{AMOUNT_2}", "party" to "NAME_9", "bogus" to "AMOUNT"))
        assertEquals("AMOUNT_2", t.fieldMap["amount"])
        assertEquals("MERCHANT", t.fieldMap["party"])
        assertNull(t.fieldMap["bogus"])
        assertEquals("20", m.unmasker.fill(t.fieldMap)["amount"])
    }

    @Test fun `template json is upload-safe`() {
        for (s in corpus) {
            val json = PatternTemplate.from(mask(s)).toJson()
            assertNull("T${s.template}: $json", digitRun.find(json))
            val o = JSONObject(json)
            assertNotNull(o.getString("template"))
            assertNotNull(o.getJSONObject("fields"))
        }
    }

    @Test fun `echoed template rejects identifying text`() {
        assertNull(PatternTemplate.fromEcho("VM-X", "Rs 500 to 9876543210", null))
        assertNull(PatternTemplate.fromEcho("VM-X", "paid to a@okaxis {AMOUNT}", null))
        val t = PatternTemplate.fromEcho("VM-HDFCBK-S", "Rs.{AMOUNT} debited from A/c {ACCT} to {NAME}.", null)!!
        val m = Regex(t.toBodyRegex()).find("Rs.250.00 debited from A/c XX9876 to RAHUL.")!!
        assertEquals("250.00", m.groups["amount"]?.value)
        assertEquals("XX9876", m.groups["account"]?.value)
        assertEquals("RAHUL", m.groups["party"]?.value)
        assertEquals("debited", m.groups["dir"]?.value)
        assertEquals("Rs.", m.groups["curr"]?.value)
    }
}
