package online.velozen.spendvault.ui.util

import online.velozen.spendvault.data.db.TransactionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

class SpendCurveTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val april = YearMonth.of(2026, 4)
    private var nextId = 1L

    private fun txn(day: LocalDate, rupees: Long, direction: String = "DEBIT", hour: Int = 12) = TransactionEntity(
        id = nextId, rawSmsId = nextId++, amountMinor = rupees * 100, currency = "INR", amountBaseMinor = rupees * 100,
        direction = direction, accountKey = "••••1111", counterparty = "Test Shop",
        occurredAt = day.atTime(hour, 30).atZone(zone).toInstant().toEpochMilli(), channel = "UPI",
    )

    private fun curve(vararg t: TransactionEntity, today: LocalDate) = SpendCurve.of(t.toList(), april, today, zone)

    @Test fun `a finished month has a point for every day and ends at the spend total`() {
        val c = curve(
            txn(april.atDay(1), 100, hour = 0), txn(april.atDay(3), 50), txn(april.atDay(30), 25, hour = 23),
            today = LocalDate.of(2026, 5, 9),
        )
        assertEquals(30, c.size)
        assertEquals(listOf(100_00L, 100_00L, 150_00L), c.take(3))
        assertEquals(175_00L, c.last())
    }

    @Test fun `only counted spending is added`() {
        val day = april.atDay(2)
        val c = curve(
            txn(day, 10), txn(day, 500, "CREDIT"), txn(day, 700).copy(excludedFromExpense = true),
            txn(day, 10).copy(isDuplicate = true), txn(LocalDate.of(2026, 3, 31), 900),
            today = april.atDay(2),
        )
        assertEquals(listOf(0L, 10_00L), c)
    }

    @Test fun `the current month stops today and a future one is empty`() {
        assertEquals(12, curve(today = april.atDay(12)).size)
        assertTrue(curve(today = LocalDate.of(2026, 3, 20)).isEmpty())
    }

    @Test fun `comparison uses the same day of the month before`() {
        assertEquals(-20L, SpendCurve.aheadBy(listOf(10, 30), listOf(40, 50, 90)))
        // 31 days against 28: the shorter month's last day stands in.
        assertEquals(5L, SpendCurve.aheadBy(List(31) { 105L }, List(28) { 100L }))
        assertNull(SpendCurve.aheadBy(listOf(10), listOf(0, 0)))
        assertNull(SpendCurve.aheadBy(emptyList(), listOf(5)))
    }
}
