package online.velozen.spendvault.parser

import online.velozen.spendvault.data.db.TransactionEntity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToLong

/** How often a recurring bill repeats. [periodDays] is nominal; due dates use calendar math. */
enum class BillCadence(val periodDays: Int, val minDays: Int, val maxDays: Int, val graceDays: Int) {
    WEEKLY(7, 5, 9, 4),
    MONTHLY(30, 26, 35, 10),
    QUARTERLY(91, 80, 102, 20),
    HALF_YEARLY(182, 165, 200, 30),
    YEARLY(365, 340, 392, 45);

    /** The next due date after a payment on [paid]. */
    fun next(paid: LocalDate): LocalDate = when (this) {
        WEEKLY -> paid.plusWeeks(1)
        MONTHLY -> paid.plusMonths(1)
        QUARTERLY -> paid.plusMonths(3)
        HALF_YEARLY -> paid.plusMonths(6)
        YEARLY -> paid.plusYears(1)
    }

    /** Converts one charge of [amountMinor] to its monthly equivalent. */
    fun monthlyEquivalent(amountMinor: Long): Long = when (this) {
        WEEKLY -> (amountMinor * 52.0 / 12.0).roundToLong()
        MONTHLY -> amountMinor
        QUARTERLY -> amountMinor / 3
        HALF_YEARLY -> amountMinor / 6
        YEARLY -> amountMinor / 12
    }

    companion object {
        fun parse(value: String?): BillCadence = entries.firstOrNull { it.name == value } ?: MONTHLY
    }
}

/** What a bill is, from merchant keywords / category. Drives how strict detection is. */
enum class BillKind(val icon: String, val label: String) {
    SUBSCRIPTION("📺", "Subscription"),
    RENT("🏠", "Rent"),
    UTILITY("💡", "Utility"),
    INSURANCE("🛡️", "Insurance"),
    LOAN("🏦", "EMI / Loan"),
    OTHER("🔁", "Recurring");

    companion object {
        fun parse(value: String?): BillKind = entries.firstOrNull { it.name == value } ?: OTHER
    }
}

/**
 * Lifecycle of a bill relative to now. Only [ACTIVE] bills get reminders: once a payment is
 * missed past the grace window the bill is [OVERDUE], and after that [STOPPED] (cancelled,
 * moved house, switched provider…) — SpendLens stops nagging about it.
 */
enum class BillStatus { ACTIVE, OVERDUE, STOPPED }

/** A recurring bill/subscription inferred from transaction history. */
data class DetectedBill(
    /** Stable identity across rescans: normalised merchant + cadence (+ #n for a 2nd series). */
    val seriesKey: String,
    val counterparty: String,
    /** Latest charge amount (the current price — tracks price hikes). */
    val typicalAmountMinor: Long,
    /** False for variable-amount bills such as electricity; the amount is then a median. */
    val fixedAmount: Boolean,
    val kind: BillKind,
    val cadence: BillCadence,
    val dayOfMonth: Int,
    val categoryId: Long?,
    val firstPaidAt: Long,
    val lastPaidAt: Long,
    val occurrences: Int,
)

/**
 * Infers recurring bills (subscriptions, rent, Wi-Fi, insurance, EMIs…) from debit history.
 *
 * A merchant only counts when it is charged **a consistent amount on a regular cadence**:
 *  1. Charges are grouped by normalised merchant; generic counterparties ("UPI", "ATM",
 *     account masks…) and card-bill payments are ignored.
 *  2. Within a merchant, charges are clustered by amount (±5%, so ₹599 and ₹649 are different
 *     series); a later cluster that continues an earlier one on schedule is merged (price hike).
 *     Utilities may vary in amount.
 *  3. A series must hit a known cadence (weekly / monthly / quarterly / half-yearly / yearly)
 *     on ≥75% of its gaps, with enough occurrences for that cadence.
 *  4. For merchants not recognised as a bill, the series must dominate the merchant's activity:
 *     a ₹299 food order that happens to repeat among dozens of other orders is not a bill.
 *
 * Pure / unit-testable — no Android deps.
 */
object BillDetector {

    fun detect(
        debits: List<TransactionEntity>,
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
        categoryNames: Map<Long, String> = emptyMap(),
        /** Series whose last payment is older than this are dropped entirely. */
        forgetAfterDays: Int = 400,
    ): List<DetectedBill> {
        val forgetCutoff = now - forgetAfterDays * DAY_MS
        val usable = debits.filter {
            it.direction == "DEBIT" && !it.isDuplicate && !it.excludedFromExpense &&
                it.cardPaymentKey == null && !it.channel.equals("ATM", ignoreCase = true) &&
                amountOf(it) >= MIN_AMOUNT_MINOR && it.occurredAt <= now
        }
        val out = mutableListOf<DetectedBill>()
        usable.groupBy { normalizeMerchant(it.counterparty) }
            .filterKeys { it.isNotEmpty() && !isGeneric(it) }
            .forEach { (key, group) ->
                val sorted = group.sortedBy { it.occurredAt }
                val kind = classify(key, sorted, categoryNames)
                val series = buildSeries(sorted, kind, zone)
                    .filter { it.lastPaidAt >= forgetCutoff }
                    .filter { kind != BillKind.OTHER || dominates(it, sorted) }
                    .sortedByDescending { it.occurrences }
                series.forEachIndexed { i, s ->
                    val seriesKey = "$key|${s.cadence.name}" + if (i == 0) "" else "#${i + 1}"
                    out += s.copy(seriesKey = seriesKey)
                }
            }
        return out.sortedByDescending { it.lastPaidAt }
    }

    // ---- status / due-date math ------------------------------------------------------------

    /** Next due date: one cadence after the last payment. */
    fun nextDueDate(lastPaidAt: Long, cadence: BillCadence, zone: ZoneId = ZoneId.systemDefault()): LocalDate =
        cadence.next(Instant.ofEpochMilli(lastPaidAt).atZone(zone).toLocalDate())

    fun daysUntilDue(lastPaidAt: Long, cadence: BillCadence, now: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return ChronoUnit.DAYS.between(today, nextDueDate(lastPaidAt, cadence, zone))
    }

    fun statusOf(lastPaidAt: Long, cadence: BillCadence, now: Long, zone: ZoneId = ZoneId.systemDefault()): BillStatus {
        val days = daysUntilDue(lastPaidAt, cadence, now, zone)
        return when {
            days >= 0 -> BillStatus.ACTIVE
            -days <= cadence.graceDays -> BillStatus.OVERDUE
            else -> BillStatus.STOPPED
        }
    }

    // ---- series building -------------------------------------------------------------------

    private fun buildSeries(sorted: List<TransactionEntity>, kind: BillKind, zone: ZoneId): List<DetectedBill> {
        val clusters: List<List<TransactionEntity>> = if (kind == BillKind.UTILITY) {
            // Utility bills vary month to month; treat the merchant as one series.
            listOf(sorted)
        } else {
            mergeContinuations(clusterByAmount(sorted))
        }
        return clusters.mapNotNull { evaluate(it, kind, zone) }
    }

    /** Groups charges whose amounts are within ±5% (min ₹5) of the cluster's first amount. */
    private fun clusterByAmount(sorted: List<TransactionEntity>): List<List<TransactionEntity>> {
        val byAmount = sorted.sortedBy { amountOf(it) }
        val clusters = mutableListOf<MutableList<TransactionEntity>>()
        for (t in byAmount) {
            val last = clusters.lastOrNull()
            if (last != null && closeAmount(amountOf(last.first()), amountOf(t))) last += t
            else clusters += mutableListOf(t)
        }
        return clusters.map { c -> c.sortedBy { it.occurredAt } }
    }

    /**
     * Joins clusters that continue one another in time — e.g. ₹649 Jan–Jun then ₹799 Jul–Dec
     * (a price change) — when the gap between them fits the cadence of the earlier one.
     */
    private fun mergeContinuations(clusters: List<List<TransactionEntity>>): List<List<TransactionEntity>> {
        val pending = clusters.filter { it.size >= 2 }.sortedBy { it.first().occurredAt }.toMutableList()
        val singles = clusters.filter { it.size < 2 }
        val merged = mutableListOf<List<TransactionEntity>>()
        while (pending.isNotEmpty()) {
            var cur = pending.removeAt(0)
            var joined = true
            while (joined) {
                joined = false
                val cadence = cadenceOf(dedupe(cur)) ?: break
                val idx = pending.indexOfFirst { next ->
                    val gap = days(cur.last().occurredAt, next.first().occurredAt)
                    next.first().occurredAt > cur.last().occurredAt &&
                        gap in cadence.minDays.toDouble()..cadence.maxDays.toDouble() &&
                        cadenceOf(dedupe(next)).let { it == null || it == cadence } &&
                        amountOf(next.first()) <= amountOf(cur.last()) * 2 &&
                        amountOf(next.first()) * 2 >= amountOf(cur.last())
                }
                if (idx >= 0) {
                    cur = cur + pending.removeAt(idx)
                    joined = true
                }
            }
            merged += cur
        }
        return merged + singles
    }

    private fun evaluate(cluster: List<TransactionEntity>, kind: BillKind, zone: ZoneId): DetectedBill? {
        val points = dedupe(cluster)
        if (points.size < 2) return null
        val cadence = cadenceOf(points) ?: return null
        val intervals = points.zipWithNext { a, b -> days(a.occurredAt, b.occurredAt) }

        // ≥75% of gaps must land on the cadence (a single missed month — 2× gap — counts too,
        // since bank SMS do get lost), and the majority must be exact single-period gaps.
        val single = intervals.count { fits(it, cadence, 1) }
        val double = intervals.count { fits(it, cadence, 2) }
        if (single + double < intervals.size * 0.75) return null
        if (single < intervals.size / 2.0) return null

        val known = kind != BillKind.OTHER
        val amounts = points.map { amountOf(it) }
        val fixed = amounts.all { closeAmount(amounts.last(), it) } ||
            spread(amounts.takeLast(3)) <= 0.05
        // Only utilities (electricity, gas, postpaid…) may vary; everything else must be a fixed
        // amount — that is what separates a bill from a habit.
        if (!fixed && kind != BillKind.UTILITY) return null
        if (!fixed && spread(amounts) > 1.5) return null

        val minCount = when (cadence) {
            BillCadence.WEEKLY -> 5
            BillCadence.MONTHLY -> if (known && fixed) 2 else 3
            BillCadence.QUARTERLY -> if (known) 2 else 3
            BillCadence.HALF_YEARLY, BillCadence.YEARLY -> if (known) 2 else Int.MAX_VALUE
        }
        if (points.size < minCount) return null

        val latest = points.last()
        val amount = if (fixed) amountOf(latest) else median(amounts.takeLast(6))
        val day = median(points.map { Instant.ofEpochMilli(it.occurredAt).atZone(zone).dayOfMonth.toLong() })
            .toInt().coerceIn(1, 31)
        val category = cluster.mapNotNull { it.categoryId }
            .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key

        return DetectedBill(
            seriesKey = "",
            counterparty = latest.counterparty.trim(),
            typicalAmountMinor = amount,
            fixedAmount = fixed,
            kind = kind,
            cadence = cadence,
            dayOfMonth = day,
            categoryId = category,
            firstPaidAt = points.first().occurredAt,
            lastPaidAt = latest.occurredAt,
            occurrences = points.size,
        )
    }

    /**
     * A non-bill merchant's series must be most of what that merchant charges while the series
     * runs. Stops a coincidentally regular ₹250 among dozens of food orders becoming a "bill".
     */
    private fun dominates(bill: DetectedBill, merchantTxns: List<TransactionEntity>): Boolean {
        val within = merchantTxns.count { it.occurredAt in bill.firstPaidAt..bill.lastPaidAt }
        val others = within - bill.occurrences
        return others <= max(1, bill.occurrences / 2)
    }

    /** Collapses retries / double SMS: charges within 3 days of the previous kept one. */
    private fun dedupe(cluster: List<TransactionEntity>): List<TransactionEntity> {
        val out = mutableListOf<TransactionEntity>()
        for (t in cluster.sortedBy { it.occurredAt }) {
            val prev = out.lastOrNull()
            if (prev == null || days(prev.occurredAt, t.occurredAt) > 3.0) out += t
        }
        return out
    }

    private fun cadenceOf(points: List<TransactionEntity>): BillCadence? {
        if (points.size < 2) return null
        val intervals = points.zipWithNext { a, b -> days(a.occurredAt, b.occurredAt) }
        val med = intervals.sorted()[intervals.size / 2]
        return BillCadence.entries.firstOrNull { med in it.minDays.toDouble()..it.maxDays.toDouble() }
    }

    private fun fits(gap: Double, cadence: BillCadence, k: Int): Boolean =
        gap in (cadence.minDays * k).toDouble()..(cadence.maxDays * k).toDouble()

    // ---- merchant normalisation / classification -------------------------------------------

    /** Lower-cases, drops VPA handles, reference numbers and punctuation. */
    fun normalizeMerchant(raw: String): String {
        var s = raw.lowercase().trim()
        s = s.substringBefore('@')
        s = s.replace(Regex("^(upi|imps|neft|rtgs|pos|ach|nach|ecs|si|bil|billpay|vps|mmt)[\\s/:\\-]+"), "")
        s = s.replace(Regex("[^a-z0-9 ]"), " ")
        s = s.split(Regex("\\s+")).filter { tok ->
            tok.isNotEmpty() && !(tok.count(Char::isDigit) >= 4) && tok !in NOISE_TOKENS
        }.joinToString(" ")
        return s.trim()
    }

    private fun isGeneric(key: String): Boolean =
        key.length < 3 || key in GENERIC || key.all { it.isDigit() || it == ' ' || it == 'x' }

    fun classify(key: String, txns: List<TransactionEntity>, categoryNames: Map<Long, String>): BillKind {
        KEYWORDS.forEach { (kind, words) -> if (words.any { w -> containsWord(key, w) }) return kind }
        val cat = txns.mapNotNull { it.categoryId }.groupingBy { it }.eachCount()
            .maxByOrNull { it.value }?.key?.let { categoryNames[it] }?.lowercase().orEmpty()
        return when {
            "subscription" in cat || "ott" in cat -> BillKind.SUBSCRIPTION
            "rent" in cat -> BillKind.RENT
            "insurance" in cat -> BillKind.INSURANCE
            "emi" in cat || "loan" in cat -> BillKind.LOAN
            "utilit" in cat -> BillKind.UTILITY
            else -> BillKind.OTHER
        }
    }

    private fun containsWord(haystack: String, word: String): Boolean =
        if (' ' in word || word.length > 5) word in haystack
        else Regex("\\b${Regex.escape(word)}\\b").containsMatchIn(haystack)

    // ---- helpers ---------------------------------------------------------------------------

    private fun amountOf(t: TransactionEntity): Long = t.amountBaseMinor.takeIf { it > 0 } ?: t.amountMinor

    private fun closeAmount(a: Long, b: Long): Boolean = abs(a - b) <= max(500L, (max(a, b) * 0.05).toLong())

    private fun spread(values: List<Long>): Double {
        if (values.isEmpty()) return 0.0
        val med = median(values).toDouble().coerceAtLeast(1.0)
        return (values.max() - values.min()) / med
    }

    private fun median(values: List<Long>): Long = values.sorted()[values.size / 2]

    private fun days(from: Long, to: Long): Double = (to - from) / DAY_MS.toDouble()

    private const val DAY_MS = 24L * 60 * 60 * 1000
    /** ₹20 — ignores ₹1 mandate verifications and tiny repeat purchases. */
    private const val MIN_AMOUNT_MINOR = 2_000L

    private val NOISE_TOKENS = setOf(
        "upi", "pvt", "ltd", "limited", "private", "india", "in", "co", "the", "payment", "payments",
        "txn", "ref", "to", "paid", "debit", "autopay", "mandate", "recurring",
    )

    private val GENERIC = setOf(
        "unknown", "upi", "atm", "cash", "transfer", "neft", "imps", "rtgs", "card", "pos",
        "debit card", "credit card", "online", "merchant", "self", "a c", "account", "bank",
        "net banking", "netbanking", "upi lite", "wallet", "paytm", "phonepe", "gpay", "google pay",
        "amazon pay", "bharatpe", "razorpay", "cashfree", "payu", "billdesk", "ccavenue",
    )

    private val KEYWORDS: List<Pair<BillKind, List<String>>> = listOf(
        BillKind.SUBSCRIPTION to listOf(
            "netflix", "spotify", "hotstar", "disney", "prime video", "primevideo", "amazon prime",
            "youtube", "google one", "googleone", "apple com", "itunes", "icloud", "sonyliv", "zee5",
            "jiocinema", "jiohotstar", "audible", "kindle", "linkedin", "microsoft", "office 365",
            "adobe", "canva", "openai", "chatgpt", "anthropic", "claude", "notion", "dropbox",
            "github", "gaana", "wynk", "jiosaavn", "swiggy one", "zomato gold", "cult fit", "cultfit",
            "gym", "fitness", "playstation", "xbox", "steam", "apple music", "mubi", "aha", "sunnxt",
        ),
        BillKind.RENT to listOf(
            "rent", "nobroker", "nestaway", "landlord", "maintenance", "society", "apartment",
            "housing", "hostel",
        ),
        BillKind.INSURANCE to listOf(
            "insurance", "lic", "hdfc life", "icici pru", "icicipru", "max life", "sbi life",
            "star health", "care health", "niva bupa", "acko", "go digit", "policybazaar", "tata aia",
            "bajaj allianz",
        ),
        BillKind.LOAN to listOf(
            "emi", "loan", "bajaj finance", "bajaj finserv", "home credit", "hdb financial",
            "tata capital", "fullerton", "finance ltd", "lending",
        ),
        BillKind.UTILITY to listOf(
            "electricity", "bescom", "msedcl", "mahadiscom", "tata power", "adani electricity", "bses",
            "torrent power", "tneb", "tangedco", "kseb", "cesc", "uppcl", "pspcl", "power",
            "water", "jal board", "gas", "igl", "mahanagar", "indane", "bharat gas", "bharatgas", "hp gas",
            "postpaid", "prepaid", "recharge", "broadband", "fibernet", "fiber", "fibre", "wifi",
            "airtel", "jio", "vodafone", "vi", "bsnl", "act", "hathway", "excitel", "tata play",
            "tatasky", "dish tv", "dth", "d2h", "sun direct",
        ),
    )
}
