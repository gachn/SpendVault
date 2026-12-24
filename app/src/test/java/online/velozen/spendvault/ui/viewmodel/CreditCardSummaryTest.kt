package online.velozen.spendvault.ui.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CreditCardSummaryTest {

    private val day = 24L * 60 * 60 * 1000
    private val now = 1_765_000_000_000L // fixed instant

    private fun card(
        key: String,
        billTotal: Long? = null,
        minDue: Long? = null,
        due: Long? = null,
        paid: Long = 0L,
        available: Long? = null,
        cycleSpend: Long = 0L,
        name: String? = null,
    ) = AccountSummary(
        accountKey = key,
        channel = "CARD",
        isCard = true,
        balanceMinor = available,
        totalDebitMinor = 0,
        totalCreditMinor = 0,
        txnCount = 1,
        lastActivityAt = now,
        transactions = emptyList(),
        billTotalDueMinor = billTotal,
        billMinDueMinor = minDue,
        billDueDate = due,
        detectedBankName = name,
        paidTotalMinor = paid,
        cycleSpendMinor = cycleSpend,
    )

    @Test
    fun tipNamesTheBillDueFirstNotTheBiggest() {
        val cards = listOf(
            card("AXIS XX9999", billTotal = 30_000_00, due = now + 14 * day, name = "Axis Bank"),
            card("HSBC XX1234", billTotal = 50_000_00, due = now - 1, paid = 30_000_00, name = "HSBC"),
        )
        val tip = online.velozen.spendvault.ui.screens.smartInsight(cards, "INR", now)!!.text
        assertTrue(tip, tip.contains("HSBC") && tip.contains("20,000"))
    }

    @Test
    fun dueTomorrowIsNotToday() {
        val zone = java.time.ZoneId.of("Asia/Kolkata")
        fun at(s: String) = java.time.LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()
        val due = at("2026-12-25T00:00")
        fun days(now: String) = online.velozen.spendvault.ui.util.Dates.daysUntil(due, at(now), zone)
        assertEquals(1L, days("2026-12-24T14:00"))
        assertEquals(0L, days("2026-12-25T23:00"))
        assertEquals(-1L, days("2026-12-26T00:30"))
    }

    @Test
    fun partPaymentDoesNotSettleTheBill() {
        val bill = online.velozen.spendvault.data.db.CardBillEntity(
            cardKey = "••••1234", totalDueMinor = 50_000_00, statementAt = now, rawSmsId = 1, updatedAt = now,
        )
        assertFalse(bill.isFullyPaid)
        assertFalse(bill.copy(paidAt = now, paidAmountMinor = 30_000_00).isFullyPaid)
        assertEquals(20_000_00L, bill.copy(paidAt = now, paidAmountMinor = 30_000_00).remainingMinor)
        assertTrue(bill.copy(paidAt = now, paidAmountMinor = 50_000_00).isFullyPaid)
        assertTrue(bill.copy(paidAt = now).isFullyPaid)
    }

    @Test
    fun totalsOutstandingAndPicksEarliestUnpaidDue() {
        val s = CreditCardSummary.from(
            listOf(
                card("HDFC XX4410", billTotal = 18_500_00, minDue = 925_00, due = now + 9 * day),
                card("ICICI XX1234", billTotal = 4_000_00, due = now + 3 * day),
                card("AXIS XX9999", billTotal = 2_000_00, due = now + 1 * day, paid = 2_000_00),
            ),
            now,
        )
        assertEquals(3, s.count)
        assertEquals(22_500_00, s.totalOutstandingMinor)
        // AXIS is paid in full, so the ICICI date is next.
        assertEquals(now + 3 * day, s.nextDueDate)
        // Unpaid cards first, by due date; paid last.
        assertEquals(listOf("ICICI XX1234", "HDFC XX4410", "AXIS XX9999"), s.tiles.map { it.accountKey })
    }

    @Test
    fun paidInFullTileHidesMinDueAndIsNotDueSoon() {
        val t = CreditCardSummary.tileOf(card("X 1111", billTotal = 500_00, minDue = 50_00, due = now + day, paid = 600_00), now)
        assertTrue(t.paidInFull)
        assertEquals(0L, t.outstandingMinor)
        assertNull(t.minDueMinor)
        assertFalse(t.dueSoon)
    }

    @Test
    fun limitIsAvailablePlusUsedAndUtilisationIsTheShareUsed() {
        val t = CreditCardSummary.tileOf(card("HDFC XX4410", billTotal = 18_600_00, available = 41_400_00), now)
        assertEquals(60_000_00L, t.limitMinor)
        assertEquals(0.31f, t.utilisation!!, 0.001f)
        assertEquals("4410", t.mask)
    }

    @Test
    fun noStatementFallsBackToCycleSpendAsEstimate() {
        val t = CreditCardSummary.tileOf(card("SBI CARD", cycleSpend = 1_234_00), now)
        assertEquals(1_234_00L, t.outstandingMinor)
        assertTrue(t.isEstimated)
        assertFalse(t.paidInFull)
        assertNull(t.limitMinor)
        assertNull(t.utilisation)
        assertNull(t.mask)
    }

    @Test
    fun dueSoonOnlyWithinAWeek() {
        assertTrue(CreditCardSummary.tileOf(card("A 0001", billTotal = 100, due = now + 6 * day), now).dueSoon)
        assertFalse(CreditCardSummary.tileOf(card("A 0002", billTotal = 100, due = now + 10 * day), now).dueSoon)
    }

    @Test
    fun pastDueDatesAreNotNextDue() {
        val s = CreditCardSummary.from(listOf(card("A 0001", billTotal = 100, due = now - 5 * day)), now)
        assertNull(s.nextDueDate)
        assertEquals(100L, s.totalOutstandingMinor)
    }

    @Test
    fun emptyCardsGiveEmptySummary() {
        val s = CreditCardSummary.from(emptyList(), now)
        assertEquals(0, s.count)
        assertEquals(0L, s.totalOutstandingMinor)
        assertNull(s.nextDueDate)
    }

    @Test
    fun newChargesShowAsUnbilledAndUseUpTheLimit() {
        val tile = CreditCardSummary.tileOf(
            card("HDFC XX4410", billTotal = 1_000_00, available = 8_000_00, cycleSpend = 1_000_00), now,
        )
        assertEquals(1_000_00L, tile.outstandingMinor)
        assertEquals(1_000_00L, tile.unbilledMinor)
        assertEquals(10_000_00L, tile.limitMinor)
    }
}
