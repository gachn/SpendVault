package online.velozen.spendvault.inbox

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters

/**
 * Last day an offer is valid, read from its text ("valid till 24 Dec", "ends tonight", "20-24 Dec").
 * Only dates tied to an expiry word count: "Sale starts 24 Dec" has no expiry. Pure Kotlin.
 */
internal object OfferExpiry {

    private data class Found(val start: Int, val end: Int, val date: LocalDate)

    /** [text] is one line, at most a few SMS long; relative words are resolved from [receivedOn]. */
    fun find(text: String, receivedOn: LocalDate): LocalDate? {
        for (m in cue.findAll(text)) {
            val word = m.value.lowercase()
            if (packBefore.containsMatchIn(text.substring(maxOf(0, m.range.first - 40), m.range.first))) continue
            if (word == "by" && !deadlineVerb.containsMatchIn(text.substring(maxOf(0, m.range.first - 40), m.range.first))) continue
            val from = m.range.last + 1
            val window = text.substring(from, sentenceEnd(text, from))
            // "by", "before" and "up to" mean a date only when the date follows at once.
            val found = inWindow(window, receivedOn, maxGap = if (word in adjacentCues) 6 else 25) ?: continue
            // "Before 24 Dec": the 24th itself is too late. "Before midnight" is still today.
            return if (word == "before" && found != receivedOn) found.minusDays(1) else found
        }
        return when {
            todayOnly.containsMatchIn(text) -> receivedOn
            thisWeekend.containsMatchIn(text) -> receivedOn.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
            else -> nextHoursOrDays.find(text)?.let { plus(receivedOn, it) }
        }
    }

    private fun inWindow(window: String, receivedOn: LocalDate, maxGap: Int): LocalDate? {
        val dates = dates(window, receivedOn)
        val first = dates.firstOrNull()?.takeIf { it.start <= maxGap }
        if (first != null) {
            val second = dates.getOrNull(1)
            val isRange = second != null && rangeLink.matches(window.substring(first.end, second.start))
            val gap = window.substring(0, first.start)
            return when {
                isRange -> maxOf(first.date, second!!.date)
                // "Valid from 24 Dec" is a start, unless the gap holds the first day of a range.
                startWord.containsMatchIn(gap) && !dayBefore.containsMatchIn(gap) -> null
                else -> first.date
            }
        }
        relative.find(window)?.takeIf { it.range.first <= maxGap }?.let {
            return if (it.value.equals("tomorrow", ignoreCase = true)) receivedOn.plusDays(1) else receivedOn
        }
        weekday.find(window)?.let { m ->
            val day = DayOfWeek.entries.first { it.name.startsWith(m.groupValues[1].take(3).uppercase()) }
            return receivedOn.with(TemporalAdjusters.nextOrSame(day))
        }
        return duration.find(window)?.let { plus(receivedOn, it) }
    }

    /** "2 days" / "48 hours" after [from]; part days round down so the offer is not over-promised. */
    private fun plus(from: LocalDate, m: MatchResult): LocalDate {
        val n = m.groupValues[1].toLong()
        return from.plusDays(if (m.groupValues[2].startsWith("h", ignoreCase = true)) n / 24 else n)
    }

    private fun sentenceEnd(text: String, from: Int): Int {
        for (i in from until minOf(text.length, from + 70)) {
            val c = text[i]
            if (c == '!' || c == '?' || (c == '.' && text.getOrNull(i + 1) == ' ')) return i
        }
        return minOf(text.length, from + 70)
    }

    // ---- Dates ----

    private fun dates(window: String, receivedOn: LocalDate): List<Found> {
        val all = ArrayList<Found>()
        fun add(m: MatchResult, date: LocalDate?) {
            if (date != null) all += Found(m.range.first, m.range.last + 1, date)
        }
        iso.findAll(window).forEach { m ->
            add(m, date(m.groupValues[1], m.groupValues[2].toInt(), m.groupValues[3].toInt(), receivedOn))
        }
        dayMonth.findAll(window).forEach { m ->
            add(m, date(m.groupValues[3], month(m.groupValues[2]), m.groupValues[1].toInt(), receivedOn))
        }
        monthDay.findAll(window).forEach { m ->
            add(m, date(m.groupValues[3], month(m.groupValues[1]), m.groupValues[2].toInt(), receivedOn))
        }
        numeric.findAll(window).forEach { m ->
            val year = m.groupValues[4]
            // Without a year only "24/12" reads as a date; "5-10" and "10.5" are other things.
            if (year.isNotEmpty() || m.groupValues[2] == "/") {
                add(m, date(year, m.groupValues[3].toInt(), m.groupValues[1].toInt(), receivedOn))
            }
        }
        val kept = ArrayList<Found>()
        all.sortedBy { it.start }.forEach { f -> if (kept.isEmpty() || f.start >= kept.last().end) kept += f }
        return kept
    }

    private fun date(year: String, month: Int, day: Int, receivedOn: LocalDate): LocalDate? {
        if (month !in 1..12) return null
        fun of(y: Int) = if (YearMonth.of(y, month).isValidDay(day)) LocalDate.of(y, month, day) else null
        val y = year.toIntOrNull()?.let { if (it < 100) 2000 + it else it }
        // "24 Dec 10 AM": a number that cannot be the year is something else.
        if (y != null && y in receivedOn.year - 1..receivedOn.year + 3) return of(y)
        if (year.length == 4) return null
        // No year: the first such day from the receive date on, so "5 Jan" in late December is next
        // year. A week of slack keeps an SMS delivered late from jumping a year ahead.
        val earliest = receivedOn.minusDays(LATE_DELIVERY_DAYS)
        return (receivedOn.year - 1..receivedOn.year + 1).firstNotNullOfOrNull { c -> of(c)?.takeIf { !it.isBefore(earliest) } }
    }

    private fun month(name: String): Int = months.indexOf(name.take(3).lowercase()) + 1

    private const val LATE_DELIVERY_DAYS = 7L
    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    private const val CI = "(?i)"
    private const val MONTH = "(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|" +
        "sept?(?:ember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)"

    private val iso = Regex("(?<!\\d)(20\\d{2})-(\\d{2})-(\\d{2})(?!\\d)")
    private val dayMonth = Regex(
        "$CI(?<!\\d)(\\d{1,2}) ?(?:st|nd|rd|th)?[ .,'/-]{0,2}(?:of )?$MONTH(?![a-z])" +
            "(?:[ .,'/-]{0,3}(\\d{4}|\\d{2})(?![\\d:%]| ?[ap]m))?",
    )
    private val monthDay = Regex(
        "$CI(?<![a-z])$MONTH\\.? ?(\\d{1,2})(?:st|nd|rd|th)?(?![\\d:%])(?:,? ?(\\d{4})(?!\\d))?",
    )
    private val numeric = Regex("(?<![\\d/.-])(\\d{1,2})([/.-])(\\d{1,2})(?:\\2(\\d{4}|\\d{2}))?(?![\\d/%]|[.-]\\d)")

    private val cue = Regex(
        "$CI\\b(?:till|until|upto|up to|ends?|ending|expires?|expiring|expiry|last da(?:te|y)|before|by|valid)\\b",
    )
    private val adjacentCues = setOf("by", "before", "upto", "up to")
    private val deadlineVerb = Regex("$CI\\b(?:recharge|apply|order|book|shop|redeem|use|register|claim|buy|avail)\\b")
    /** A plan's own validity is not the offer's: "your pack expires on 24 Dec". */
    private val packBefore = Regex("$CI\\b(?:plan|pack|policy|subscription|membership|validity)\\b[^.!?]{0,16}$")
    private val startWord = Regex("$CI\\b(?:from|between|start\\w{0,4}|begin\\w{0,5}|next)\\b")
    private val dayBefore = Regex("$CI\\d{1,2} ?(?:st|nd|rd|th)? ?(?:to|-|–|and|&|till) ?$")
    private val rangeLink = Regex("$CI ?(?:to|-|–|till|until|and|&) ?")
    private val relative = Regex("$CI\\b(?:today|tonight|midnight|tomorrow)\\b")
    private val weekday = Regex(
        "$CI^ ?(?:on |this |coming |this coming )?(mon|tue|wed|thu|fri|sat|sun)(?:s|nes|r|rs|ur)?(?:day)?\\b",
    )
    private val duration = Regex("$CI^ ?in (?:the )?(?:next |just |only )?(\\d{1,3}) ?(hours?|hrs?|days?)\\b")
    private val todayOnly = Regex("$CI\\b(?:(?:today|tonight) only|only (?:for )?(?:today|tonight)|last day)\\b")
    private val thisWeekend = Regex("$CI\\bthis weekend\\b")
    private val nextHoursOrDays = Regex(
        "$CI\\b(?:offer|sale|deal|valid|code)\\b[^.!?]{0,30}\\bnext (\\d{1,3}) ?(hours?|hrs?|days?)\\b",
    )
}
