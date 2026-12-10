package online.velozen.spendvault.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.regex.Pattern

class SenderPatternTest {

    private fun matches(regex: String, sender: String) = Regex(regex).containsMatchIn(sender)

    @Test
    fun `DLT sender matches every header of the same key`() {
        val r = SenderPattern.forSender("VM-HDFCBK")!!
        assertEquals("HDFCBK", r.key)
        for (s in listOf("VM-HDFCBK", "JD-HDFCBK-S", "AX-HDFCBK-T", "HDFCBK", "hdfcbk", "HDFCBK-S")) {
            assertTrue(s, matches(r.regex, s))
        }
        for (s in listOf("VM-HDFCBKX", "VM-XHDFCBK", "VM-ICICIB", "VM-HDFCBK-X", "ABC-HDFCBK", "HDFC")) {
            assertFalse(s, matches(r.regex, s))
        }
    }

    @Test
    fun `phone and short-code senders keep exact match`() {
        val phone = SenderPattern.forSender("+919876543210")!!
        assertNull(phone.key)
        assertEquals(Pattern.quote("+919876543210"), phone.regex)
        assertNull(SenderPattern.forSender("56767")!!.key)
        assertNull(SenderPattern.forSender("  "))
    }

    @Test
    fun `odd alphanumeric sender is not widened`() {
        val r = SenderPattern.forSender("Paytm Bank")!!
        assertNull(r.key)
        assertTrue(matches(r.regex, "Paytm Bank"))
    }

    @Test
    fun `legacy quoted sender widens to key regex`() {
        val w = SenderPattern.widenLegacy(Pattern.quote("VM-HDFCBK"))!!
        assertEquals("HDFCBK", w.key)
        assertTrue(matches(w.regex, "JD-HDFCBK-S"))
        assertNull(SenderPattern.widenLegacy(Pattern.quote("+919876543210")))
        assertNull(SenderPattern.widenLegacy("(?i)HDFC"))
    }
}
