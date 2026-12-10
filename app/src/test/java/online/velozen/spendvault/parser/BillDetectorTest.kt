package online.velozen.spendvault.parser

import online.velozen.spendvault.data.db.TransactionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

class BillDetectorTest {

    private val utc: ZoneId = ZoneOffset.UTC

    private fun epoch(date: LocalDate): Long = date.atStartOfDay(utc).toInstant().toEpochMilli()

    private fun debit(
        party: String,
        date: LocalDate,
        amountMinor: Long,
        categoryId: Long? = null,
        cardPaymentKey: String? = null,
    ) = TransactionEntity(
        rawSmsId = 0,
        amountMinor = amountMinor,
        currency = "INR",
        amountBaseMinor = amountMinor,
        direction = "DEBIT",
        accountKey = "XX1234",
        counterparty = party,
        occurredAt = epoch(date),
        channel = "UPI",
        categoryId = categoryId,
        cardPaymentKey = cardPaymentKey,
    )

    /** One charge per month on [day], [months] months ending at [last]. */
    private fun monthly(party: String, last: LocalDate, months: Int, amount: Long, day: Int = last.dayOfMonth) =
        (months - 1 downTo 0).map { debit(party, last.minusMonths(it.toLong()).withDayOfMonth(day), amount) }

    private fun detect(txns: List<TransactionEntity>, today: LocalDate) =
        BillDetector.detect(txns, now = epoch(today), zone = utc)

    @Test
    fun `detects a fixed monthly subscription`() {
        val bills = detect(monthly("Netflix", LocalDate.of(2024, 4, 15), 4, 64900), LocalDate.of(2024, 4, 20))
        assertEquals(1, bills.size)
        val bill = bills.single()
        assertEquals("Netflix", bill.counterparty)
        assertEquals(64900L, bill.typicalAmountMinor)
        assertEquals(BillCadence.MONTHLY, bill.cadence)
        assertEquals(BillKind.SUBSCRIPTION, bill.kind)
        assertTrue(bill.fixedAmount)
        assertEquals(15, bill.dayOfMonth)
    }

    @Test
    fun `detects rent and wifi paid to unknown names when amount is fixed`() {
        val txns = monthly("Ramesh Kumar", LocalDate.of(2024, 6, 1), 6, 2_500_000) +
            monthly("Acme Broadband", LocalDate.of(2024, 6, 7), 5, 58_900)
        val bills = detect(txns, LocalDate.of(2024, 6, 10)).associateBy { it.counterparty }
        assertEquals(setOf("Ramesh Kumar", "Acme Broadband"), bills.keys)
        assertEquals(BillKind.OTHER, bills.getValue("Ramesh Kumar").kind)
        assertEquals(BillKind.UTILITY, bills.getValue("Acme Broadband").kind)
    }

    @Test
    fun `ignores frequent merchants with varying amounts`() {
        // Food orders every few days, random amounts — the old detector called this a bill.
        val start = LocalDate.of(2024, 1, 1)
        val txns = (0 until 60).map { i -> debit("Swiggy", start.plusDays(i * 3L), 20_000L + (i * 3_731L) % 40_000) }
        assertTrue(detect(txns, LocalDate.of(2024, 7, 1)).isEmpty())
    }

    @Test
    fun `ignores a coincidentally regular amount drowned in other charges`() {
        val start = LocalDate.of(2024, 1, 1)
        val noise = (0 until 50).map { i -> debit("BigBazaar", start.plusDays(i * 3L + 1), 50_000L + i * 1_117L) }
        val repeat = monthly("BigBazaar", LocalDate.of(2024, 5, 10), 5, 29_900)
        assertTrue(detect(noise + repeat, LocalDate.of(2024, 5, 20)).isEmpty())
    }

    @Test
    fun `ignores irregular same-amount payments`() {
        val dates = listOf(
            LocalDate.of(2024, 1, 3), LocalDate.of(2024, 1, 20), LocalDate.of(2024, 3, 9),
            LocalDate.of(2024, 3, 14), LocalDate.of(2024, 5, 30),
        )
        val txns = dates.map { debit("Chai Point", it, 50_000) }
        assertTrue(detect(txns, LocalDate.of(2024, 6, 1)).isEmpty())
    }

    @Test
    fun `ignores generic counterparties, card payments and tiny charges`() {
        val last = LocalDate.of(2024, 6, 5)
        val txns = monthly("UPI", last, 6, 100_000) +
            monthly("ATM", last, 6, 500_000) +
            (5 downTo 0).map { debit("HDFC Credit Card", last.minusMonths(it.toLong()), 1_200_000, cardPaymentKey = "••••1234") } +
            monthly("Mandate Verify", last, 6, 100)
        assertTrue(detect(txns, LocalDate.of(2024, 6, 10)).isEmpty())
    }

    @Test
    fun `two monthly payments are not enough for an unknown merchant`() {
        assertTrue(detect(monthly("Some Shop", LocalDate.of(2024, 5, 2), 2, 99_900), LocalDate.of(2024, 5, 5)).isEmpty())
        // …but are for a known subscription.
        assertEquals(1, detect(monthly("Spotify", LocalDate.of(2024, 5, 2), 2, 11_900), LocalDate.of(2024, 5, 5)).size)
    }

    @Test
    fun `price hike continues the same series`() {
        val txns = monthly("Netflix", LocalDate.of(2024, 3, 15), 3, 64_900) +
            monthly("Netflix", LocalDate.of(2024, 6, 15), 3, 79_900)
        val bill = detect(txns, LocalDate.of(2024, 6, 20)).single()
        assertEquals(79_900L, bill.typicalAmountMinor)
        assertEquals(6, bill.occurrences)
    }

    @Test
    fun `utility bills may vary in amount`() {
        val amounts = listOf(180_000L, 240_000L, 310_000L, 270_000L, 190_000L)
        val txns = amounts.mapIndexed { i, a -> debit("BESCOM", LocalDate.of(2024, 1 + i, 8), a) }
        val bill = detect(txns, LocalDate.of(2024, 5, 20)).single()
        assertEquals(BillKind.UTILITY, bill.kind)
        assertFalse(bill.fixedAmount)
    }

    @Test
    fun `tolerates one missing month`() {
        val txns = listOf(1, 2, 3, 5, 6).map { m -> debit("Gold's Gym", LocalDate.of(2024, m, 4), 150_000) }
        assertEquals(1, detect(txns, LocalDate.of(2024, 6, 10)).size)
    }

    @Test
    fun `detects yearly insurance premium`() {
        val txns = listOf(2022, 2023, 2024).map { y -> debit("LIC of India", LocalDate.of(y, 3, 28), 2_450_000) }
        val bill = detect(txns, LocalDate.of(2024, 4, 1)).single()
        assertEquals(BillCadence.YEARLY, bill.cadence)
        assertEquals(BillKind.INSURANCE, bill.kind)
    }

    @Test
    fun `normalises VPA handles and reference numbers`() {
        assertEquals("netflix", BillDetector.normalizeMerchant("netflix@icici"))
        assertEquals("netflix", BillDetector.normalizeMerchant("UPI-NETFLIX-882736451"))
        assertEquals(BillDetector.normalizeMerchant("ACT Fibernet Pvt Ltd"), BillDetector.normalizeMerchant("act fibernet"))
    }

    // ---- status -----------------------------------------------------------------------------

    @Test
    fun `status moves from active to overdue to stopped`() {
        val lastPaid = epoch(LocalDate.of(2024, 3, 15))
        fun status(d: LocalDate) = BillDetector.statusOf(lastPaid, BillCadence.MONTHLY, epoch(d), utc)
        assertEquals(BillStatus.ACTIVE, status(LocalDate.of(2024, 4, 10)))
        assertEquals(BillStatus.ACTIVE, status(LocalDate.of(2024, 4, 15)))
        assertEquals(BillStatus.OVERDUE, status(LocalDate.of(2024, 4, 20)))
        assertEquals(BillStatus.STOPPED, status(LocalDate.of(2024, 5, 1)))
    }

    @Test
    fun `cancelled subscription is still detected but reported stopped`() {
        val bill = detect(monthly("Hotstar", LocalDate.of(2024, 2, 10), 6, 29_900), LocalDate.of(2024, 6, 1)).single()
        assertEquals(
            BillStatus.STOPPED,
            BillDetector.statusOf(bill.lastPaidAt, bill.cadence, epoch(LocalDate.of(2024, 6, 1)), utc),
        )
    }

    @Test
    fun `long-gone series are forgotten`() {
        assertTrue(detect(monthly("OldGym", LocalDate.of(2022, 3, 5), 6, 200_000), LocalDate.of(2024, 6, 1)).isEmpty())
    }

    @Test
    fun `next due date and days until due`() {
        val lastPaid = epoch(LocalDate.of(2024, 1, 31))
        assertEquals(LocalDate.of(2024, 2, 29), BillDetector.nextDueDate(lastPaid, BillCadence.MONTHLY, utc))
        assertEquals(3L, BillDetector.daysUntilDue(lastPaid, BillCadence.MONTHLY, epoch(LocalDate.of(2024, 2, 26)), utc))
    }

    @Test
    fun `monthly equivalent per cadence`() {
        assertEquals(1200L, BillCadence.MONTHLY.monthlyEquivalent(1200))
        assertEquals(100L, BillCadence.YEARLY.monthlyEquivalent(1200))
        assertEquals(400L, BillCadence.QUARTERLY.monthlyEquivalent(1200))
    }
}
