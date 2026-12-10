package online.velozen.spendvault.ai

import online.velozen.spendvault.data.db.CategoryEntity
import online.velozen.spendvault.data.db.TransactionEntity
import online.velozen.spendvault.privacy.MaskedPayload
import online.velozen.spendvault.privacy.OutboundPurpose
import online.velozen.spendvault.privacy.OutboundSanitizer
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import org.json.JSONException
import org.json.JSONObject

data class SpendingMetrics(
    val totalSpent: Long,
    val totalReceived: Long,
    val topCategory: Pair<String, Long>?,
    val topMerchant: Pair<String, Long>?,
    val transactionCount: Int,
    val periodDays: Int,
)

/**
 * Generate natural language spending summaries and insights.
 * Pure (Android-free) prompt builder + response parser.
 */
object SpendingSummaryGenerator {

    /**
     * Build the recap prompt. Totals are app-derived aggregates; category and merchant names go
     * in as data through [OutboundSanitizer] (PRIV-4), which keeps amounts and merchant names but
     * masks any identifier or long digit run.
     */
    fun buildPrompt(
        metrics: SpendingMetrics,
        categories: List<CategoryEntity>,
        period: String = "this month",
    ): MaskedPayload = OutboundSanitizer.prompt(OutboundPurpose.AI_SPENDING_RECAP) {
        instruction("You are a financial insights assistant for SpendVault, a personal expense app.\n")
        instruction("Generate a brief, conversational spending summary (2-3 sentences max).\n\n")

        data("Spending metrics for $period:\n")
        data("- Total spent: ₹${metrics.totalSpent / 100}\n")
        data("- Total received: ₹${metrics.totalReceived / 100}\n")
        data("- Transactions: ${metrics.transactionCount}\n")

        metrics.topCategory?.let { (name, amount) ->
            data("- Top category: $name (₹${amount / 100})\n")
        }
        metrics.topMerchant?.let { (name, amount) ->
            data("- Top merchant: $name (₹${amount / 100})\n")
        }

        instruction("\nGenerate insights about this spending pattern. Be concise and natural.\n")
        instruction("Examples: 'You spent ₹12,000 this month, mostly on food and travel.'\n")
        instruction("Or: 'Food is your largest expense at ₹8,500.'\n\n")
        instruction("Respond with ONLY the summary text (1-3 sentences), no markdown or explanation.")
    }

    fun parseSummary(text: String?): String? {
        return text?.trim()?.takeIf { it.isNotBlank() }
    }

    /**
     * Generate metrics from transactions for a date range.
     * [daysBack] = look back N days; 0 = today only.
     */
    fun calculateMetrics(
        transactions: List<TransactionEntity>,
        categories: List<CategoryEntity>,
        daysBack: Int = 30,
    ): SpendingMetrics {
        val cutoffTime = System.currentTimeMillis() - (daysBack.toLong() * 24 * 60 * 60 * 1000)
        val filtered = transactions.filter { it.occurredAt >= cutoffTime && !it.excludedFromExpense }

        var totalSpent = 0L
        var totalReceived = 0L

        val categorySpending = mutableMapOf<Long, Long>()
        val merchantSpending = mutableMapOf<String, Long>()

        filtered.forEach { txn ->
            if (txn.direction == "DEBIT") {
                totalSpent += txn.amountBaseMinor
                categorySpending[txn.categoryId ?: -1L] = (categorySpending[txn.categoryId ?: -1L] ?: 0L) + txn.amountBaseMinor
                merchantSpending[txn.counterparty] = (merchantSpending[txn.counterparty] ?: 0L) + txn.amountBaseMinor
            } else {
                totalReceived += txn.amountBaseMinor
            }
        }

        val topCategory = categorySpending.maxByOrNull { it.value }?.let { (catId, amount) ->
            val catName = if (catId == -1L) "Uncategorized" else categories.find { it.id == catId }?.name ?: "Unknown"
            catName to amount
        }

        val topMerchant = merchantSpending.maxByOrNull { it.value }?.let { (merchant, amount) ->
            merchant to amount
        }

        return SpendingMetrics(
            totalSpent = totalSpent,
            totalReceived = totalReceived,
            topCategory = topCategory,
            topMerchant = topMerchant,
            transactionCount = filtered.size,
            periodDays = daysBack,
        )
    }

    /**
     * Calculate month-over-month trend for a category.
     * Returns percentage change (positive = increase).
     */
    fun calculateCategoryTrend(
        transactions: List<TransactionEntity>,
        categoryId: Long,
    ): Float {
        val now = System.currentTimeMillis()
        val currentMonthStart = now - (30L * 24 * 60 * 60 * 1000)
        val previousMonthStart = currentMonthStart - (30L * 24 * 60 * 60 * 1000)

        val currentMonth = transactions
            .filter { it.categoryId == categoryId && it.occurredAt >= currentMonthStart && it.direction == "DEBIT" && !it.excludedFromExpense }
            .sumOf { it.amountBaseMinor }

        val previousMonth = transactions
            .filter { it.categoryId == categoryId && it.occurredAt >= previousMonthStart && it.occurredAt < currentMonthStart && it.direction == "DEBIT" && !it.excludedFromExpense }
            .sumOf { it.amountBaseMinor }

        if (previousMonth == 0L) return if (currentMonth > 0) 100f else 0f

        return ((currentMonth - previousMonth).toFloat() / previousMonth.toFloat()) * 100f
    }
}
