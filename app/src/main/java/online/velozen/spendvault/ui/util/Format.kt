package online.velozen.spendvault.ui.util

import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

object Money {
    fun format(amountMinor: Long, currency: String): String {
        val symbol = when (currency) {
            "INR" -> "₹"; "USD" -> "$"; "EUR" -> "€"; "GBP" -> "£"; "JPY", "CNY" -> "¥"
            "AUD", "CAD", "SGD", "HKD", "NZD" -> "$"; "KRW" -> "₩"; "THB" -> "฿"
            else -> "$currency "
        }
        if (currency == "INR") return symbol + lakhGrouped(amountMinor)
        return symbol + String.format(Locale.getDefault(), "%,.2f", amountMinor / 100.0)
    }

    /** [format] rounded to whole units, for headlines and tiles: "₹1,25,033". */
    fun whole(amountMinor: Long, currency: String): String {
        val abs = kotlin.math.abs(amountMinor)
        val rounded = (abs + 50) / 100 * 100
        return format(if (amountMinor < 0) -rounded else rounded, currency).dropLast(3)
    }

    /** Indian digit grouping: 12503301 paise is "1,25,033.01". */
    private fun lakhGrouped(amountMinor: Long): String {
        val abs = kotlin.math.abs(amountMinor)
        val whole = (abs / 100).toString()
        val head = whole.dropLast(3).reversed().chunked(2).joinToString(",").reversed()
        val grouped = if (head.isEmpty()) whole else "$head,${whole.takeLast(3)}"
        val paise = (abs % 100).toString().padStart(2, '0')
        return "${if (amountMinor < 0) "-" else ""}$grouped.$paise"
    }

    fun compact(amountMinor: Long, currency: String): String {
        val symbol = when (currency) { "INR" -> "₹"; "USD" -> "$"; "EUR" -> "€"; "GBP" -> "£"; else -> "" }
        val v = amountMinor / 100.0
        return symbol + when {
            v >= 10_000_000 -> String.format(Locale.getDefault(), "%.1fCr", v / 10_000_000)
            v >= 100_000 -> String.format(Locale.getDefault(), "%.1fL", v / 100_000)
            v >= 1_000 -> String.format(Locale.getDefault(), "%.1fK", v / 1_000)
            else -> String.format(Locale.getDefault(), "%.0f", v)
        }
    }

    /** "Indian Rupee" for "INR" — falls back to the bare code if the platform doesn't recognise it. */
    fun currencyName(code: String): String =
        runCatching { java.util.Currency.getInstance(code).getDisplayName(Locale.getDefault()) }.getOrDefault(code)
}

object Dates {
    /** Calendar days from today to [due]: 0 today, 1 tomorrow, negative once past. */
    fun daysUntil(due: Long, now: Long = System.currentTimeMillis(), zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): Long {
        fun day(at: Long) = java.time.Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        return java.time.temporal.ChronoUnit.DAYS.between(day(now), day(due))
    }

    /** "1st", "2nd", "3rd", "11th", "21st" for a day of the month. */
    fun ordinal(day: Int): String = day.toString() + when {
        day in 11..13 -> "th"
        day % 10 == 1 -> "st"
        day % 10 == 2 -> "nd"
        day % 10 == 3 -> "rd"
        else -> "th"
    }

    private val zone: ZoneId = ZoneId.systemDefault()
    private val dayFmt = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
    private val fullDateFmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault())
    private val dateTimeFmt = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", Locale.getDefault())
    private val monthFmt = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())
    private val shortMonthFmt = DateTimeFormatter.ofPattern("MMM", Locale.getDefault())

    /** [from, to] epoch-millis bounds of the current calendar month. */
    fun currentMonth(): Pair<Long, Long> {
        val now = java.time.LocalDate.now(zone)
        val start = now.with(TemporalAdjusters.firstDayOfMonth()).atStartOfDay(zone).toInstant().toEpochMilli()
        val end = now.with(TemporalAdjusters.lastDayOfMonth()).atTime(23, 59, 59).atZone(zone).toInstant().toEpochMilli()
        return start to end
    }

    fun monthLabel(epoch: Long = System.currentTimeMillis()): String =
        Instant.ofEpochMilli(epoch).atZone(zone).format(monthFmt)

    /** Epoch-millis of Jan 1 (start of day) of the current year. */
    fun yearStart(): Long =
        java.time.LocalDate.now(zone).withDayOfYear(1).atStartOfDay(zone).toInstant().toEpochMilli()

    /** [from, to) epoch-millis bounds of [ym] (start inclusive, next-month start exclusive). */
    fun monthRange(ym: YearMonth): Pair<Long, Long> {
        val start = ym.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val end = ym.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return start to end
    }

    /** "June 2026" for a given [YearMonth]. */
    fun label(ym: YearMonth): String = ym.atDay(1).atStartOfDay(zone).format(monthFmt)

    /** "June" for a given [YearMonth]. */
    fun monthName(ym: YearMonth): String = ym.format(DateTimeFormatter.ofPattern("MMMM", Locale.getDefault()))

    /** Last [count] months, newest first, ending with the current month. */
    fun recentMonths(count: Int = 12): List<YearMonth> {
        val now = YearMonth.now(zone)
        return (0 until count).map { now.minusMonths(it.toLong()) }
    }

    /** The [YearMonth] an epoch-millis instant falls in (device zone). */
    fun monthOf(epoch: Long): YearMonth = YearMonth.from(Instant.ofEpochMilli(epoch).atZone(zone))

    /** Short month label e.g. "Jun" for charts/axes. */
    fun shortMonth(ym: YearMonth): String = ym.format(shortMonthFmt)

    fun day(epoch: Long): String = Instant.ofEpochMilli(epoch).atZone(zone).format(dayFmt)
    fun date(epoch: Long): String = Instant.ofEpochMilli(epoch).atZone(zone).format(fullDateFmt)
    fun dateTime(epoch: Long): String = Instant.ofEpochMilli(epoch).atZone(zone).format(dateTimeFmt)
}
