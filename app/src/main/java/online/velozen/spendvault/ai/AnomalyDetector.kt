package online.velozen.spendvault.ai

import online.velozen.spendvault.data.db.CategoryEntity
import online.velozen.spendvault.data.db.TransactionEntity
import kotlin.math.abs
import kotlin.math.sqrt

data class AnomalyScore(
    val transactionId: Long,
    val score: Float, // 0.0 to 1.0, higher = more anomalous
    val severity: String, // LOW, MEDIUM, HIGH
    val reason: String, // Why this is anomalous
)

/**
 * Detect unusual spending patterns compared to user's baseline.
 * Pure statistical analysis — works entirely offline.
 */
object AnomalyDetector {

    /**
     * Score a transaction for anomalies.
     * Compares against historical patterns for merchant, category, amount, and frequency.
     */
    fun scoreAnomaly(
        transaction: TransactionEntity,
        allTransactions: List<TransactionEntity>,
        categories: List<CategoryEntity>,
    ): AnomalyScore? {
        if (!transaction.isEligible()) return null
        val baseline = Baseline(allTransactions.filter { it.id != transaction.id && it.isEligible() })
        return score(transaction, baseline, selfIncluded = false)
    }

    /**
     * Find all anomalies in transaction list.
     *
     * Builds the user's baseline once (O(N log N)) and scores each transaction against it with
     * itself left out, instead of re-filtering the whole history per transaction (O(N²)), which
     * froze the main thread for seconds on a few thousand transactions.
     */
    fun detectAnomalies(
        transactions: List<TransactionEntity>,
        categories: List<CategoryEntity>,
    ): List<AnomalyScore> {
        val baseline = Baseline(transactions.filter { it.isEligible() })
        return transactions
            .mapNotNull { txn -> if (txn.isEligible()) score(txn, baseline, selfIncluded = true) else null }
            .sortedByDescending { it.score }
    }

    private const val DAY_MS = 24 * 60 * 60 * 1000

    private fun TransactionEntity.isEligible() = direction == "DEBIT" && !excludedFromExpense

    private fun dayOf(t: Long) = t - (t % DAY_MS)

    /** Aggregates over the eligible history, so one transaction can be left out in O(log N). */
    private class Baseline(txns: List<TransactionEntity>) {
        class Agg(var count: Int = 0, var sum: Double = 0.0, var sumSq: Double = 0.0)

        val merchants = HashMap<String, Agg>()
        val categoryCounts = HashMap<Long, Int>()
        val dayCounts = HashMap<Long, Int>()
        val total: Long = txns.sumOf { it.amountBaseMinor }
        var max1 = Long.MIN_VALUE; var max1Count = 0; var max2 = Long.MIN_VALUE
        val times: LongArray
        /** suffix[i] = sum of amounts of transactions at sorted index >= i. */
        val suffix: LongArray

        init {
            for (t in txns) {
                val a = t.amountBaseMinor
                merchants.getOrPut(t.counterparty) { Agg() }.apply {
                    count++; sum += a; sumSq += a.toDouble() * a
                }
                t.categoryId?.let { categoryCounts[it] = (categoryCounts[it] ?: 0) + 1 }
                val d = dayOf(t.occurredAt)
                dayCounts[d] = (dayCounts[d] ?: 0) + 1
                when {
                    a > max1 -> { max2 = max1; max1 = a; max1Count = 1 }
                    a == max1 -> max1Count++
                    a > max2 -> max2 = a
                }
            }
            val sorted = txns.sortedBy { it.occurredAt }
            times = LongArray(sorted.size) { sorted[it].occurredAt }
            suffix = LongArray(sorted.size + 1)
            for (i in sorted.indices.reversed()) suffix[i] = suffix[i + 1] + sorted[i].amountBaseMinor
        }

        fun sumFrom(start: Long): Long {
            var lo = 0; var hi = times.size
            while (lo < hi) { val mid = (lo + hi) ushr 1; if (times[mid] < start) lo = mid + 1 else hi = mid }
            return suffix[lo]
        }
    }

    private fun score(transaction: TransactionEntity, b: Baseline, selfIncluded: Boolean): AnomalyScore? {
        val merchant = transaction.counterparty
        val category = transaction.categoryId
        val amount = transaction.amountBaseMinor
        val self = if (selfIncluded) 1 else 0
        val selfAmt = if (selfIncluded) amount else 0L

        val reasons = mutableListOf<String>()
        var anomalyScore = 0f

        // Check 1: Merchant anomaly (never shopped there before)
        val m = b.merchants[merchant]
        val mCount = (m?.count ?: 0) - self
        if (mCount <= 0) {
            reasons.add("New merchant")
            anomalyScore += 0.3f
        } else {
            // Check amount anomaly for known merchant
            val mSum = m!!.sum - selfAmt
            val mSumSq = m.sumSq - selfAmt.toDouble() * selfAmt
            val avgAmount = (mSum / mCount).toLong()
            val stdDev = if (mCount < 2) 0.0 else {
                val mean = avgAmount.toDouble()
                sqrt(((mSumSq - 2 * mean * mSum + mCount * mean * mean) / mCount).coerceAtLeast(0.0))
            }

            if (stdDev > 0 && amount > avgAmount + 2 * stdDev) {
                reasons.add("Amount unusually high for this merchant")
                anomalyScore += 0.4f
            }
        }

        // Check 2: Category anomaly (rare in this category)
        if (category != null) {
            val categoryCount = (b.categoryCounts[category] ?: 0) - self
            if (categoryCount <= 0) {
                reasons.add("Rare category")
                anomalyScore += 0.2f
            } else if (categoryCount < 3) {
                reasons.add("Infrequent category")
                anomalyScore += 0.1f
            }
        }

        // Check 3: Overall spending amount (is this user's largest transaction ever?)
        val maxRaw = if (selfIncluded && amount == b.max1 && b.max1Count == 1) b.max2 else b.max1
        val maxHistorical = if (maxRaw == Long.MIN_VALUE) 0L else maxRaw
        if (amount > maxHistorical * 1.5f && amount > 50000) {
            reasons.add("Very high amount for this user")
            anomalyScore += 0.3f
        }

        // Check 4: Daily spending spike
        val today = transaction.occurredAt
        val todayStart = dayOf(today)
        val selfInWindow = if (selfIncluded && today >= todayStart) amount else 0L
        val todayTotal = b.sumFrom(todayStart) - selfInWindow + amount

        val ownDay = dayOf(today)
        val dayCount = b.dayCounts.size - if (selfIncluded && b.dayCounts[ownDay] == 1) 1 else 0
        val dailyAvg = if (dayCount <= 0) 0L else ((b.total - selfAmt).toDouble() / dayCount).toLong()
        if (todayTotal > dailyAvg * 2f) {
            reasons.add("Unusual daily spending")
            anomalyScore += 0.2f
        }

        if (anomalyScore == 0f) return null

        val severity = when {
            anomalyScore > 0.7f -> "HIGH"
            anomalyScore > 0.4f -> "MEDIUM"
            else -> "LOW"
        }

        return AnomalyScore(
            transactionId = transaction.id,
            score = anomalyScore.coerceIn(0f, 1f),
            severity = severity,
            reason = reasons.joinToString("; "),
        )
    }

    /**
     * Mark a transaction as "normal for this user" to adjust baseline.
     * In real implementation, this would update user preferences.
     * For now, just return true to indicate acceptance.
     */
    fun markAsNormal(transactionId: Long): Boolean {
        // This would typically update a "user_anomaly_feedback" table
        // to train the baseline more accurately over time
        return true
    }

}
