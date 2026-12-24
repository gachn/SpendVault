package online.velozen.spendvault.replay

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import online.velozen.spendvault.parser.model.SmsMessage
import org.junit.Assert.assertEquals
import org.junit.Test

/** Re-reading stored history must not lose or invent money. Messages are made up. */
class RefreshHistoryTest {
    private val t0 = 1_767_000_000_000L

    private fun upi(ref: String) =
        "ICICI Bank Acct XX111 debited for Rs 750.00 on 02-Jan-26; TEST CAFE credited. UPI:$ref. Call 18000000 for dispute."

    private fun live(finance: InMemoryFinance) = finance.txns.values.count { !it.isDuplicate }

    private fun importThenRefresh(vararg bodies: String): InMemoryFinance {
        val finance = InMemoryFinance()
        runBlocking {
            finance.seed()
            bodies.forEachIndexed { i, body ->
                finance.processor.process(SmsMessage("AD-ICICIT-S", body, t0 - i * 30_000L))
            }
            finance.processor.linkMoneyFlows()
            repeat(2) { finance.processor.refreshHistory() }
        }
        return finance
    }

    @Test
    fun purchaseAlertedTwiceStaysCountedOnce() {
        val finance = importThenRefresh(upi("600000000001"), upi("600000000001") + " ")
        assertEquals(2, finance.txns.size)
        assertEquals(1, live(finance))
    }

    @Test
    fun lateNeftConfirmationTurnsIncomeIntoATransfer() {
        val finance = InMemoryFinance()
        runBlocking {
            finance.seed()
            finance.processor.processAndLink(
                SmsMessage("AD-ICICIT-S", "ICICI Bank Account XX111 credited:Rs. 30,000.00 on 01-Apr-26. Info NEFT-HDFCH00000000001-ASHA. Available Balance is Rs. 40,000.00.", t0),
            )
            assertEquals(false, finance.txns.values.single().excludedFromExpense)
            finance.processor.processAndLink(
                SmsMessage("CP-HDFCBK-S", "HDFC Bank : NEFT money transfer Txn No HDFCH00000000001 for Rs INR 30,000.00 has been credited to ASHA RAO on 01-04-2026 at 09:03:19", t0 + 60_000),
            )
        }
        assertEquals(true, finance.txns.values.single().excludedFromExpense)
    }

    @Test
    fun rowTheUserEditedKeepsItsChoicesButLosesBankWording() {
        val finance = InMemoryFinance()
        runBlocking {
            finance.seed()
            finance.processor.process(SmsMessage("AD-ICICIT-S", upi("600000000001"), t0))
            val row = finance.txns.values.single()
            finance.txns[row.id] = row.copy(counterparty = "Asha Rao From UPI App", userVerified = true, excludedFromExpense = true, categoryId = null)
            finance.processor.refreshHistory()
        }
        val left = finance.txns.values.single()
        assertEquals("Asha Rao", left.counterparty)
        assertEquals(true, left.excludedFromExpense)
        assertEquals(null, left.categoryId)
    }

    @Test
    fun oneMessageStoredTwiceIsMergedAndNotFlagged() {
        val finance = InMemoryFinance()
        runBlocking {
            finance.seed()
            finance.processor.process(SmsMessage("AD-ICICIT-S", upi("600000000001"), t0))
            val first = finance.txns.values.single()
            finance.txns[first.id] = first.copy(dupGroupId = "grp-${first.id}", counterparty = "Old name")
            finance.txns[900L] = first.copy(id = 900L, dupGroupId = "grp-${first.id}", isDuplicate = true)
            finance.processor.refreshHistory()
            val left = finance.txns.values.single()
            assertEquals(first.id, left.id)
            assertEquals(null, left.dupGroupId)
            assertEquals(false, left.isDuplicate)
            assertEquals(first.counterparty, left.counterparty)
        }
    }

    @Test
    fun syncDuringLiveArrivalRecordsThePaymentOnce() {
        val finance = InMemoryFinance()
        runBlocking {
            finance.seed()
            withContext(Dispatchers.Default) {
                repeat(40) { i ->
                    launch { finance.processor.process(SmsMessage("AD-ICICIT-S", upi("60000000%04d".format(i)), t0 + i * 600_000L)) }
                    launch { finance.processor.resumeStranded() }
                }
            }
        }
        assertEquals(40, finance.txns.size)
    }

    @Test
    fun twoPaymentsWithTheirOwnReferencesBothCount() {
        assertEquals(2, live(importThenRefresh(upi("600000000001"), upi("600000000002"))))
    }
}
