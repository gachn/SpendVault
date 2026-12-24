package online.velozen.spendvault.parser

import online.velozen.spendvault.data.DefaultCategories
import online.velozen.spendvault.data.db.TransactionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class MoneyFlowTest {
    private val t0 = 1_760_000_000_000L
    private val minute = 60_000L
    private val day = 86_400_000L
    private var nextId = 1L

    private fun txn(
        direction: String, amount: Long, account: String, party: String, at: Long = t0, channel: String = "UPI",
        category: Long? = null, excluded: Boolean = false, cardKey: String? = null, verified: Boolean = false,
    ) = TransactionEntity(
        id = nextId, rawSmsId = nextId++, amountMinor = amount, currency = "INR", amountBaseMinor = amount,
        direction = direction, accountKey = account, counterparty = party, occurredAt = at, channel = channel,
        categoryId = category, excludedFromExpense = excluded, cardPaymentKey = cardKey, userVerified = verified,
    )

    private fun link(vararg flows: Pair<TransactionEntity, String>, confirmations: List<String> = emptyList()) =
        MoneyFlowLinker.link(flows.map { FlowInput(it.first, it.second) }, confirmations, OwnIdentity())
            .changed.associateBy { it.id }

    @Test
    fun sameReferenceOnTwoAccountsIsASelfTransfer() {
        val out = txn("DEBIT", 50_000_00, "••••1111", "Asha Rao")
        val back = txn("CREDIT", 50_000_00, "••••2222", "Asha Rao", t0 + minute)
        val changed = link(out to "sent UPI:600000000001", back to "received UPI 600000000001")
        listOf(out, back).forEach {
            assertTrue(changed.getValue(it.id).excludedFromExpense)
            assertEquals(DefaultCategories.TRANSFERS_ID, changed.getValue(it.id).categoryId)
        }
    }

    @Test
    fun accountsWithTheSameEndingArePairedByReferenceOnly() {
        val out = txn("DEBIT", 5_000_00, "••••1222", "Asha")
        val back = txn("CREDIT", 5_000_00, "••••222", "Asha Rao", t0 + minute)
        assertEquals(2, link(out to "sent UPI:600000000001", back to "received UPI 600000000001").size)
        assertTrue(link(out to "sent UPI:600000000001", back to "received UPI 600000000002").isEmpty())
    }

    @Test
    fun sameAmountDaysApartFromOtherPeopleStaysCounted() {
        val out = txn("DEBIT", 500_00, "••••1111", "Test Cafe")
        val back = txn("CREDIT", 500_00, "••••2222", "Ravi Kumar", t0 + day)
        assertTrue(link(out to "UPI:600000000001", back to "UPI:600000000002").isEmpty())
    }

    @Test
    fun creditMatchingASentNeftConfirmationIsTheUsersOwnMoney() {
        val credit = txn("CREDIT", 30_000_00, "••••1111", "ASHA", channel = "NEFT")
        val changed = link(
            credit to "credited Info NEFT-HDFCH00000000001-ASHA",
            confirmations = listOf("HDFC Bank : NEFT money transfer Txn No HDFCH00000000001 for Rs INR 30,000.00 has been credited to ASHA RAO on 01-04-2026"),
        )
        assertTrue(changed.getValue(credit.id).excludedFromExpense)
    }

    @Test
    fun theUsersOwnChoiceIsNeverOverwritten() {
        val out = txn("DEBIT", 50_000_00, "••••1111", "Asha Rao", verified = true)
        val back = txn("CREDIT", 50_000_00, "••••2222", "Asha Rao", t0 + minute)
        assertFalse(link(out to "UPI:600000000001", back to "UPI:600000000001").containsKey(out.id))
    }

    @Test
    fun oneCardPaymentSeenFromBothSidesCountsOnce() {
        val card = "••••9999"
        val rows = listOf(
            txn("DEBIT", 1_000_00, "••••1111", "CRED", cardKey = card),
            txn("CREDIT", 1_000_00, card, "Card payment", t0 + day, cardKey = card),
            txn("DEBIT", 250_00, "••••1111", "CRED", t0 + 2 * day, cardKey = card),
            txn("DEBIT", 700_00, "••••1111", "CRED", t0 + 60 * day, cardKey = card),
        )
        assertEquals(1_250_00L, CardPayments.paidSince(rows, card, t0))
    }

    @Test
    fun cycleChargesSubtractRefundsAndIgnoreBillPayments() {
        val card = "••••9999"
        val rows = listOf(
            txn("DEBIT", 1_000_00, card, "Shop"),
            txn("DEBIT", 300_00, card, "Hidden by user", excluded = true),
            txn("CREDIT", 200_00, card, "Shop"),
            txn("CREDIT", 5_000_00, card, "Card payment", category = DefaultCategories.CARD_PAYMENT_ID, excluded = true),
        )
        assertEquals(1_100_00L, CardPayments.netCharges(rows))
    }

    @Test
    fun cycleRollsForwardWhenStatementsStopArriving() {
        fun at(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val statement = at(2026, 1, 10)
        assertEquals(statement, CardPayments.cycleStart(statement, at(2026, 2, 12), ZoneOffset.UTC))
        assertEquals(at(2026, 4, 10), CardPayments.cycleStart(statement, at(2026, 5, 1), ZoneOffset.UTC))
    }

    @Test
    fun summaryCountsEachMoveOnceAndLeavesLoanPayoutsOut() {
        val transfers = DefaultCategories.TRANSFERS_ID
        val s = MoneyFlowSummary.of(
            listOf(
                txn("DEBIT", 1_000_00, "••••1111", "Asha", category = transfers, excluded = true),
                txn("CREDIT", 1_000_00, "••••2222", "Asha", category = transfers, excluded = true),
                txn("CREDIT", 400_00, "••••2222", "Asha", channel = "NEFT", category = transfers, excluded = true),
                txn("CREDIT", 90_000_00, "••••2222", "Loan payout", channel = "UNKNOWN", category = transfers, excluded = true),
                txn("DEBIT", 250_00, "••••9999", "Shop", channel = "CARD"),
                // A refund is money in, so card and bank spend still add up to the spend total.
                txn("CREDIT", 50_00, "••••9999", "Shop", channel = "CARD"),
                txn("DEBIT", 600_00, "••••1111", "Groww", category = DefaultCategories.INVESTMENT_ID, excluded = true),
            ),
            setOf("••••9999"),
        )
        assertEquals(MoneyFlowSummary(cardSpendMinor = 250_00, movedMinor = 1_400_00, investedMinor = 600_00), s)
    }

    @Test
    fun `a card confirmation days after the bank debit is not a second bill payment`() {
        val day = 86_400_000L
        val debit = txn("DEBIT", 900_00, "••••1111", "Bill app", category = DefaultCategories.CARD_PAYMENT_ID, excluded = true)
        val credit = txn("CREDIT", 900_00, "••••9999", "Card bill payment", channel = "CARD", category = DefaultCategories.CARD_PAYMENT_ID, excluded = true)
            .copy(cardPaymentKey = "••••9999", occurredAt = debit.occurredAt + 5 * day)
        assertEquals(900_00L, MoneyFlowSummary.of(listOf(debit, credit), setOf("••••9999")).cardBillsPaidMinor)
    }
}
