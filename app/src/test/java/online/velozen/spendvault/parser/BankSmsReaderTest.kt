package online.velozen.spendvault.parser

import online.velozen.spendvault.parser.model.TxnDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** All messages are made up; they only follow the banks' layouts. */
class BankSmsReaderTest {

    private fun read(body: String): BankRead = BankSmsReader.read(body).also { assertNotNull(body, it) }!!

    @Test
    fun readsPayeeAndReferenceOfUpiDebit() {
        val r = read("ICICI Bank Acct XX111 debited for Rs 1,250.50 on 02-Jan-26; TEST CAFE credited. UPI:600000000001. Call 18000000 for dispute. SMS BLOCK 111 to 9200000000.")
        assertEquals(SmsKind.BANK, r.kind)
        assertEquals(1_250_50L, r.amountMinor)
        assertEquals("TEST CAFE", r.party)
        assertEquals("600000000001", r.reference)
        assertEquals("••••111", r.accountKey)
    }

    @Test
    fun readsBothAccountsOfSbiTransfer() {
        val r = read("Your Ac Xx2222 debited Rs.7,000.00 for transfer to Asha Ac Xx3333 dt 02.01.26 Ref SBIN300000000001. If not done by you, call 1800000000. YONO SBI")
        assertEquals(TxnDirection.DEBIT, r.direction)
        assertEquals("••••2222", r.accountKey)
        assertEquals("••••3333", r.otherAccount)
        assertEquals("SBIN300000000001", r.reference)
    }

    @Test
    fun readsHdfcImpsDestination() {
        val r = read("IMPS INR 40,000.00\nsent from HDFC Bank A/c XX4444 on 27-11-25\nTo A/c xxxxxxxx5555\nRef-500000000001\nNot you?Call 18000000")
        assertEquals(40_000_00L, r.amountMinor)
        assertEquals("••••5555", r.otherAccount)
    }

    @Test
    fun cardPaymentReceivedIsACreditToTheCard() {
        val r = read("Payment of Rs 5,000.00 has been received towards your credit card ending 6666 on 02-Jan-26.")
        assertEquals(SmsKind.CARD_PAYMENT_IN, r.kind)
        assertEquals(TxnDirection.CREDIT, r.direction)
        assertEquals("••••6666", r.accountKey)
    }

    @Test
    fun readsNewerIciciUpiWording() {
        val out = read("ICICI Bank Savings Account XX111 is debited for Rs 900.00 on 02-Jan-26 at 08:51:38 for payment to TEST CAFE from UPI App. UPI Ref. No.: 600000000002. Call 18000000 for dispute.")
        assertEquals(TxnDirection.DEBIT, out.direction)
        assertEquals("TEST CAFE", out.party)
        assertEquals("600000000002", out.reference)

        val received = read("ICICI Bank Savings Account XX111 is credited with Rs 500.00 on 02-Jan-26 at 08:58:15 for payment received from ASHA RAO via UPI App. UPI Ref. No.: 600000000003.")
        assertEquals(TxnDirection.CREDIT, received.direction)
        assertEquals("ASHA RAO", received.party)
        assertEquals("600000000003", received.reference)
    }

    @Test
    fun readsUnionBankMobileTransfer() {
        val r = read("Union Bank of India A/c*2222 Dr Rs500.00 on 02-01-26 08:58 by MB 600000000003 Fv.ASHA, Bal Rs1000.00 Not U?Call 18000000/SMS BLOCK 2222 to 9000000000")
        assertEquals(500_00L, r.amountMinor)
        assertEquals("••••2222", r.accountKey)
        assertEquals("ASHA", r.party)
        assertEquals("600000000003", r.reference)
    }

    @Test
    fun messagesThatMoveNoMoneyAreNotTransactions() {
        listOf(
            "ICICI Bank Credit Card XX7777 Statement is sent to ab****@example.com. Total of Rs 1,000.00 or minimum of Rs 100.00 is due by 15-APR-26.",
            "Statement for your Axis Bank Credit Card XX7777 of INR 2000.50 has been generated with due date 07-09-25.",
            "Transaction of INR 450.00 is declined on ICICI Bank Credit Card XX7777 due to Invalid Expiry Date.",
            "Transaction Declined!\nRs.900 TEST SHOP on HDFC Credit Card x7777.\nReason: Online disabled.",
            "Your last payment attempt of Rs. 349.00 on Nov 23, 2026 09:53:55 PM for Jio number 9000000000 was unsuccessful. Please try again.",
            "HSBC Credit Card payment request of INR 5000.00 received on 02-JAN-26 for card ending with 7777. Confirmation will be shared once posted. For help, call 18000000.",
            "HDFC Bank : NEFT money transfer Txn No HDFCH00000000001 for Rs INR 30,000.00 has been credited to ASHA RAO on 01-04-2026 at 09:03:19",
        ).forEach { assertEquals(it, SmsKind.NOT_A_TRANSACTION, read(it).kind) }
    }

    @Test
    fun investmentAndCardPayeesDoNotOverlap() {
        assertTrue(InvestmentPayee.matches("ZERODH"))
        assertTrue(InvestmentPayee.matches("INDmoney"))
        assertFalse(InvestmentPayee.matches("INDmoney Credit"))
        assertTrue(CardBillPayee.matches("INDmoney Credit"))
        assertTrue(CardBillPayee.matches("CRED"))
        assertFalse(CardBillPayee.matches("Credence Foods"))
    }
}
