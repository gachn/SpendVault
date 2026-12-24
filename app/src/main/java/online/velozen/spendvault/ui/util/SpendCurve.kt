package online.velozen.spendvault.ui.util

import online.velozen.spendvault.data.db.TransactionEntity
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** Running spend through a month, one point per day. Counts the same rows as the spend total. */
object SpendCurve {
    /**
     * Total spent by the end of each day of [month], in base-currency minor units. The current
     * month stops at [today]; a future month is empty.
     */
    fun of(
        txns: List<TransactionEntity>,
        month: YearMonth,
        today: LocalDate = LocalDate.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<Long> {
        val days = when {
            month < YearMonth.from(today) -> month.lengthOfMonth()
            month == YearMonth.from(today) -> today.dayOfMonth
            else -> 0
        }
        val perDay = LongArray(month.lengthOfMonth())
        txns.forEach { t ->
            if (t.isDuplicate || t.excludedFromExpense || t.direction != "DEBIT") return@forEach
            val date = Instant.ofEpochMilli(t.occurredAt).atZone(zone).toLocalDate()
            if (YearMonth.from(date) == month) perDay[date.dayOfMonth - 1] += t.amountBaseMinor
        }
        var sum = 0L
        return perDay.take(days).map { sum += it; sum }
    }

    /** How much more (positive) or less was spent than by the same day of the month before. */
    fun aheadBy(current: List<Long>, previous: List<Long>): Long? {
        if (current.isEmpty() || previous.isEmpty() || previous.last() == 0L) return null
        return current.last() - previous[minOf(current.size, previous.size) - 1]
    }
}
