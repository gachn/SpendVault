package online.velozen.spendvault.ui.txn

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.util.Locale

class TxnFormatTest {
    private lateinit var saved: Locale

    @Before fun setUp() { saved = Locale.getDefault(); Locale.setDefault(Locale.US) }
    @After fun tearDown() { Locale.setDefault(saved) }

    @Test fun amount_dropsZeroFraction() {
        assertEquals("₹2,340", TxnFormat.amount(234_000, "INR"))
        assertEquals("₹2,340.50", TxnFormat.amount(234_050, "INR"))
        assertEquals("₹0", TxnFormat.amount(0, null))
        assertEquals("$12", TxnFormat.amount(1_200, "USD"))
    }

    @Test fun shortText_plainWording() {
        assertEquals("₹2,340 debited", TxnFormat.shortText(234_000, "INR", "DEBIT"))
        assertEquals("₹85,000 credited", TxnFormat.shortText(8_500_000, "INR", "CREDIT"))
        assertEquals("₹499 refunded", TxnFormat.shortText(49_900, "INR", "CREDIT", TxnOutcome.REFUND))
        assertEquals("₹499 reversed", TxnFormat.shortText(49_900, "INR", "CREDIT", TxnOutcome.REVERSAL))
        assertEquals("₹499 failed", TxnFormat.shortText(49_900, "INR", "DEBIT", TxnOutcome.FAILED))
        assertNull(TxnFormat.shortText(100, "INR", null))
    }

    @Test fun tone_mapsDirectionAndOutcome() {
        assertEquals(TxnTone.DEBIT, TxnFormat.tone("DEBIT"))
        assertEquals(TxnTone.CREDIT, TxnFormat.tone("CREDIT"))
        assertEquals(TxnTone.NEUTRAL, TxnFormat.tone(null))
        assertEquals(TxnTone.CREDIT, TxnFormat.tone("DEBIT", TxnOutcome.REFUND))
        assertEquals(TxnTone.CREDIT, TxnFormat.tone("DEBIT", TxnOutcome.REVERSAL))
        assertEquals(TxnTone.FAILED, TxnFormat.tone("CREDIT", TxnOutcome.FAILED))
    }

    @Test fun colours_matchSpec() {
        assertEquals(0xFFFF6B6B, TxnFormat.colorArgb(TxnTone.DEBIT))
        assertEquals(0xFF34D399, TxnFormat.colorArgb(TxnTone.CREDIT))
        assertEquals(TxnFormat.COLOR_NEUTRAL, TxnFormat.colorArgb(TxnTone.NEUTRAL))
        assertEquals(TxnFormat.COLOR_FAILED, TxnFormat.colorArgb(TxnTone.FAILED))
    }

    @Test fun signedAmount_andLabel() {
        assertEquals("\u2212 ₹2,340", TxnFormat.signedAmount(234_000, "INR", TxnTone.DEBIT))
        assertEquals("+ ₹85,000", TxnFormat.signedAmount(8_500_000, "INR", TxnTone.CREDIT))
        assertEquals("₹499", TxnFormat.signedAmount(49_900, "INR", TxnTone.FAILED))
        assertEquals("Debited", TxnFormat.label("DEBIT"))
        assertEquals("Credited", TxnFormat.label("CREDIT"))
        assertEquals("Refund", TxnFormat.label("CREDIT", TxnOutcome.REFUND))
        assertEquals("Failed", TxnFormat.label("DEBIT", TxnOutcome.FAILED))
        assertNull(TxnFormat.label(null))
    }

    @Test fun outcomeOf_keywords() {
        assertEquals(TxnOutcome.NORMAL, TxnFormat.outcomeOf("Rs 500 debited from A/c XX1234 to ZOMATO"))
        assertEquals(TxnOutcome.REFUND, TxnFormat.outcomeOf("Refund of Rs 499 from Amazon credited to your a/c"))
        assertEquals(TxnOutcome.REVERSAL, TxnFormat.outcomeOf("Rs 200 reversed to your A/c XX1234"))
        assertEquals(TxnOutcome.FAILED, TxnFormat.outcomeOf("Your txn of Rs 999 has failed. Amount will be refunded"))
        assertEquals(TxnOutcome.FAILED, TxnFormat.outcomeOf("Transaction declined at POS"))
        assertEquals(TxnOutcome.NORMAL, TxnFormat.outcomeOf(null))
    }

    @Test fun displayHelpers() {
        assertNull(TxnFormat.counterparty("Unknown"))
        assertEquals("Swiggy", TxnFormat.counterparty(" Swiggy "))
        assertNull(TxnFormat.accountMask(""))
        assertEquals("UPI", TxnFormat.channelLabel("UPI"))
        assertEquals("Card", TxnFormat.channelLabel("CARD"))
        assertNull(TxnFormat.channelLabel("UNKNOWN"))
    }
}
