package online.velozen.spendvault.ai

import online.velozen.spendvault.data.db.CategoryEntity
import online.velozen.spendvault.data.db.TransactionEntity
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AnomalyDetectorTest {

    private fun makeTxn(
        id: Long,
        counterparty: String,
        amountMinor: Long = 50000,
        categoryId: Long? = 1L,
        daysAgo: Int = 0
    ): TransactionEntity {
        val now = System.currentTimeMillis()
        val occurredAt = now - (daysAgo.toLong() * 24 * 60 * 60 * 1000)
        return TransactionEntity(
            id = id,
            rawSmsId = null,
            amountMinor = amountMinor,
            amountBaseMinor = amountMinor,
            currency = "INR",
            direction = "DEBIT",
            accountKey = "Card1",
            counterparty = counterparty,
            occurredAt = occurredAt,
            channel = "SMS",
            categoryId = categoryId,
        )
    }

    @Test
    fun scoreAnomaly_newMerchant() {
        val txn = makeTxn(10, "UnknownMerchant", 50000, 1)
        val historical = listOf(
            makeTxn(1, "Swiggy", 50000, 1, 10),
            makeTxn(2, "Swiggy", 55000, 1, 5),
            makeTxn(3, "Zomato", 45000, 1, 3),
        )
        val categories = listOf(CategoryEntity(1, "Food", "🍽️", 0xFF0000L))

        val score = AnomalyDetector.scoreAnomaly(txn, historical, categories)
        assertNotNull(score)
        assertTrue(score.score > 0.2f) // New merchant should be flagged
    }

    @Test
    fun scoreAnomaly_amountSpike() {
        val txn = makeTxn(10, "Swiggy", 500000, 1) // 10x normal
        val historical = listOf(
            makeTxn(1, "Swiggy", 50000, 1, 10),
            makeTxn(2, "Swiggy", 55000, 1, 5),
            makeTxn(3, "Swiggy", 45000, 1, 3),
        )
        val categories = listOf(CategoryEntity(1, "Food", "🍽️", 0xFF0000L))

        val score = AnomalyDetector.scoreAnomaly(txn, historical, categories)
        assertNotNull(score)
        assertTrue(score.severity == "HIGH" || score.severity == "MEDIUM")
    }

    @Test
    fun scoreAnomaly_normalTransaction() {
        val txn = makeTxn(10, "Swiggy", 50000, 1)
        val historical = listOf(
            makeTxn(1, "Swiggy", 50000, 1, 10),
            makeTxn(2, "Swiggy", 55000, 1, 5),
            makeTxn(3, "Swiggy", 45000, 1, 3),
        )
        val categories = listOf(CategoryEntity(1, "Food", "🍽️", 0xFF0000L))

        val score = AnomalyDetector.scoreAnomaly(txn, historical, categories)
        // Normal transaction might return null or very low score
        if (score != null) {
            assertTrue(score.score < 0.3f)
        }
    }

    @Test
    fun detectAnomalies_findsHighestScores() {
        val txns = listOf(
            makeTxn(1, "Swiggy", 50000, 1, 5),
            makeTxn(2, "Swiggy", 55000, 1, 3),
            makeTxn(3, "UnknownMerchant", 50000, 1, 1), // anomaly
            makeTxn(4, "Swiggy", 500000, 1, 0), // big anomaly
        )
        val categories = listOf(CategoryEntity(1, "Food", "🍽️", 0xFF0000L))

        val anomalies = AnomalyDetector.detectAnomalies(txns, categories)
        assertTrue(anomalies.isNotEmpty())
        // Should be sorted by score descending
        if (anomalies.size > 1) {
            assertTrue(anomalies[0].score >= anomalies[1].score)
        }
    }

    /** The pre-optimisation O(N²) algorithm, kept here as the reference the fast path must match. */
    private fun naiveDetect(all: List<TransactionEntity>): List<AnomalyScore> = all.mapNotNull { t ->
        if (t.direction != "DEBIT" || t.excludedFromExpense) return@mapNotNull null
        val day = 24 * 60 * 60 * 1000
        val hist = all.filter { it.id != t.id && it.direction == "DEBIT" && !it.excludedFromExpense }
        val reasons = mutableListOf<String>()
        var s = 0f
        val mh = hist.filter { it.counterparty == t.counterparty }.map { it.amountBaseMinor }
        if (mh.isEmpty()) { reasons.add("New merchant"); s += 0.3f } else {
            val avg = mh.average().toLong()
            val sd = if (mh.size < 2) 0.0 else kotlin.math.sqrt(mh.map { val x = it - avg.toDouble(); x * x }.average())
            if (sd > 0 && t.amountBaseMinor > avg + 2 * sd) { reasons.add("Amount unusually high for this merchant"); s += 0.4f }
        }
        t.categoryId?.let { c ->
            val n = hist.count { it.categoryId == c }
            if (n == 0) { reasons.add("Rare category"); s += 0.2f } else if (n < 3) { reasons.add("Infrequent category"); s += 0.1f }
        }
        val max = hist.maxOfOrNull { it.amountBaseMinor } ?: 0L
        if (t.amountBaseMinor > max * 1.5f && t.amountBaseMinor > 50000) { reasons.add("Very high amount for this user"); s += 0.3f }
        val start = t.occurredAt - (t.occurredAt % day)
        val todayTotal = hist.filter { it.occurredAt >= start }.sumOf { it.amountBaseMinor } + t.amountBaseMinor
        val dailyAvg = if (hist.isEmpty()) 0L else hist.groupBy { it.occurredAt - (it.occurredAt % day) }
            .map { (_, v) -> v.sumOf { it.amountBaseMinor } }.average().toLong()
        if (todayTotal > dailyAvg * 2f) { reasons.add("Unusual daily spending"); s += 0.2f }
        if (s == 0f) null else AnomalyScore(t.id, s.coerceIn(0f, 1f),
            when { s > 0.7f -> "HIGH"; s > 0.4f -> "MEDIUM"; else -> "LOW" }, reasons.joinToString("; "))
    }.sortedByDescending { it.score }

    @Test
    fun detectAnomalies_matchesNaiveReference() {
        val rnd = kotlin.random.Random(42)
        val merchants = listOf("Swiggy", "Zomato", "Amazon", "Uber", "BigBasket", "Rare1", "Rare2")
        repeat(20) {
            val txns = (1L..rnd.nextLong(1, 150)).map { id ->
                makeTxn(
                    id, merchants[rnd.nextInt(merchants.size)],
                    amountMinor = if (rnd.nextInt(20) == 0) rnd.nextLong(100_000, 900_000) else rnd.nextLong(1_000, 60_000),
                    categoryId = if (rnd.nextInt(6) == 0) null else rnd.nextLong(1, 6),
                    daysAgo = rnd.nextInt(0, 40),
                ).copy(
                    direction = if (rnd.nextInt(8) == 0) "CREDIT" else "DEBIT",
                    excludedFromExpense = rnd.nextInt(15) == 0,
                )
            }
            val expected = naiveDetect(txns).associateBy { it.transactionId }
            val actual = AnomalyDetector.detectAnomalies(txns, emptyList()).associateBy { it.transactionId }
            assertEquals(expected, actual)
        }
    }

    @Test
    fun detectAnomalies_largeHistoryIsFast() {
        val txns = (1L..10_000L).map { makeTxn(it, "M${it % 300}", 1_000 + (it * 37) % 50_000, it % 12, (it % 365).toInt()) }
        val start = System.nanoTime()
        AnomalyDetector.detectAnomalies(txns, emptyList())
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue(ms < 2_000, "10k transactions took ${ms}ms")
    }

    @Test
    fun markAsNormal_returns() {
        val result = AnomalyDetector.markAsNormal(123L)
        assertTrue(result)
    }
}
