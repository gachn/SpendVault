package online.velozen.spendvault.ui.viewmodel

import androidx.compose.ui.graphics.Color
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import online.velozen.spendvault.data.db.CategoryEntity
import online.velozen.spendvault.data.db.PatternSource
import online.velozen.spendvault.data.db.RawSmsEntity
import online.velozen.spendvault.data.db.RawStatus
import online.velozen.spendvault.data.db.SmsPatternEntity
import online.velozen.spendvault.data.db.TransactionEntity
import online.velozen.spendvault.parser.Categorizer
import online.velozen.spendvault.sms.SmsProcessingStats
import online.velozen.spendvault.data.repository.MerchantRepository
import online.velozen.spendvault.data.repository.CategoryRepository
import online.velozen.spendvault.data.repository.TransactionRepository
import online.velozen.spendvault.data.repository.PatternRepository
import online.velozen.spendvault.data.repository.BudgetRepository
import online.velozen.spendvault.data.repository.BillRepository
import online.velozen.spendvault.data.prefs.AppearancePrefs
import online.velozen.spendvault.data.prefs.Plan
import online.velozen.spendvault.data.prefs.ThemeMode
import online.velozen.spendvault.parser.CardPayments
import online.velozen.spendvault.ui.theme.BankBranding
import online.velozen.spendvault.di.AppContainer
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import online.velozen.spendvault.ui.util.Dates
import online.velozen.spendvault.ui.util.SpendCurve
import androidx.work.WorkManager
import online.velozen.spendvault.work.SmsSyncWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.absoluteValue

// ---------- UI state models ----------

/** Remembered metadata for a known merchant, applied when its name is picked/typed. */
data class MerchantMatch(val categoryId: Long?, val excluded: Boolean)

/** One merchant in the Settings → Merchants manager, aggregated across its alias rows. */
data class MerchantRow(
    val displayName: String,
    val emoji: String?,
    val categoryId: Long?,
    val excluded: Boolean,
    val tags: String?,
    /** Raw SMS tokens (alias keys) that resolve to this merchant — its "patterns". */
    val tokens: List<String>,
)

data class MerchantsUiState(
    val items: List<MerchantRow> = emptyList(),
    val categories: List<CategoryEntity> = emptyList(),
    val query: String = "",
)

data class CategorySlice(val name: String, val color: Color, val amountMinor: Long, val categoryId: Long? = null)

/**
 * One category's spend in two months being compared (issue #15). [deltaMinor] is B − A;
 * [deltaPercent] is null when month A had no spend (an entirely new category), so the UI can show
 * "new" instead of a divide-by-zero.
 */
data class CategoryComparisonRow(
    val name: String,
    val color: Color,
    val categoryId: Long?,
    val amountAMinor: Long,
    val amountBMinor: Long,
) {
    val deltaMinor: Long get() = amountBMinor - amountAMinor
    val deltaPercent: Float? get() = if (amountAMinor == 0L) null else deltaMinor * 100f / amountAMinor
}

data class DashboardUiState(
    val spendMinor: Long = 0,
    val incomeMinor: Long = 0,
    val currency: String = "INR",
    val monthLabel: String = Dates.monthLabel(),
    val recent: List<TransactionEntity> = emptyList(),
    val slices: List<CategorySlice> = emptyList(),
    val categories: Map<Long, CategoryEntity> = emptyMap(),
    val selectedMonth: YearMonth = YearMonth.now(),
    val monthOptions: List<YearMonth> = emptyList(),
    val merchantEmojis: Map<String, String> = emptyMap(),
    val monthTxns: List<TransactionEntity> = emptyList(),
    /** Running spend per day of [selectedMonth] (up to today) and of the month before it. */
    val spendCurve: List<Long> = emptyList(),
    val previousSpendCurve: List<Long> = emptyList(),
)

enum class TxnFilter(val label: String) {
    ALL("All"),
    DEBIT("Debit"),
    CREDIT("Credit"),
}

enum class DateRangeFilter(val label: String) {
    ANY("Any time"),
    THIS_MONTH("This month"),
    LAST_30("30 days"),
    LAST_90("90 days"),
    THIS_YEAR("This year"),
}

/**
 * Active transaction filters. A null id/key or an ALL/ANY enum means "no constraint".
 * Held in the ViewModel so the selection persists for the session.
 */
data class TxnFilters(
    val direction: TxnFilter = TxnFilter.ALL,
    val categoryId: Long? = null,
    val accountKey: String? = null,
    val dateRange: DateRangeFilter = DateRangeFilter.ANY,
    val minAmountMinor: Long? = null,
    val maxAmountMinor: Long? = null,
) {
    /** Number of constraints currently narrowing the list — shown on the Filters toggle. */
    val activeCount: Int
        get() = listOf(
            direction != TxnFilter.ALL,
            categoryId != null,
            accountKey != null,
            dateRange != DateRangeFilter.ANY,
            minAmountMinor != null || maxAmountMinor != null,
        ).count { it }
}

data class TransactionsUiState(
    val items: List<TransactionEntity> = emptyList(),
    val categories: Map<Long, CategoryEntity> = emptyMap(),
    val query: String = "",
    val filters: TxnFilters = TxnFilters(),
    /** Distinct account keys present in the data, for the account filter chips. */
    val accounts: List<String> = emptyList(),
    val merchantEmojis: Map<String, String> = emptyMap(),
)

data class MonthlyBar(val label: String, val debitMinor: Long, val creditMinor: Long)

enum class AnalyticsTab { Spend, Income }

data class AnalyticsUiState(
    val months: List<MonthlyBar> = emptyList(),
    val slices: List<CategorySlice> = emptyList(),
    val topMerchants: List<CategorySlice> = emptyList(),
    val currency: String = "INR",
    val selectedMonth: YearMonth = YearMonth.now(),
    val monthOptions: List<YearMonth> = emptyList(),
    val activeTab: AnalyticsTab = AnalyticsTab.Spend,
    val incomeSlices: List<CategorySlice> = emptyList(),
    val monthlySavingsRates: List<Float> = emptyList(),
    // Month-over-month comparison (issue #15).
    val compareMode: Boolean = false,
    val compareMonthA: YearMonth = YearMonth.now().minusMonths(1),
    val compareMonthB: YearMonth = YearMonth.now(),
    val comparisonRows: List<CategoryComparisonRow> = emptyList(),
)

data class ReviewUiState(
    val unparsed: List<RawSmsEntity> = emptyList(),
    val duplicates: List<TransactionEntity> = emptyList(),
    val categories: Map<Long, CategoryEntity> = emptyMap(),
)

data class CategorySpend(val category: CategoryEntity, val amountMinor: Long)

data class CategoriesUiState(
    val items: List<CategorySpend> = emptyList(),
    val totalMinor: Long = 0,
    val currency: String = "INR",
    val monthLabel: String = Dates.monthLabel(),
    val selectedMonth: YearMonth = YearMonth.now(),
    val monthOptions: List<YearMonth> = emptyList(),
)

data class BudgetRow(
    val category: CategoryEntity,
    val limitMinor: Long,   // 0 = no budget set
    val spentMinor: Long,
    val rolloverEnabled: Boolean = false,
    val rolloverMinor: Long = 0L,   // unspent amount carried from the previous month
) {
    /** Base limit plus any carried-over rollover. */
    val effectiveLimitMinor: Long get() = limitMinor + rolloverMinor
}

data class BudgetsUiState(
    val rows: List<BudgetRow> = emptyList(),
    val currency: String = "INR",
    val monthLabel: String = Dates.monthLabel(),
)

data class BillItem(
    val bill: online.velozen.spendvault.data.db.BillEntity,
    val category: CategoryEntity?,
    val kind: online.velozen.spendvault.parser.BillKind,
    val cadence: online.velozen.spendvault.parser.BillCadence,
    val status: online.velozen.spendvault.parser.BillStatus,
    /** Next due date, e.g. "14 Jan". */
    val dueLabel: String,
    /** Days until the next due date; negative once it has passed. */
    val daysUntil: Long,
    val lastPaidLabel: String,
    val monthlyEquivalentMinor: Long,
)

data class BillsUiState(
    /** ACTIVE bills, soonest first. */
    val items: List<BillItem> = emptyList(),
    /** Past due but within the grace window — payment SMS may just be late. */
    val overdue: List<BillItem> = emptyList(),
    /** Payments have stopped; no reminders. */
    val stopped: List<BillItem> = emptyList(),
    /** Sum of the monthly equivalents of active + overdue bills. */
    val monthlyTotalMinor: Long = 0,
    val currency: String = "INR",
)

// ---------- ViewModels ----------

class DashboardViewModel(private val container: AppContainer) : ViewModel() {
    private val repo = container.transactionRepository
    private val monthOptions = Dates.recentMonths(12)
    private val selectedMonth = MutableStateFlow(monthOptions.first())

    fun setMonth(ym: YearMonth) { selectedMonth.value = ym }

    /** Latest known balance per account, for the Accounts card. */
    val accounts: StateFlow<List<online.velozen.spendvault.data.db.AccountBalance>> =
        repo.observeAccountBalances()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<DashboardUiState> = selectedMonth.flatMapLatest { month ->
        val (from, to) = Dates.monthRange(month)
        val previousMonth = month.minusMonths(1)
        val (previousFrom, previousTo) = Dates.monthRange(previousMonth)
        combine(
            repo.observeTotal("DEBIT", from, to - 1),
            repo.observeTotal("CREDIT", from, to - 1),
            repo.observeBetween(from, to - 1),
            repo.observeCategoryTotals(from, to - 1),
            container.categoryRepository.observeCategories(),
            container.merchantRepository.observeAll(),
            repo.observeBetween(previousFrom, previousTo - 1),
        ) { array: Array<Any?> ->
            val spend = array[0] as Long
            val income = array[1] as Long
            val monthTxns = array[2] as List<TransactionEntity>
            val cats = array[3] as List<online.velozen.spendvault.data.db.CategoryTotal>
            val categories = array[4] as List<CategoryEntity>
            val merchants = array[5] as List<online.velozen.spendvault.data.db.MerchantAliasEntity>

            val map = categories.associateBy { it.id }
            val slices = cats.mapNotNull { ct ->
                if (ct.categoryId == null) {
                    CategorySlice("Uncategorized", Color(0xFF9E9E9EL), ct.total)
                } else {
                    map[ct.categoryId]?.let { CategorySlice(it.name, Color(it.color), ct.total) }
                }
            }
            val merchantEmojis = merchants.mapNotNull { m ->
                m.logoEmoji?.let { m.displayName to it }
            }.toMap()
            DashboardUiState(
                spendMinor = spend,
                incomeMinor = income,
                currency = container.settingsStore.primaryCurrency(),
                monthLabel = Dates.label(month),
                recent = monthTxns.take(15),
                slices = slices,
                categories = map,
                selectedMonth = month,
                monthOptions = monthOptions,
                merchantEmojis = merchantEmojis,
                monthTxns = monthTxns,
                spendCurve = SpendCurve.of(monthTxns, month),
                previousSpendCurve = SpendCurve.of(array[6] as List<TransactionEntity>, previousMonth),
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DashboardUiState(monthOptions = monthOptions))

    // ---------- Premium: AI monthly spending recap ----------

    /** State of the AI-generated natural-language monthly recap card. */
    sealed interface RecapState {
        data object Idle : RecapState
        data object Loading : RecapState
        /** Not on Premium, AI disabled, or no API key configured. */
        data object Unavailable : RecapState
        /** Premium + AI usable, but not enough transactions this month to summarise yet. */
        data object NoData : RecapState
        data class Ready(val text: String, val generatedAt: Long) : RecapState
        data class Error(val message: String) : RecapState
    }

    private val _recap = MutableStateFlow<RecapState>(RecapState.Idle)
    val recap: StateFlow<RecapState> = _recap.asStateFlow()

    private fun currentMonthKey(): String = YearMonth.now().toString()

    init {
        container.insightsStore.lastRecap()
            ?.takeIf { it.monthKey == currentMonthKey() }
            ?.let { _recap.value = RecapState.Ready(it.text, it.generatedAt) }
    }

    /**
     * Generate (or regenerate) this month's AI recap. Flag-gated like every other AI call site —
     * [RecapState.Unavailable] when AI is off, unconfigured, or the plan isn't Premium.
     */
    fun generateRecap() = viewModelScope.launch {
        val store = container.aiConfigStore
        val key = store.effectiveKey()
        if (!store.isUsable() || key == null) {
            online.velozen.spendvault.util.AppLog.aiSkipped("monthly_recap", "ai_disabled_or_no_key")
            _recap.value = RecapState.Unavailable
            return@launch
        }

        _recap.value = RecapState.Loading
        val allTxns = repo.observeAll().first()
        val cats = container.categoryRepository.all()
        val metrics = online.velozen.spendvault.ai.SpendingSummaryGenerator.calculateMetrics(allTxns, cats, daysBack = 30)
        if (metrics.transactionCount == 0) {
            _recap.value = RecapState.NoData
            return@launch
        }

        val prompt = online.velozen.spendvault.ai.SpendingSummaryGenerator.buildPrompt(metrics, cats, "this month")
        when (
            val response = container.openRouterClient.complete(
                key,
                store.effectiveModel(),
                prompt,
                operation = "monthly_recap",
            )
        ) {
            is online.velozen.spendvault.ai.OpenRouterClient.Result.Failure -> _recap.value = RecapState.Error(response.message)
            is online.velozen.spendvault.ai.OpenRouterClient.Result.Success -> {
                val summary = online.velozen.spendvault.ai.SpendingSummaryGenerator.parseSummary(response.content)
                if (summary == null) {
                    _recap.value = RecapState.Error("Empty AI response")
                } else {
                    val now = System.currentTimeMillis()
                    container.insightsStore.saveRecap(currentMonthKey(), summary, now)
                    online.velozen.spendvault.util.AppLog.aiApplied("monthly_recap", "chars=${summary.length}")
                    _recap.value = RecapState.Ready(summary, now)
                }
            }
        }
    }
}

@OptIn(FlowPreview::class)
class TransactionsViewModel(private val container: AppContainer) : ViewModel() {
    private val repo = container.transactionRepository
    private val _rawQuery = MutableStateFlow("")

    /** Immediate value — used by the TextField so the UI stays responsive on each keystroke. */
    val displayQuery: StateFlow<String> = _rawQuery.asStateFlow()

    /** Debounced value — drives the list filter so the list only recomputes after the user pauses typing. */
    private val query: StateFlow<String> = _rawQuery
        .debounce(300L)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "")

    private val filters = MutableStateFlow(TxnFilters())

    fun generatePrompt(smsList: List<RawSmsEntity>): String =
        online.velozen.spendvault.ai.PromptGenerator.generate(smsList)

    /**
     * Score a transaction for anomalies compared to user's baseline.
     * Returns score info or null if not anomalous.
     */
    suspend fun scoreTransactionAnomaly(transactionId: Long): online.velozen.spendvault.ai.AnomalyScore? {
        val txn = repo.getById(transactionId) ?: return null
        val allTxns = repo.observeAll().first()
        val cats = container.categoryRepository.all()
        return online.velozen.spendvault.ai.AnomalyDetector.scoreAnomaly(txn, allTxns, cats)
    }

    /**
     * Detect all anomalous transactions in user's data.
     * Returns sorted by anomaly score (highest first).
     */
    suspend fun detectAnomalies(): List<online.velozen.spendvault.ai.AnomalyScore> {
        val allTxns = repo.observeAll().first()
        val cats = container.categoryRepository.all()
        return online.velozen.spendvault.ai.AnomalyDetector.detectAnomalies(allTxns, cats)
    }

    companion object {
        /** Sentinel category id meaning "transactions with no category" (txn.categoryId == null). */
        const val UNCATEGORIZED_CATEGORY_ID = -1L
    }

    fun setQuery(q: String) { _rawQuery.value = q }
    fun setDirection(d: TxnFilter) { filters.update { it.copy(direction = d) } }
    fun setCategory(id: Long?) { filters.update { it.copy(categoryId = id) } }
    fun setAccount(key: String?) { filters.update { it.copy(accountKey = key) } }
    fun setDateRange(r: DateRangeFilter) { filters.update { it.copy(dateRange = r) } }
    fun setAmountRange(minMinor: Long?, maxMinor: Long?) {
        filters.update { it.copy(minAmountMinor = minMinor, maxAmountMinor = maxMinor) }
    }
    fun clearFilters() { filters.value = TxnFilters() }

    val state: StateFlow<TransactionsUiState> = combine(
        repo.observeAll(),
        container.categoryRepository.observeCategories(),
        container.merchantRepository.observeAll(),
        query,
        filters,
    ) { all, categories, merchants, q, f ->
        val (from, to) = dateBounds(f.dateRange)
        val filtered = all.filter { txn ->
            (when (f.direction) {
                TxnFilter.ALL -> true
                TxnFilter.DEBIT -> txn.direction == "DEBIT"
                TxnFilter.CREDIT -> txn.direction == "CREDIT"
            }) &&
                (f.categoryId == null ||
                    (f.categoryId == UNCATEGORIZED_CATEGORY_ID && txn.categoryId == null) ||
                    txn.categoryId == f.categoryId) &&
                (f.accountKey == null || txn.accountKey == f.accountKey) &&
                (from == null || txn.occurredAt >= from) &&
                (to == null || txn.occurredAt <= to) &&
                (f.minAmountMinor == null || txn.amountMinor >= f.minAmountMinor) &&
                (f.maxAmountMinor == null || txn.amountMinor <= f.maxAmountMinor) &&
                matchesQuery(txn, q)
        }
        val accounts = all.map { it.accountKey }.distinct().sorted()
        val merchantEmojis = merchants.mapNotNull { m ->
            m.logoEmoji?.let { m.displayName to it }
        }.toMap()
        TransactionsUiState(filtered, categories.associateBy { it.id }, q, f, accounts, merchantEmojis)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TransactionsUiState())

    private fun matchesQuery(txn: TransactionEntity, q: String): Boolean {
        if (q.isBlank()) return true
        return txn.counterparty.contains(q, ignoreCase = true) ||
            txn.accountKey.contains(q, ignoreCase = true) ||
            (txn.note?.contains(q, ignoreCase = true) == true) ||
            (txn.tags?.contains(q, ignoreCase = true) == true)
    }

    /** Resolve a [DateRangeFilter] to inclusive epoch-millis bounds; null means unbounded on that side. */
    private fun dateBounds(range: DateRangeFilter): Pair<Long?, Long?> {
        val now = System.currentTimeMillis()
        val day = 86_400_000L
        return when (range) {
            DateRangeFilter.ANY -> null to null
            DateRangeFilter.THIS_MONTH -> Dates.currentMonth()
            DateRangeFilter.LAST_30 -> (now - 30L * day) to null
            DateRangeFilter.LAST_90 -> (now - 90L * day) to null
            DateRangeFilter.THIS_YEAR -> Dates.yearStart() to null
        }
    }

    // ----- Export (CSV / PDF), respecting the current filters -----

    /** One-shot user-facing message after an export attempt (null = nothing to show). */
    private val _exportMessage = MutableStateFlow<String?>(null)
    val exportMessage: StateFlow<String?> = _exportMessage
    fun consumeExportMessage() { _exportMessage.value = null }

    fun exportCsv(context: android.content.Context) =
        export(context, "text/csv", "Export transactions (CSV)") { snapshot ->
            online.velozen.spendvault.data.export.StatementExporter
                .writeCsv(context, snapshot.items, snapshot.categories)
        }

    fun exportPdf(context: android.content.Context) =
        export(context, "application/pdf", "Export statement (PDF)") { snapshot ->
            online.velozen.spendvault.data.export.StatementExporter
                .writePdf(context, snapshot.items, snapshot.categories)
        }

    private fun export(
        context: android.content.Context,
        mime: String,
        label: String,
        build: suspend (TransactionsUiState) -> java.io.File,
    ) = viewModelScope.launch {
        val snapshot = state.value
        if (snapshot.items.isEmpty()) {
            _exportMessage.value = "Nothing to export."
            return@launch
        }
        runCatching {
            val file = withContext(Dispatchers.IO) { build(snapshot) }
            // Launch the share-sheet on the main thread.
            online.velozen.spendvault.data.export.StatementExporter.share(context, file, mime, label)
        }.onFailure { _exportMessage.value = "Export failed: ${it.message}" }
    }
}

/** One bank account or card, aggregated from its transactions. */
data class AccountSummary(
    val accountKey: String,
    val channel: String,
    val isCard: Boolean,
    /** Latest balance reported by an SMS for this account, if any. */
    val balanceMinor: Long?,
    /** When that balance was last reported (occurredAt of the latest balance-bearing SMS). */
    val balanceUpdatedAt: Long? = null,
    val totalDebitMinor: Long,
    val totalCreditMinor: Long,
    val txnCount: Int,
    val lastActivityAt: Long,
    val transactions: List<TransactionEntity>,
    /** Latest credit-card statement, if this is a card and a bill SMS was parsed. */
    val billTotalDueMinor: Long? = null,
    val billMinDueMinor: Long? = null,
    val billDueDate: Long? = null,
    /** SMS sender address for the most common sender on this account, e.g. "VK-HDFCBK". */
    val topSender: String? = null,
    /** Human-readable bank name auto-detected from [topSender], e.g. "Axis Bank". */
    val detectedBankName: String? = null,
    /** User-set display name overriding the raw accountKey in the UI. */
    val customName: String? = null,
    /** Day of month (1-31) on which this card's statement generates (derived from parsed bill or user setting). */
    val statementCycleDay: Int? = null,
    /** True when bill amounts are estimated from transactions (no statement SMS parsed). */
    val isEstimatedBill: Boolean = false,
    /** True when a payment SMS was detected for the current statement. */
    val isStatementPaid: Boolean = false,
    /** Amount paid in minor units if a payment was auto-detected. */
    val paidAmountMinor: Long? = null,
    /**
     * Total payments applied to this card's current statement (base minor): the larger of
     * SMS-auto-detected payment and the sum of transactions the user tagged as payments toward
     * this card since the statement date. Subtracted from [billTotalDueMinor] for outstanding.
     */
    val paidTotalMinor: Long = 0L,
    /** Charges less refunds since the last statement: what the next bill holds so far. */
    val cycleSpendMinor: Long = 0L,
    /** Balance from a standalone balance-notification SMS ([BalanceSnapshotEntity]). */
    val snapshotBalanceMinor: Long? = null,
    /** When that snapshot balance was observed (epoch millis), for the freshness tie-break. */
    val snapshotObservedAt: Long? = null,
) {
    /** Active in the selected month, or a card carrying an outstanding bill. */
    val hasActivity: Boolean get() = txnCount > 0 || billTotalDueMinor != null

    /** Statement total minus payments applied, floored at 0. Null when there is no bill. */
    val outstandingMinor: Long?
        get() = billTotalDueMinor?.let { (it - paidTotalMinor).coerceAtLeast(0L) }

    /** Effective balance: most-recent of transaction-reported vs. snapshot balance. */
    val effectiveBalanceMinor: Long?
        get() = when {
            balanceMinor != null && snapshotBalanceMinor != null ->
                if ((balanceUpdatedAt ?: 0L) >= (snapshotObservedAt ?: 0L)) balanceMinor else snapshotBalanceMinor
            else -> balanceMinor ?: snapshotBalanceMinor
        }

    /**
     * When both a transaction-reported balance and a standalone snapshot balance exist and differ,
     * this is the *other* source (the one not shown as [effectiveBalanceMinor]) paired with when it
     * was observed — so the UI can surface both values instead of silently dropping one.
     */
    val secondaryBalance: Pair<Long, Long>?
        get() {
            val live = balanceMinor ?: return null
            val snap = snapshotBalanceMinor ?: return null
            if (live == snap) return null
            val liveAt = balanceUpdatedAt ?: 0L
            val snapAt = snapshotObservedAt ?: 0L
            return if (liveAt >= snapAt) snap to snapAt else live to liveAt
        }
}

data class AccountsUiState(
    val bankAccounts: List<AccountSummary> = emptyList(),
    val cards: List<AccountSummary> = emptyList(),
    val categories: Map<Long, CategoryEntity> = emptyMap(),
    val selectedMonth: YearMonth = YearMonth.now(),
    val months: List<YearMonth> = emptyList(),
)

class AccountsViewModel(private val container: AppContainer) : ViewModel() {
    private val repo = container.transactionRepository
    private val monthOptions = Dates.recentMonths(12)
    private val selectedMonth = MutableStateFlow(monthOptions.first())

    // Top SMS sender per accountKey — loaded once; stable (bank doesn't change per account).
    private val _senders = MutableStateFlow<Map<String, String>>(emptyMap())

    init {
        viewModelScope.launch {
            _senders.value = repo.topSenderPerAccount()
                .distinctBy { it.accountKey }
                .associate { it.accountKey to it.sender }
        }
    }

    fun setMonth(ym: YearMonth) { selectedMonth.value = ym }

    fun setAccountName(accountKey: String, name: String?) =
        container.settingsStore.setAccountName(accountKey, name)

    fun setStatementCycleDay(accountKey: String, day: Int) = viewModelScope.launch {
        container.settingsStore.setStatementCycleDay(accountKey, day)
        // Also update the DB row if a parsed bill exists for this card.
        container.cardBillDao.setStatementCycleDay(accountKey, day)
    }

    /**
     * Manually set/override an account's balance. Stored as a [BalanceSnapshotEntity] observed now,
     * so it wins the freshness tie-break in [AccountSummary.effectiveBalanceMinor] over older
     * SMS-derived balances. [isCard] picks the avl-limit vs avl-balance label in the UI.
     */
    fun setManualBalance(accountKey: String, balanceMinor: Long, isCard: Boolean) = viewModelScope.launch {
        container.balanceSnapshotDao.upsert(
            online.velozen.spendvault.data.db.BalanceSnapshotEntity(
                accountKey = accountKey,
                balanceMinor = balanceMinor,
                isCard = isCard,
                currency = container.settingsStore.primaryCurrency(),
                observedAt = System.currentTimeMillis(),
            ),
        )
    }

    /**
     * Record a manual payment toward credit card [cardKey]. Persists an excluded "Card Payment"
     * transaction (so the spend it settles is not double-counted) tagged to the card, then flips the
     * statement to PAID — stopping [online.velozen.spendvault.work.CardPaymentReminderWorker] — once the
     * tagged payments cover the total due. Outstanding is recomputed reactively from these rows.
     */
fun recordCardPayment(cardKey: String, amountMinor: Long, occurredAt: Long) = viewModelScope.launch {
        val baseCurrency = container.settingsStore.primaryCurrency()
        val rates = container.fxRepository.ratesToBase()
        repo.addManual(
            amountMinor = amountMinor,
            currency = baseCurrency,
            direction = "DEBIT",
            accountKey = cardKey,
            counterparty = "Card payment",
            occurredAt = occurredAt,
            categoryId = online.velozen.spendvault.data.DefaultCategories.CARD_PAYMENT_ID,
            note = null,
            tags = null,
            receiptUri = null,
            excludedFromExpense = true,
            ratesToBase = rates,
            baseCurrency = baseCurrency,
            cardPaymentKey = cardKey,
        )
        val bill = container.cardBillDao.get(cardKey) ?: return@launch
        if (bill.paidAt != null) return@launch
        val paid = CardPayments.paidSince(repo.observeAll().first(), cardKey, bill.statementAt)
        if (paid >= bill.totalDueMinor) {
            container.cardBillDao.markPaid(cardKey, occurredAt, paid)
        }
    }

    val state: StateFlow<AccountsUiState> = combine(
        repo.observeAll(),
        repo.observeAccountBalances(),
        container.categoryRepository.observeCategories(),
        combine(
            container.cardBillDao.observeAll(),
            selectedMonth,
            _senders,
            container.settingsStore.accountNames,
            container.balanceSnapshotDao.observeAll(),
            container.settingsStore.cycleDays,
        ) { array ->
            @Suppress("UNCHECKED_CAST")
            object {
                val bills = array[0] as List<online.velozen.spendvault.data.db.CardBillEntity>
                val month = array[1] as YearMonth
                val senders = array[2] as Map<String, String>
                val names = array[3] as Map<String, String?>
                val snapshots = array[4] as List<online.velozen.spendvault.data.db.BalanceSnapshotEntity>
                val cycleDays = array[5] as Map<String, Int>
            }
        },
    ) { txns, balances, cats, bag ->
        val (start, end) = Dates.monthRange(bag.month)
        val balanceByKey = balances.associateBy { it.accountKey }
        // Bills keyed by both cardKey (e.g. "••••1234") and by sender (fallback for
        // statement SMS that had no card number → cardKey = sender address).
        val billByCard = bag.bills.associateBy { it.cardKey }
        val snapshotByKey = bag.snapshots.associateBy { it.accountKey }
        val now = System.currentTimeMillis()
        // Group across all history so every account stays visible; scope totals to the month.
        val summaries = txns
            .filter { !it.isDuplicate }
            // Accounts with no detected number ("Unknown") are not surfaced as cards — the user
            // tags those transactions with a known account from the transaction detail sheet.
            .filter { it.accountKey != "Unknown" }
            .groupBy { it.accountKey }
            .map { (key, all) ->
                // Representative channel = the one most transactions used.
                val topChannel = all.groupingBy { it.channel }.eachCount()
                    .maxByOrNull { it.value }?.key.orEmpty()
                val monthTxns = all
                    .filter { it.occurredAt in start until end }
                    .sortedByDescending { it.occurredAt }
                // Try card-number key first; fall back to matching via the account's top sender.
                val bill = billByCard[key] ?: bag.senders[key]?.let { billByCard[it] }
                // Cycle day: prefer parsed SMS value, fall back to user's stored preference.
                val resolvedCycleDay = bill?.statementCycleDay ?: bag.cycleDays[key]
                val billFrom = bill?.statementAt ?: start
                val cycleFrom = bill?.let { CardPayments.cycleStart(it.statementAt, now) } ?: start
                val cycleSpend = CardPayments.netCharges(all.filter { it.occurredAt >= cycleFrom }).coerceAtLeast(0L)
                // Payments applied to this card's statement: user-tagged transactions since the
                // statement date, reconciled with any SMS-auto-detected payment via max() so the
                // same payment counted twice does not over-reduce the outstanding. Searched across
                // ALL transactions (a payment is usually debited from a bank, not the card itself).
                val taggedPaid = CardPayments.paidSince(txns, key, billFrom)
                val paidTotal = maxOf(taggedPaid, bill?.paidAmountMinor ?: 0L)
                // Debit-card alerts also say CARD, but cash withdrawals give a bank account away.
                val isCard = bill != null ||
                    (topChannel.equals("CARD", ignoreCase = true) && all.none { it.channel == "ATM" })
                // When no statement SMS was parsed but a cycle day is known, estimate the bill
                // from the current cycle's spend so the card is never shown with a blank amount.
                val estimatedBill = bill == null && isCard && resolvedCycleDay != null && cycleSpend > 0
                val estimatedDueDate: Long? = if (estimatedBill) {
                    estimateNextDueDate(resolvedCycleDay!!, now)
                } else null
                AccountSummary(
                    accountKey = key,
                    channel = topChannel,
                    isCard = isCard,
                    balanceMinor = balanceByKey[key]?.balanceMinor,
                    balanceUpdatedAt = balanceByKey[key]?.updatedAt,
                    totalDebitMinor = if (isCard) {
                        CardPayments.netCharges(monthTxns).coerceAtLeast(0L)
                    } else {
                        monthTxns.filter { it.direction == "DEBIT" }.sumOf { it.amountBaseMinor }
                    },
                    totalCreditMinor = monthTxns.filter { it.direction == "CREDIT" }.sumOf { it.amountBaseMinor },
                    txnCount = monthTxns.size,
                    lastActivityAt = all.maxOf { it.occurredAt },
                    transactions = monthTxns,
                    billTotalDueMinor = bill?.totalDueMinor ?: if (estimatedBill) cycleSpend else null,
                    billMinDueMinor = bill?.minDueMinor,
                    billDueDate = bill?.dueDate ?: estimatedDueDate,
                    topSender = bag.senders[key],
                    detectedBankName = BankBranding.detectedBankName(bag.senders[key]),
                    customName = bag.names[key],
                    statementCycleDay = resolvedCycleDay,
                    isEstimatedBill = estimatedBill,
                    isStatementPaid = bill?.isFullyPaid == true ||
                        (bill != null && paidTotal >= bill.totalDueMinor),
                    paidAmountMinor = bill?.paidAmountMinor,
                    paidTotalMinor = paidTotal,
                    cycleSpendMinor = cycleSpend,
                    snapshotBalanceMinor = snapshotByKey[key]?.balanceMinor,
                    snapshotObservedAt = snapshotByKey[key]?.observedAt,
                )
            }
            .sortedByDescending { it.lastActivityAt }
        AccountsUiState(
            bankAccounts = summaries.filter { !it.isCard },
            cards = summaries.filter { it.isCard },
            categories = cats.associateBy { it.id },
            selectedMonth = bag.month,
            months = monthOptions,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AccountsUiState())

    private fun estimateNextDueDate(cycleDay: Int, nowMillis: Long): Long {
        val zone = ZoneId.systemDefault()
        val today = java.time.Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        // Statement generates on cycleDay; due date is 20 days later (Indian bank standard).
        val statementThisMonth = runCatching {
            today.withDayOfMonth(cycleDay.coerceAtMost(today.lengthOfMonth()))
        }.getOrNull() ?: today
        val statementDate = if (statementThisMonth <= today) statementThisMonth
        else statementThisMonth.minusMonths(1).withDayOfMonth(
            cycleDay.coerceAtMost(statementThisMonth.minusMonths(1).lengthOfMonth())
        )
        return statementDate.plusDays(20).atStartOfDay(zone).toInstant().toEpochMilli()
    }
}

class AnalyticsViewModel(container: AppContainer) : ViewModel() {
    private val repo = container.transactionRepository
    private val zone: ZoneId = ZoneId.systemDefault()
    private val monthOptions = Dates.recentMonths(12)
    private val selectedMonth = MutableStateFlow(monthOptions.first())
    private val activeTab = MutableStateFlow(AnalyticsTab.Spend)

    /** Comparison-mode controls (issue #15): on/off plus the two months being diffed. */
    private data class CompareControls(val enabled: Boolean, val monthA: YearMonth, val monthB: YearMonth)
    private val compare = MutableStateFlow(
        CompareControls(
            enabled = false,
            monthA = monthOptions.getOrElse(1) { monthOptions.first() },
            monthB = monthOptions.first(),
        ),
    )

    fun setMonth(ym: YearMonth) { selectedMonth.value = ym }
    fun setTab(tab: AnalyticsTab) { activeTab.value = tab }
    fun setCompareMode(enabled: Boolean) { compare.value = compare.value.copy(enabled = enabled) }
    fun setCompareMonthA(ym: YearMonth) { compare.value = compare.value.copy(monthA = ym) }
    fun setCompareMonthB(ym: YearMonth) { compare.value = compare.value.copy(monthB = ym) }

    private val controls = combine(selectedMonth, activeTab, compare) { month, tab, cmp -> Triple(month, tab, cmp) }

    val state: StateFlow<AnalyticsUiState> = combine(
        repo.observeAll(),
        container.categoryRepository.observeCategories(),
        repo.observeAllSplits(),
        controls,
    ) { txns, categories, splits, ctrl ->
        val (breakdownMonth, tab, cmp) = ctrl
        val map = categories.associateBy { it.id }
        val splitsByParent = splits.groupBy { it.parentId }
        val currency = container.settingsStore.primaryCurrency()

        // Last 6 months, oldest → newest.
        val now = YearMonth.now(zone)
        val spendable = txns.filter { !it.excludedFromExpense }
        val months = (5 downTo 0).map { back ->
            val ym = now.minusMonths(back.toLong())
            val inMonth = spendable.filter { YearMonth.from(Instant.ofEpochMilli(it.occurredAt).atZone(zone)) == ym }
            MonthlyBar(
                label = ym.month.name.take(3),
                debitMinor = inMonth.filter { it.direction == "DEBIT" }.sumOf { it.amountBaseMinor },
                creditMinor = inMonth.filter { it.direction == "CREDIT" }.sumOf { it.amountBaseMinor },
            )
        }

        // Per-month DEBIT totals by category. Split parents contribute via their children's
        // categories, not their own. Reused for the breakdown slices and the A/B comparison.
        fun debitsIn(month: YearMonth) = spendable.filter {
            YearMonth.from(Instant.ofEpochMilli(it.occurredAt).atZone(zone)) == month && it.direction == "DEBIT"
        }
        fun categoryTotals(month: YearMonth): Map<Long?, Long> {
            val totals = HashMap<Long?, Long>()
            debitsIn(month).forEach { t ->
                if (t.isSplit) {
                    splitsByParent[t.id].orEmpty().forEach { s ->
                        totals[s.categoryId] = (totals[s.categoryId] ?: 0L) + s.amountBaseMinor
                    }
                } else {
                    totals[t.categoryId] = (totals[t.categoryId] ?: 0L) + t.amountBaseMinor
                }
            }
            return totals
        }

        // Selected-month spend: category slices + top merchants.
        val inMonthDebits = debitsIn(breakdownMonth)
        val totalByCat = categoryTotals(breakdownMonth)
        val slices = totalByCat
            .mapNotNull { (catId, total) ->
                if (catId == null) {
                    CategorySlice("Uncategorized", Color(0xFF9E9E9EL), total, categoryId = TransactionsViewModel.UNCATEGORIZED_CATEGORY_ID)
                } else {
                    map[catId]?.let { CategorySlice(it.name, Color(it.color), total, categoryId = catId) }
                }
            }.sortedByDescending { it.amountMinor }
        val palette = listOf(0xFF0E7C66L, 0xFF42A5F5L, 0xFFEC407AL, 0xFFFFB300L, 0xFFAB47BCL, 0xFF26C6DAL, 0xFFEF5350L, 0xFF66BB6AL)
        val merchants = inMonthDebits.groupBy { it.counterparty }
            .map { (name, list) -> name to list.sumOf { it.amountBaseMinor } }
            .sortedByDescending { it.second }.take(5)
            .mapIndexed { i, (name, total) -> CategorySlice(name, Color(palette[i % palette.size]), total) }

        // Income tab: sources breakdown + savings rates.
        val incomeData = IncomeAnalytics.compute(
            transactions = txns,
            breakdownMonth = breakdownMonth,
            months = months,
            zone = zone,
            categories = map.mapValues { it.value.name },
        )
        val incomeSlices = incomeData.sources.mapIndexed { i, src ->
            CategorySlice(src.name, Color(palette[i % palette.size]), src.amountMinor)
        }

        // Month-over-month comparison (issue #15): diff category spend between the two chosen months.
        val comparisonRows = if (cmp.enabled) {
            val totalsA = categoryTotals(cmp.monthA)
            val totalsB = categoryTotals(cmp.monthB)
            (totalsA.keys + totalsB.keys).map { catId ->
                val name: String
                val color: Color
                if (catId == null) {
                    name = "Uncategorized"; color = Color(0xFF9E9E9EL)
                } else {
                    val cat = map[catId]
                    name = cat?.name ?: "Unknown"; color = Color(cat?.color ?: 0xFF9E9E9EL)
                }
                CategoryComparisonRow(
                    name = name,
                    color = color,
                    categoryId = catId ?: TransactionsViewModel.UNCATEGORIZED_CATEGORY_ID,
                    amountAMinor = totalsA[catId] ?: 0L,
                    amountBMinor = totalsB[catId] ?: 0L,
                )
            }.sortedByDescending { it.deltaMinor.absoluteValue }
        } else {
            emptyList()
        }

        AnalyticsUiState(
            months = months,
            slices = slices,
            topMerchants = merchants,
            currency = currency,
            selectedMonth = breakdownMonth,
            monthOptions = monthOptions,
            activeTab = tab,
            incomeSlices = incomeSlices,
            monthlySavingsRates = incomeData.monthlySavingsRates,
            compareMode = cmp.enabled,
            compareMonthA = cmp.monthA,
            compareMonthB = cmp.monthB,
            comparisonRows = comparisonRows,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AnalyticsUiState(monthOptions = monthOptions))

    /** One transaction [online.velozen.spendvault.ai.AnomalyDetector] flagged, paired with its score/reason. */
    data class AnomalyRow(val txn: TransactionEntity, val score: online.velozen.spendvault.ai.AnomalyScore)

    /**
     * Premium insight: transactions that stand out against the user's own history (new merchant,
     * unusually large amount, rare category, a spending spike day). Pure on-device statistics —
     * gated to Premium as a value-add, not because it needs the network.
     */
    val anomalies: StateFlow<List<AnomalyRow>> = combine(
        repo.observeAll(),
        container.categoryRepository.observeCategories(),
        container.planStore.plan,
    ) { txns, categories, plan ->
        if (plan != Plan.PREMIUM) {
            emptyList()
        } else {
            val byId = txns.associateBy { it.id }
            online.velozen.spendvault.ai.AnomalyDetector.detectAnomalies(txns, categories)
                .take(5)
                .mapNotNull { score -> byId[score.transactionId]?.let { AnomalyRow(it, score) } }
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}

class ReviewViewModel(private val container: AppContainer) : ViewModel() {
    private val repo = container.transactionRepository

    val state: StateFlow<ReviewUiState> = combine(
        container.rawSmsDao.observeByStatus(RawStatus.UNPARSED),
        repo.observeFlaggedDuplicates(),
        container.categoryRepository.observeCategories(),
    ) { unparsed, dups, categories ->
        ReviewUiState(unparsed, dups, categories.associateBy { it.id })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ReviewUiState())

    /** Confirm a flagged row really is a duplicate: hide it and mark the group resolved. */
    fun confirmDuplicate(txn: TransactionEntity) = viewModelScope.launch {
        repo.update(txn.copy(isDuplicate = true, userVerified = true))
    }

    /** Keep a flagged row as a genuine separate transaction. */
    fun keepAsUnique(txn: TransactionEntity) = viewModelScope.launch {
        repo.update(txn.copy(dupGroupId = null, isDuplicate = false, userVerified = true))
    }

    fun ignoreSms(raw: RawSmsEntity) = viewModelScope.launch {
        container.rawSmsDao.updateStatus(raw.id, RawStatus.IGNORED, null)
    }

    /** Re-run filter + patterns over the UNPARSED and PARSED backlog to apply newly added patterns. */
    fun reprocessUnparsed() = viewModelScope.launch {
        container.smsProcessor.reprocessAllSms()
    }

    /** Shared AI orchestration (flag check, OpenRouter call, pattern apply). */
    private val teacher = online.velozen.spendvault.ai.AiPatternTeacher(container)

    suspend fun generatePrompt(smsList: List<RawSmsEntity>): String = teacher.generatePrompt(smsList)

    /** True when the AI flag is on and a usable key exists (so the direct API path can run). */
    fun aiUsable(): Boolean = teacher.aiUsable()

    /**
     * Flag-gated AI pattern generation. Delegates to [AiPatternTeacher]: when AI is enabled with a
     * key it calls OpenRouter and applies the reply; otherwise it returns
     * [AiPatternTeacher.TeachResult.Fallback] so the UI keeps the copy-to-clipboard flow.
     */
    suspend fun teachWithAi(smsList: List<RawSmsEntity>): online.velozen.spendvault.ai.AiPatternTeacher.TeachResult =
        teacher.teach(smsList)

    /** Apply AI-produced pattern JSON (used by the clipboard-reply watcher in SpendLensRoot). */
    suspend fun applyAiPatterns(jsonString: String): Int = teacher.applyAiPatterns(jsonString)
}

class SettingsViewModel(private val container: AppContainer) : ViewModel() {
    val patterns: StateFlow<List<SmsPatternEntity>> =
        container.patternRepository.observeAll()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // ----- Appearance -----

    val appearance: StateFlow<AppearancePrefs> = container.settingsStore.appearance

    // ----- Plan -----

    val plan: StateFlow<Plan> = container.planStore.plan

    fun setPlan(plan: Plan) = container.planStore.setPlan(plan)

    fun setThemeMode(mode: ThemeMode) = container.settingsStore.setThemeMode(mode)

    fun setDynamicColor(enabled: Boolean) = container.settingsStore.setDynamicColor(enabled)

    fun setAiBannerEnabled(enabled: Boolean) = container.settingsStore.setAiBannerEnabled(enabled)

    fun setDebugInfoEnabled(enabled: Boolean) = container.settingsStore.setDebugInfoEnabled(enabled)

    val security: StateFlow<online.velozen.spendvault.data.prefs.SecurityPrefs> = container.settingsStore.security

    fun setAppLockEnabled(enabled: Boolean) = container.settingsStore.setAppLockEnabled(enabled)

    fun setGracePeriod(seconds: Int) = container.settingsStore.setGracePeriodSec(seconds)

    // ----- Privacy & security (SPEC §5.7 PRIV-5) -----

    val privacy: StateFlow<online.velozen.spendvault.data.prefs.PrivacyPrefs> = container.settingsStore.privacy

    /** Off = on-device patterns only: [AiConfigStore.isUsable] returns false, so AI workers skip. */
    fun setAiParsingEnabled(enabled: Boolean) = container.settingsStore.setAiParsingEnabled(enabled)

    fun setSharePatternsEnabled(enabled: Boolean) = container.settingsStore.setSharePatternsEnabled(enabled)

    /** Default-SMS-app role state for the Settings "Default SMS app" row. */
    fun isDefaultSmsApp(): Boolean = container.smsRoleManager.isRoleHeld()

    fun defaultSmsRoleIntent(): android.content.Intent? = container.smsRoleManager.createRequestRoleIntent()

    // ----- SMS Filtering -----

    val smsFilter: StateFlow<online.velozen.spendvault.data.prefs.SmsFilterPrefs> = container.settingsStore.smsFilter

    fun setFinancialSendersOnly(enabled: Boolean) = container.settingsStore.setFinancialSendersOnly(enabled)

    fun setMerchantPrediction(enabled: Boolean) = container.settingsStore.setMerchantPredictionEnabled(enabled)

    // ----- Currency -----

    val currencyPrefs: StateFlow<online.velozen.spendvault.data.prefs.CurrencyPrefs> = container.settingsStore.currency

    /** The currency actually in effect right now: the user's override, or the detected locale. */
    val resolvedPrimaryCurrency: StateFlow<String> = currencyPrefs
        .map { container.settingsStore.primaryCurrency() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), container.settingsStore.primaryCurrency())

    /** What auto-detect would pick right now, shown next to the override picker. */
    fun detectedCurrency(): String = container.settingsStore.detectedCurrency()

    sealed interface CurrencyRecomputeState {
        data object Idle : CurrencyRecomputeState
        data object Working : CurrencyRecomputeState
        data object Done : CurrencyRecomputeState
    }

    private val _recomputeState = MutableStateFlow<CurrencyRecomputeState>(CurrencyRecomputeState.Idle)
    val recomputeState: StateFlow<CurrencyRecomputeState> = _recomputeState
    fun consumeRecomputeState() { _recomputeState.value = CurrencyRecomputeState.Idle }

    /**
     * `code` = null reverts to auto-detect. Every existing transaction/split's [amountBaseMinor]
     * is immediately recomputed against the newly resolved currency so totals never mix
     * conversions from two different primary currencies.
     */
    fun setPrimaryCurrency(code: String?) = viewModelScope.launch {
        _recomputeState.value = CurrencyRecomputeState.Working
        container.settingsStore.setPrimaryCurrency(code)
        container.refreshPrimaryCurrency()
        _recomputeState.value = CurrencyRecomputeState.Done
    }

    // ----- AI (OpenRouter) -----

    val aiPrefs: StateFlow<online.velozen.spendvault.data.prefs.AiPrefs> = container.aiConfigStore.prefsFlow

    fun setAiEnabled(enabled: Boolean) = container.aiConfigStore.setEnabled(enabled)

    fun setAiModel(model: String) = container.aiConfigStore.setModel(model)

    fun setAiApiKey(key: String?) = container.aiConfigStore.setApiKey(key)

    fun setAiMaxTokens(tokens: Int) = container.aiConfigStore.setMaxTokens(tokens)

    fun setAiConcurrentRequests(count: Int) = container.aiConfigStore.setConcurrentRequests(count)

    fun setAiMaxItemsPerBatch(count: Int) = container.aiConfigStore.setMaxItemsPerBatch(count)

    /** OpenRouter model slugs for autocompleting the Model field; empty until [loadAiModels] runs. */
    private val _aiModels = MutableStateFlow<List<String>>(emptyList())
    val aiModels: StateFlow<List<String>> = _aiModels.asStateFlow()

    /** Fetch the model catalogue once (no-op if already loaded). Failures leave the list empty. */
    fun loadAiModels() {
        if (_aiModels.value.isNotEmpty()) return
        viewModelScope.launch {
            val models = container.openRouterClient.listModels(container.aiConfigStore.effectiveKey())
            if (models.isNotEmpty()) _aiModels.value = models
        }
    }

    fun setPatternEnabled(id: Long, enabled: Boolean) = viewModelScope.launch {
        container.patternRepository.setEnabled(id, enabled)
    }

    fun deletePattern(id: Long) = viewModelScope.launch { container.patternRepository.delete(id) }

    fun clearAllPatterns() = viewModelScope.launch { container.patternRepository.clearAll() }

    /**
     * Persist a user-authored SMS pattern (issue #14). User patterns get a high priority so they
     * sit above the built-ins, mirroring how learned patterns are ranked. Blank fields are coerced
     * to null/empty; the caller is expected to have validated the regexes via [testPattern].
     */
    fun savePattern(name: String, senderRegex: String?, bodyRegex: String, sampleSms: String?) =
        viewModelScope.launch {
            container.patternRepository.savePattern(
                SmsPatternEntity(
                    name = name.trim(),
                    senderRegex = senderRegex?.trim()?.takeIf { it.isNotEmpty() },
                    bodyRegex = bodyRegex.trim(),
                    priority = 1000, // above built-ins (their priorities are well under this)
                    source = online.velozen.spendvault.data.db.PatternSource.USER,
                    sampleSms = sampleSms?.trim()?.takeIf { it.isNotEmpty() },
                ),
            )
        }

    /**
     * "Re-scan SMS inbox": pulls genuinely new inbox messages (incremental — see
     * [SmsSyncWorker]'s `since` cursor) AND, on Premium, gives the AI a shot at every SMS still
     * stuck UNPARSED from before AI was enabled — that backlog is otherwise unreachable, since the
     * incremental scan skips anything already ingested. See [SmsProcessor.requeueUnparsedForAi].
     */
    fun reimport(context: android.content.Context) {
        SmsSyncWorker.enqueueImport(context)
        viewModelScope.launch { container.smsProcessor.requeueUnparsedForAi() }
    }

    /** True when AI is on with a usable key — gates the "auto-categorise" controls. */
    fun aiUsable(): Boolean = container.aiConfigStore.isUsable()

    /**
     * User-requested AI re-categorisation. Clears the attempted flag on still-uncategorised rows so
     * transactions the AI previously couldn't classify are reconsidered, then runs the categoriser.
     */
    fun recategorizeWithAi(context: android.content.Context) = viewModelScope.launch {
        container.aiCategorizer.resetAttempts()
        online.velozen.spendvault.work.AiCategorizeWorker.enqueueReplace(context)
    }

    /** Clears parsed transactions, raw SMS and derived bills, leaving learned patterns/categories. */
    fun clearTransactions() = viewModelScope.launch {
        container.database.transactionDao().clear()
        container.rawSmsDao.clear()
        container.billRepository.clear()
        container.cardBillDao.clear()
    }

    /** Wipes all transactions + raw SMS + derived bills then triggers a fresh full rescan. */
    fun clearAllDataAndRescan(context: android.content.Context) = viewModelScope.launch {
        WorkManager.getInstance(context).cancelUniqueWork(SmsSyncWorker.IMPORT_WORK)
        container.database.transactionDao().clear()
        container.rawSmsDao.clear()
        container.billRepository.clear()
        container.cardBillDao.clear()
        SmsSyncWorker.enqueueImport(context)
    }

    /** Resets the onboarding completion flag so the onboarding flow shows again on app launch. */
    fun resetOnboarding() {
        container.settingsStore.setOnboardingCompleted(false)
    }

    // ----- Encrypted backup / restore (issue #13) -----

    /** Epoch millis of the last successful export, or null if never backed up. */
    val lastBackupAt: StateFlow<Long?> = container.settingsStore.lastBackupAt

    sealed interface BackupState {
        data object Idle : BackupState
        data object Working : BackupState
        data class Done(val message: String) : BackupState
        data class Failed(val message: String) : BackupState
    }

    private val _backupState = MutableStateFlow<BackupState>(BackupState.Idle)
    val backupState: StateFlow<BackupState> = _backupState
    fun consumeBackupState() { _backupState.value = BackupState.Idle }

    /** Encrypt all data under [password] and write the blob to the user-chosen [uri]. */
    fun exportBackup(context: android.content.Context, uri: android.net.Uri, password: CharArray) =
        viewModelScope.launch {
            if (_backupState.value is BackupState.Working) return@launch
            _backupState.value = BackupState.Working
            _backupState.value = runCatching {
                val blob = container.backupManager.export(password)
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(blob) }
                        ?: error("Could not open the destination file")
                }
                container.settingsStore.setLastBackupAt(System.currentTimeMillis())
                BackupState.Done("Backup saved")
            }.getOrElse { e -> BackupState.Failed(e.message ?: "Export failed") }
                .also { password.fill(' ') }
        }

    /** Read the blob at [uri], decrypt with [password], and replace current data on success. */
    fun importBackup(context: android.content.Context, uri: android.net.Uri, password: CharArray) =
        viewModelScope.launch {
            if (_backupState.value is BackupState.Working) return@launch
            _backupState.value = BackupState.Working
            _backupState.value = runCatching {
                val blob = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: error("Could not open the backup file")
                }
                container.backupManager.import(blob, password)
                BackupState.Done("Backup restored")
            }.getOrElse { e ->
                val msg = if (e is online.velozen.spendvault.data.backup.BackupManager.BadPasswordException)
                    "Wrong password or corrupt file" else (e.message ?: "Restore failed")
                BackupState.Failed(msg)
            }.also { password.fill(' ') }
        }

    // ----- Debug export -----

    sealed class ExportState {
        data object Idle : ExportState()
        data object InProgress : ExportState()
        data class Success(val path: String) : ExportState()
        data class Failed(val message: String) : ExportState()
    }

    private val _exportState = MutableStateFlow<ExportState>(ExportState.Idle)
    val exportState: StateFlow<ExportState> = _exportState

    fun exportDebugCsv(context: android.content.Context) = viewModelScope.launch {
        fun escape(v: String) = if (v.contains(',') || v.contains('"') || v.contains('\n'))
            "\"${v.replace("\"", "\"\"")}\"" else v
        if (_exportState.value is ExportState.InProgress) return@launch
        _exportState.value = ExportState.InProgress
        _exportState.value = runCatching {
            val file = withContext(Dispatchers.IO) {
                val txns = container.transactionRepository.allTransactions()
                val categories = container.categoryRepository.all().associateBy { it.id }
                val dir = context.getExternalFilesDir(null) ?: error("External storage unavailable")
                val ts = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
                val out = java.io.File(dir, "spendlens_debug_$ts.csv")
                val unparsed = container.rawSmsDao.listByStatus(RawStatus.UNPARSED)
                out.bufferedWriter().use { w ->
                    w.write("id,amount_inr,currency,direction,counterparty,category,occurred_at,channel,account_key,excluded,note,tags\n")
                    txns.forEach { t ->
                        val cat = categories[t.categoryId]?.name ?: ""
                        val date = java.time.Instant.ofEpochMilli(t.occurredAt).toString()
                        w.write("${t.id},${t.amountBaseMinor / 100.0},${escape(t.currency)},${escape(t.direction)},${escape(t.counterparty)},${escape(cat)},${date},${escape(t.channel)},${escape(t.accountKey)},${t.excludedFromExpense},${escape(t.note ?: "")},${escape(t.tags ?: "")}\n")
                    }
                    // Second section: messages that passed the financial filter but matched no pattern
                    // (status UNPARSED). Dumped so the raw bodies can be inspected to find missing patterns.
                    w.write("\n# UNPARSED (${unparsed.size})\n")
                    w.write("id,sender,received_at,body\n")
                    unparsed.forEach { r ->
                        val date = java.time.Instant.ofEpochMilli(r.receivedAt).toString()
                        w.write("${r.id},${escape(r.sender)},${date},${escape(r.body)}\n")
                    }
                }
                out
            }
            val uri = androidx.core.content.FileProvider.getUriForFile(
                context, "${context.packageName}.fileprovider", file,
            )
            val shareIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "text/csv"
                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(
                android.content.Intent.createChooser(shareIntent, "Share debug export").apply {
                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                },
            )
            file.absolutePath
        }.fold(
            onSuccess = { ExportState.Success(it) },
            onFailure = { ExportState.Failed(it.message ?: "Unknown error") },
        )
    }

    // ----- Pipeline metrics (Developer options) -----

    /**
     * Live session telemetry straight from [online.velozen.spendvault.sms.SmsProcessor] — in-memory, so it
     * resets every process start. Updates as AI batches and regex reprocess runs complete.
     */
    val processingStats: StateFlow<SmsProcessingStats> = container.smsProcessor.stats

    /**
     * DB-backed counts surfaced on the Developer-options screen. Loaded on demand via
     * [loadDebugCounts] (the screen triggers it on entry) rather than observed as a Flow, since most
     * of these are aggregations over JOINs and only change when the pipeline actually runs.
     */
    data class DebugCounts(
        val totalRawSms: Int = 0,
        val parsedCount: Int = 0,
        val unparsedCount: Int = 0,
        val ignoredCount: Int = 0,
        val pendingAiCount: Int = 0,
        /** PARSED by a direct AI call (no pattern matched). */
        val aiParsedCount: Int = 0,
        /** PARSED by an AI-generated pattern (may or may not have involved an AI call this run). */
        val aiPatternParsedCount: Int = 0,
        val totalTransactions: Int = 0,
        val duplicateTransactions: Int = 0,
        val patternBuiltin: Int = 0,
        val patternAi: Int = 0,
        val patternHeuristic: Int = 0,
        val patternUser: Int = 0,
        val patternFirebase: Int = 0,
        val firebaseSyncLastRun: String = "",
        val firebaseSyncPatternsDownloaded: Int = 0,
        val firebaseSyncSendersScanned: Int = 0,
        val firebaseSyncPatternsUploaded: Int = 0,
    )

    private val _debugCounts = MutableStateFlow(DebugCounts())
    val debugCounts: StateFlow<DebugCounts> = _debugCounts.asStateFlow()

    /** Re-query every DB-backed metric. Safe to call repeatedly; cheap relative to a reprocess run. */
    fun loadDebugCounts() = viewModelScope.launch {
        val raw = container.rawSmsDao
        val txn = container.database.transactionDao()
        val pat = container.patternRepository
        
        // Count uploadable patterns for Firebase sync
        val uploadablePatterns = countUploadablePatterns(pat)
        
        _debugCounts.value = DebugCounts(
            totalRawSms = raw.count(),
            parsedCount = raw.countByStatus(RawStatus.PARSED),
            unparsedCount = raw.countByStatus(RawStatus.UNPARSED),
            ignoredCount = raw.countByStatus(RawStatus.IGNORED),
            pendingAiCount = raw.countByStatus(RawStatus.PENDING_AI),
            aiParsedCount = raw.countAiParsed(),
            aiPatternParsedCount = raw.countAiPatternParsed(),
            totalTransactions = txn.count(),
            duplicateTransactions = txn.countDuplicates(),
            patternBuiltin = pat.countBySource(PatternSource.BUILTIN),
            patternAi = pat.countBySource(PatternSource.AI),
            patternHeuristic = pat.countBySource(PatternSource.HEURISTIC),
            patternUser = pat.countBySource(PatternSource.USER),
            patternFirebase = uploadablePatterns,
            firebaseSyncLastRun = container.syncStore.getLastSyncTime(),
            firebaseSyncPatternsDownloaded = container.syncStore.getFirebasePatternsDownloaded(),
            firebaseSyncSendersScanned = container.syncStore.getFirebaseSendersScanned(),
            firebaseSyncPatternsUploaded = container.syncStore.getFirebasePatternsUploaded(),
        )
    }
    
    private suspend fun countUploadablePatterns(patternRepository: PatternRepository): Int {
        val allPatterns = patternRepository.compiled()
        val thirtyDaysAgo = System.currentTimeMillis() - (30L * 24 * 60 * 60 * 1000)
        
        return allPatterns.count { pattern ->
            // Count enabled patterns from AI/HEURISTIC/USER sources
            // with sufficient matches and recent activity
            val patternEntity = patternRepository.observeAll().first()
                .find { it.id == pattern.id }
            
            patternEntity?.let { entity ->
                entity.source in listOf(PatternSource.AI, PatternSource.HEURISTIC, PatternSource.USER) &&
                entity.matchCount >= 5 &&
                (entity.lastMatchedAt ?: 0) > thirtyDaysAgo
            } ?: false
        }
    }
}

class CategoriesViewModel(private val container: AppContainer) : ViewModel() {
    private val monthOptions = Dates.recentMonths(12)
    private val selectedMonth = MutableStateFlow(monthOptions.first())

    fun setMonth(ym: YearMonth) { selectedMonth.value = ym }

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<CategoriesUiState> = selectedMonth.flatMapLatest { month ->
        val (from, to) = Dates.monthRange(month)
        combine(
            container.transactionRepository.observeCategoryTotals(from, to - 1),
            container.categoryRepository.observeCategories(),
        ) { totals, categories ->
            val totalByCat = totals.associate { it.categoryId to it.total }
            val uncategorizedTotal = totalByCat[null] ?: 0L
            val items = buildList {
                addAll(categories.map { CategorySpend(it, totalByCat[it.id] ?: 0L) })
                if (uncategorizedTotal > 0L) add(
                    CategorySpend(CategoryEntity(-1L, "Uncategorized", "❓", 0xFF9E9E9EL), uncategorizedTotal)
                )
            }.sortedByDescending { it.amountMinor }
            CategoriesUiState(
                items = items,
                totalMinor = totals.sumOf { it.total },
                currency = container.settingsStore.primaryCurrency(),
                monthLabel = Dates.label(month),
                selectedMonth = month,
                monthOptions = monthOptions,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CategoriesUiState(monthOptions = monthOptions))

    fun createCategory(name: String, icon: String, color: Long) = viewModelScope.launch {
        container.categoryRepository.createCategory(name, icon, color)
    }
}

class BudgetsViewModel(private val container: AppContainer) : ViewModel() {
    private val range = Dates.currentMonth()
    private val prevRange = Dates.monthRange(YearMonth.now(ZoneId.systemDefault()).minusMonths(1))
    private val zone: ZoneId = ZoneId.systemDefault()

    val state: StateFlow<BudgetsUiState> = combine(
        container.budgetRepository.observeAll(),
        container.categoryRepository.observeCategories(),
        container.transactionRepository.observeCategoryTotals(range.first, range.second),
        container.transactionRepository.observeCategoryTotals(prevRange.first, prevRange.second),
    ) { budgets, categories, totals, prevTotals ->
        val spentByCat = totals.associate { it.categoryId to it.total }
        val prevSpentByCat = prevTotals.associate { it.categoryId to it.total }
        val budgetByCat = budgets.associate { it.categoryId to it }
        // Real categories plus a synthetic "Uncategorized" bucket so its spend can be budgeted
        // too. Uncategorized spend is keyed by a null categoryId in the totals; its budget is
        // stored against the -1 sentinel id (the budgets table has no FK constraint).
        val budgetableCats = categories + CategoryEntity(
            TransactionsViewModel.UNCATEGORIZED_CATEGORY_ID, "Uncategorized", "❓", 0xFF9E9E9EL,
        )
        val rows = budgetableCats
            .map { cat ->
                // Totals key uncategorized spend as null, not the -1 sentinel.
                val spendKey = if (cat.id == TransactionsViewModel.UNCATEGORIZED_CATEGORY_ID) null else cat.id
                val budget = budgetByCat[cat.id]
                val limit = budget?.monthlyLimitMinor ?: 0L
                val rolloverEnabled = budget?.rolloverEnabled == true
                val rollover = if (rolloverEnabled && limit > 0L) {
                    container.budgetRepository.rolloverAmount(limit, prevSpentByCat[spendKey] ?: 0L)
                } else 0L
                BudgetRow(cat, limit, spentByCat[spendKey] ?: 0L, rolloverEnabled, rollover)
            }
            // Budgeted categories first, then by spend.
            .sortedWith(compareByDescending<BudgetRow> { it.limitMinor > 0 }.thenByDescending { it.spentMinor })
        BudgetsUiState(rows = rows, currency = container.settingsStore.primaryCurrency())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BudgetsUiState())

    fun setBudget(categoryId: Long, limitMinor: Long, rolloverEnabled: Boolean? = null) = viewModelScope.launch {
        container.budgetRepository.setBudget(categoryId, limitMinor, rolloverEnabled)
    }

    /** Tracks the predict-budgets action so the screen can show progress / a result. */
    sealed interface PredictState {
        data object Idle : PredictState
        data object Running : PredictState
        data class Done(val updated: Int) : PredictState
    }

    private val _predictState = MutableStateFlow<PredictState>(PredictState.Idle)
    val predictState: StateFlow<PredictState> = _predictState
    fun consumePredictResult() { _predictState.value = PredictState.Idle }

    /**
     * Forecast a monthly limit for every category from the last 12 months of debit history and
     * write the results. Uses [BudgetPredictor], which weights recent months, follows the trend
     * and adds a volatility buffer instead of a flat average. Categories with no usable history
     * are left untouched.
     */
    fun predictBudgets() = viewModelScope.launch {
        if (_predictState.value is PredictState.Running) return@launch
        _predictState.value = PredictState.Running

        val months = Dates.recentMonths(12) // newest → oldest
        val orderedMonths = months.reversed() // oldest → newest, matching BudgetPredictor's input

        val debits = withContext(Dispatchers.IO) { container.transactionRepository.allDebits() }

        // Per-category, per-month base-minor totals.
        val byCategory: Map<Long, Map<YearMonth, Long>> = debits
            .filter { it.categoryId != null }
            .groupBy { it.categoryId!! }
            .mapValues { (_, list) ->
                list.groupBy { YearMonth.from(Instant.ofEpochMilli(it.occurredAt).atZone(zone)) }
                    .mapValues { (_, txns) -> txns.sumOf { t -> t.amountBaseMinor } }
            }

        var updated = 0
        byCategory.forEach { (categoryId, monthly) ->
            val series = orderedMonths.map { ym -> monthly[ym] ?: 0L }
            val predicted = online.velozen.spendvault.ui.util.BudgetPredictor.predict(series)
            if (predicted > 0L) {
                container.budgetRepository.setBudget(categoryId, predicted)
                updated++
            }
        }
        _predictState.value = PredictState.Done(updated)
    }

    /**
     * Premium insight: a burn-rate-aware month-end projection per budgeted category (unlike the
     * plain "% used so far" badge on each [BudgetRow], this accounts for days remaining in the
     * month), surfacing only categories on track to hit WARNING (≥80%) or EXCEEDED. Pure on-device
     * statistics via [online.velozen.spendvault.ai.BudgetPredictor] — gated to Premium as a value-add.
     */
    val budgetForecast: StateFlow<List<online.velozen.spendvault.ai.BudgetAlert>> = combine(
        state,
        container.transactionRepository.observeAll(),
        container.planStore.plan,
    ) { budgetState, txns, plan ->
        if (plan != Plan.PREMIUM) {
            emptyList()
        } else {
            val budgets = budgetState.rows
                .filter { it.limitMinor > 0 }
                .associate { it.category.id to (it.category.name to it.limitMinor) }
            online.velozen.spendvault.ai.BudgetPredictor.generateAllAlerts(budgets, txns)
                .filter { it.status == "WARNING" || it.status == "EXCEEDED" }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}

class BillsViewModel(private val container: AppContainer) : ViewModel() {
    val state: StateFlow<BillsUiState> = combine(
        container.billRepository.observeAll(),
        container.categoryRepository.observeCategories(),
    ) { bills, categories ->
        val items = BillItems.build(bills, categories)
        val live = items.filter { it.status != online.velozen.spendvault.parser.BillStatus.STOPPED }
        BillsUiState(
            items = items.filter { it.status == online.velozen.spendvault.parser.BillStatus.ACTIVE }
                .sortedBy { it.daysUntil },
            overdue = items.filter { it.status == online.velozen.spendvault.parser.BillStatus.OVERDUE }
                .sortedBy { it.daysUntil },
            stopped = items.filter { it.status == online.velozen.spendvault.parser.BillStatus.STOPPED }
                .sortedByDescending { it.bill.lastPaidAt },
            monthlyTotalMinor = live.sumOf { it.monthlyEquivalentMinor },
            currency = "INR",
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BillsUiState())

    fun setReminder(id: Long, enabled: Boolean) = viewModelScope.launch {
        container.billRepository.setReminderEnabled(id, enabled)
    }

    /** "Not a bill" — hides it for good (survives rescans). */
    fun dismiss(id: Long) = viewModelScope.launch { container.billRepository.dismiss(id) }

    /** Re-run recurring-bill detection over the full debit history. */
    fun rescan() = viewModelScope.launch { container.billRepository.refresh() }
}

/** Maps stored bills to display rows with live status (status depends on today's date). */
object BillItems {
    private val dateFmt = java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.getDefault())

    fun build(
        bills: List<online.velozen.spendvault.data.db.BillEntity>,
        categories: List<CategoryEntity>,
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<BillItem> {
        val byId = categories.associateBy { it.id }
        return bills.map { b ->
            val cadence = online.velozen.spendvault.parser.BillCadence.parse(b.cadence)
            val detector = online.velozen.spendvault.parser.BillDetector
            BillItem(
                bill = b,
                category = b.categoryId?.let { byId[it] },
                kind = online.velozen.spendvault.parser.BillKind.parse(b.kind),
                cadence = cadence,
                status = detector.statusOf(b.lastPaidAt, cadence, now, zone),
                dueLabel = detector.nextDueDate(b.lastPaidAt, cadence, zone).format(dateFmt),
                daysUntil = detector.daysUntilDue(b.lastPaidAt, cadence, now, zone),
                lastPaidLabel = java.time.Instant.ofEpochMilli(b.lastPaidAt).atZone(zone).toLocalDate().format(dateFmt),
                monthlyEquivalentMinor = cadence.monthlyEquivalent(b.typicalAmountMinor),
            )
        }
    }
}

// ---------- Premium: subscriptions insight ----------

data class SubscriptionsUiState(
    /** Active recurring charges, biggest monthly cost first. */
    val items: List<BillItem> = emptyList(),
    /** Recurring charges that have stopped — shown so the user sees what they cancelled. */
    val stopped: List<BillItem> = emptyList(),
    val totalMonthlyMinor: Long = 0,
    val currency: String = "INR",
    val isPremium: Boolean = false,
)

/**
 * Backs the Premium "Subscriptions" insight: the cost side of the recurring bills found by
 * [online.velozen.spendvault.parser.BillDetector] — each with its cadence and monthly-equivalent
 * cost, so the user sees how much recurring spend they carry. Shares the bills table with
 * [BillsViewModel] (due-date reminders), so both screens always agree. On-device only.
 */
class SubscriptionsViewModel(private val container: AppContainer) : ViewModel() {

    val state: StateFlow<SubscriptionsUiState> = combine(
        container.billRepository.observeAll(),
        container.categoryRepository.observeCategories(),
        container.planStore.plan,
    ) { bills, categories, plan ->
        val isPremium = plan == Plan.PREMIUM
        val all = if (isPremium) BillItems.build(bills, categories) else emptyList()
        val live = all.filter { it.status != online.velozen.spendvault.parser.BillStatus.STOPPED }
            .sortedByDescending { it.monthlyEquivalentMinor }
        SubscriptionsUiState(
            items = live,
            stopped = all.filter { it.status == online.velozen.spendvault.parser.BillStatus.STOPPED }
                .sortedByDescending { it.bill.lastPaidAt },
            totalMonthlyMinor = live.sumOf { it.monthlyEquivalentMinor },
            currency = container.settingsStore.primaryCurrency(),
            isPremium = isPremium,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SubscriptionsUiState())
}

/** Backs the transaction detail sheet: edit category, toggle expense, view source SMS. */
class TransactionDetailViewModel(private val container: AppContainer) : ViewModel() {
    val categories: StateFlow<List<CategoryEntity>> =
        container.categoryRepository.observeCategories()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _senderMap = MutableStateFlow<Map<String, String>>(emptyMap())
    val senderMap: StateFlow<Map<String, String>> = _senderMap.asStateFlow()

    /** User-assigned account/card display names, keyed by accountKey. */
    val accountNames: StateFlow<Map<String, String>> = container.settingsStore.accountNames

    init {
        viewModelScope.launch {
            _senderMap.value = container.transactionRepository.topSenderPerAccount()
                .distinctBy { it.accountKey }
                .associate { it.accountKey to it.sender }
        }
    }

    /** Known merchant names for the rename type-ahead. */
    val merchantNames: StateFlow<List<String>> =
        container.merchantRepository.observeDisplayNames()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Distinct known account keys for the "tag with account" picker. Excludes "Unknown". */
    val knownAccountKeys: StateFlow<List<String>> =
        container.transactionRepository.observeAll()
            .map { txns ->
                txns.map { it.accountKey }
                    .filter { it != "Unknown" && it.isNotBlank() }
                    .distinct()
                    .sorted()
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Update the account key for a single transaction. */
    fun updateAccountKey(txn: TransactionEntity, newKey: String) = viewModelScope.launch {
        container.transactionRepository.update(txn.copy(accountKey = newKey))
    }

    // ── Credit-card payment tagging ──────────────────────────────────────────────

    /** Cards with a parsed statement, for the "tag as card payment" picker. */
    val cards: StateFlow<List<online.velozen.spendvault.data.db.CardBillEntity>> =
        container.cardBillDao.observeAll()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * An unpaid card statement whose total due exactly equals this debit's amount — the basis for the
     * "this looks like a card payment" suggestion. Null for credits, already-tagged rows, or no match.
     */
    suspend fun matchingUnpaidCardBill(txn: TransactionEntity): online.velozen.spendvault.data.db.CardBillEntity? {
        if (txn.direction != "DEBIT" || txn.cardPaymentKey != null) return null
        return container.cardBillDao.all()
            .firstOrNull { it.paidAt == null && it.totalDueMinor == txn.amountMinor }
    }

    /**
     * Tag [txn] as a payment toward [cardKey] (excluded from spend, filed under "Card Payment").
     * If the tagged payments now cover an unpaid statement, flip it to PAID so reminders stop.
     */
    fun markAsCardPayment(txn: TransactionEntity, cardKey: String, onDone: (TransactionEntity) -> Unit = {}) =
        viewModelScope.launch {
            container.transactionRepository.setCardPayment(txn, cardKey)
            val updated = txn.copy(
                cardPaymentKey = cardKey,
                excludedFromExpense = true,
                categoryId = online.velozen.spendvault.data.DefaultCategories.CARD_PAYMENT_ID,
                userVerified = true,
            )
            val bill = container.cardBillDao.get(cardKey)
            if (bill != null && bill.paidAt == null) {
                val paid = CardPayments.paidSince(
                    container.transactionRepository.observeAll().first(), cardKey, bill.statementAt,
                )
                if (paid >= bill.totalDueMinor) {
                    container.cardBillDao.markPaid(cardKey, txn.occurredAt, paid)
                }
            }
            onDone(updated)
        }

    /** Undo card-payment tagging on [txn]. */
    fun clearCardPayment(txn: TransactionEntity, onDone: (TransactionEntity) -> Unit = {}) =
        viewModelScope.launch {
            container.transactionRepository.clearCardPayment(txn)
            onDone(txn.copy(cardPaymentKey = null, excludedFromExpense = false, categoryId = null, userVerified = true))
        }

    /** Gates the per-transaction AI debug section. Off by default (developer aid). */
    val debugInfoEnabled: StateFlow<Boolean> =
        container.settingsStore.appearance
            .map { it.debugInfoEnabled }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** Snapshot of how a transaction relates to the AI auto-categoriser, for the debug section. */
    data class AiDebugInfo(
        val analysed: Boolean,
        val outcome: String,
        val categoryName: String?,
        val viaAiRule: Boolean,
        val model: String,
        /** Exact prompt/response for the AI call that classified/parsed this transaction's SMS, if any. */
        val parsePrompt: String?,
        val parseResponse: String?,
    )

    /**
     * Derive the AI debug state from the transaction's stored flags. The auto-categoriser only ever
     * runs on rows with no category, so an attempted row that now has a category was set by AI.
     */
    suspend fun aiDebug(txn: TransactionEntity): AiDebugInfo {
        val cats = container.categoryRepository.all()
        val categoryName = txn.categoryId?.let { id -> cats.firstOrNull { it.id == id }?.name }
        val viaAiRule = container.categoryRepository.aiRuleCategory(txn.counterparty) != null
        val outcome = when {
            !txn.aiCategorizeAttempted -> "Not analysed by AI (rule/manual or still pending)"
            txn.categoryId != null -> "AI assigned a category"
            else -> "AI analysed but could not categorise"
        }
        val raw = txn.rawSmsId?.let { container.rawSmsDao.getById(it) }
        return AiDebugInfo(
            analysed = txn.aiCategorizeAttempted,
            outcome = outcome,
            categoryName = categoryName,
            viaAiRule = viaAiRule,
            model = container.aiConfigStore.effectiveModel(),
            parsePrompt = raw?.aiPrompt,
            parseResponse = raw?.aiResponse,
        )
    }

    /** Remembered category + expense flag for [name], or null if it isn't a known merchant. */
    private suspend fun matchFor(name: String): MerchantMatch? {
        if (!container.merchantRepository.isKnownMerchant(name)) return null
        val categorizer = container.categoryRepository.categorizer()
        return MerchantMatch(categorizer.categorize(name.trim()), container.merchantRepository.isExcluded(name))
    }

    fun update(txn: TransactionEntity) = viewModelScope.launch {
        container.transactionRepository.update(txn)
    }

    fun createCategory(name: String, icon: String, color: Long, onCreated: (Long) -> Unit) =
        viewModelScope.launch {
            val id = container.categoryRepository.createCategory(name, icon, color)
            onCreated(id)
        }

    /**
     * Rename a merchant. [applyToAll] = true renames every transaction from this merchant and
     * remembers it for future ones; false touches only this transaction. When [newName] is an
     * already-known merchant, its remembered category and expense flag are applied too. [onApplied]
     * reports the match (if any) so the sheet can reflect the auto-changed category/expense flag.
     */
    fun renameMerchant(
        txn: TransactionEntity,
        newName: String,
        applyToAll: Boolean,
        onApplied: (MerchantMatch?) -> Unit = {},
    ) = viewModelScope.launch {
        val trimmed = newName.trim()
        val match = matchFor(trimmed)
        if (applyToAll) {
            container.merchantRepository.setUserName(txn.counterparty, trimmed)
            container.transactionRepository.renameCounterparty(txn.counterparty, trimmed)
            match?.categoryId?.let { container.transactionRepository.setCategoryForCounterparty(trimmed, it) }
            match?.let { container.transactionRepository.setExcludedForCounterparty(trimmed, it.excluded) }
        } else {
            container.transactionRepository.update(
                txn.copy(
                    counterparty = trimmed,
                    categoryId = match?.categoryId ?: txn.categoryId,
                    excludedFromExpense = match?.excluded ?: txn.excludedFromExpense,
                ),
            )
        }
        onApplied(match)
    }

    /**
     * Set the category. [txn] already carries the new categoryId. [applyToAll] = true also
     * re-categorises every other transaction from this merchant and remembers it for future ones.
     */
    fun setCategory(txn: TransactionEntity, categoryId: Long, applyToAll: Boolean) = viewModelScope.launch {
        container.transactionRepository.update(txn)
        if (applyToAll) {
            container.transactionRepository.setCategoryForCounterparty(txn.counterparty, categoryId)
            container.categoryRepository.addUserRule(txn.counterparty, categoryId)
        }
    }

    /**
     * Save the note/tags carried by [txn]. The note is always per-transaction; [applyToAll] = true
     * additionally copies the tags to every transaction from this merchant and remembers them.
     */
    fun setTags(txn: TransactionEntity, applyToAll: Boolean) = viewModelScope.launch {
        container.transactionRepository.update(txn)
        if (applyToAll) {
            container.transactionRepository.setTagsForCounterparty(txn.counterparty, txn.tags)
            container.merchantRepository.setUserTags(txn.counterparty, txn.tags)
        }
    }

    /** Observe the split children of [parentId] (issue #11). Empty when the txn isn't split. */
    fun splitsFlow(parentId: Long): kotlinx.coroutines.flow.Flow<List<online.velozen.spendvault.data.db.TransactionSplitEntity>> =
        container.transactionRepository.observeSplits(parentId)

    /**
     * Split [parent] across categories. [parts] are (categoryId, displayAmountMinor) pairs summing
     * to the parent total. [onDone] receives the parent with [isSplit] set so the sheet can refresh.
     */
    fun splitTransaction(
        parent: TransactionEntity,
        parts: List<Pair<Long?, Long>>,
        onDone: (TransactionEntity) -> Unit = {},
    ) = viewModelScope.launch {
        container.transactionRepository.splitTransaction(parent, parts)
        onDone(parent.copy(isSplit = true))
    }

    fun clearSplit(parent: TransactionEntity, onDone: (TransactionEntity) -> Unit = {}) = viewModelScope.launch {
        container.transactionRepository.clearSplit(parent)
        onDone(parent.copy(isSplit = false))
    }

    suspend fun smsBody(rawSmsId: Long?): String? =
        rawSmsId?.let { container.rawSmsDao.getById(it)?.body }

    suspend fun rawSms(rawSmsId: Long?): RawSmsEntity? =
        rawSmsId?.let { container.rawSmsDao.getById(it) }

    /** Shared AI orchestration (flag check, OpenRouter call, pattern apply). */
    private val teacher = online.velozen.spendvault.ai.AiPatternTeacher(container)

    /** Build the "Teach with AI" prompt for a raw SMS, seeded with known categories/merchants. */
    suspend fun generatePrompt(smsList: List<RawSmsEntity>): String = teacher.generatePrompt(smsList)

    /**
     * Flag-gated AI teach for a single SMS. Returns [AiPatternTeacher.TeachResult.Fallback] when AI
     * is off or unconfigured so the caller keeps the copy-to-clipboard flow.
     */
    suspend fun teachWithAi(smsList: List<RawSmsEntity>): online.velozen.spendvault.ai.AiPatternTeacher.TeachResult =
        teacher.teach(smsList)

    /** Copy a picked image into encrypted storage and link it to the transaction. */
    fun attachReceipt(txn: TransactionEntity, uri: android.net.Uri, onDone: (TransactionEntity) -> Unit) =
        viewModelScope.launch {
            val path = container.receiptStore.save(txn.id, uri)
            val updated = txn.copy(receiptUri = path)
            container.transactionRepository.update(updated)
            onDone(updated)
        }

    fun removeReceipt(txn: TransactionEntity, onDone: (TransactionEntity) -> Unit) = viewModelScope.launch {
        txn.receiptUri?.let { container.receiptStore.delete(it) }
        val updated = txn.copy(receiptUri = null)
        container.transactionRepository.update(updated)
        onDone(updated)
    }

    suspend fun loadReceipt(path: String): android.graphics.Bitmap? = container.receiptStore.loadBitmap(path)
}

/**
 * Backs the manual (cash / non-SMS) transaction entry & edit form. Persists through
 * [TransactionRepository.addManual]/[updateManual] so manual rows skip the SMS pipeline and
 * count in totals identically to parsed rows (PRD FR-A/FR-B).
 */
class ManualEntryViewModel(private val container: AppContainer) : ViewModel() {

    val categories: StateFlow<List<CategoryEntity>> =
        container.categoryRepository.observeCategories()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Known merchant names for the description/merchant type-ahead. */
    val merchantNames: StateFlow<List<String>> =
        container.merchantRepository.observeDisplayNames()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * Remembered category + expense flag for [name], or null if it isn't a known merchant — used
     * to auto-fill the form when the user picks/types a known merchant.
     */
    suspend fun resolveMerchant(name: String): MerchantMatch? {
        if (!container.merchantRepository.isKnownMerchant(name)) return null
        val categorizer = container.categoryRepository.categorizer()
        return MerchantMatch(categorizer.categorize(name.trim()), container.merchantRepository.isExcluded(name))
    }

    /** Accounts seen so far plus a "Cash" default, for the account picker. */
    val accounts: StateFlow<List<String>> =
        container.transactionRepository.observeAll()
            .map { txns -> (listOf(CASH_ACCOUNT) + txns.map { it.accountKey }).distinct().sorted() }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), listOf(CASH_ACCOUNT))

/** Known credit-card account keys, for the "credit card payment" card picker. */
    val cardKeys: StateFlow<List<String>> =
        container.transactionRepository.observeAll()
            .map { txns ->
                txns.filter { it.channel.equals("CARD", ignoreCase = true) && it.accountKey != "Unknown" }
                    .map { it.accountKey }.distinct().sorted()
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Currencies the app can convert to the base currency. Base ("INR") first. */
    val currencies: List<String> =
        listOf(baseCurrency) + (online.velozen.spendvault.parser.Normalize.CURRENCY_CODES - baseCurrency).sorted()

    val baseCurrency: String get() = container.settingsStore.primaryCurrency()

    suspend fun loadById(id: Long): TransactionEntity? = container.transactionRepository.getById(id)

    fun createCategory(name: String, icon: String, color: Long, onCreated: (Long) -> Unit) =
        viewModelScope.launch {
            onCreated(container.categoryRepository.createCategory(name, icon, color))
        }

    /**
     * Save a manual entry. [editing] = null adds a new row; otherwise the existing row is updated
     * in place (same id, no duplicate). [amountBaseMinor] is recomputed from the live FX rates.
     */
    fun save(
        editing: TransactionEntity?,
        amountMinor: Long,
        currency: String,
        direction: String,
        accountKey: String,
        counterparty: String,
        occurredAt: Long,
        categoryId: Long,
        note: String?,
        tags: String?,
        excludedFromExpense: Boolean,
        cardPaymentKey: String? = null,
        onDone: () -> Unit,
    ) = viewModelScope.launch {
        val rates = container.fxRepository.ratesToBase()
        if (editing == null) {
            container.transactionRepository.addManual(
                amountMinor = amountMinor,
                currency = currency,
                direction = direction,
                accountKey = accountKey,
                counterparty = counterparty,
                occurredAt = occurredAt,
                categoryId = categoryId,
                note = note,
                tags = tags,
                receiptUri = null,
                excludedFromExpense = excludedFromExpense,
                ratesToBase = rates,
baseCurrency = baseCurrency,
                cardPaymentKey = cardPaymentKey,
            )
        } else {
container.transactionRepository.updateManual(
                editing.copy(
                    amountMinor = amountMinor,
                    currency = currency,
                    direction = direction,
                    accountKey = accountKey,
                    counterparty = counterparty,
                    occurredAt = occurredAt,
                    categoryId = categoryId,
                    note = note,
                    tags = tags,
                    excludedFromExpense = excludedFromExpense,
                    cardPaymentKey = cardPaymentKey,
                ),
                rates,
                baseCurrency,
            )
        }
        onDone()
    }

    /** Delete a manual transaction by id (FR-C lifecycle). Reverts totals automatically. */
    fun delete(id: Long, onDone: () -> Unit) = viewModelScope.launch {
        container.transactionRepository.delete(id)
        onDone()
    }

    /**
     * Get category suggestions for a merchant name.
     * Returns top 3 suggestions sorted by confidence, using local pattern matching.
     */
    suspend fun suggestCategoriesForMerchant(merchantName: String): List<online.velozen.spendvault.ai.CategorySuggestion> {
        val recentTxns = container.transactionRepository.allTransactions().takeLast(100)
        val cats = container.categoryRepository.all()
        return online.velozen.spendvault.ai.ManualEntryCategorySuggester.suggestLocally(merchantName, recentTxns, cats)
    }

    /** Gates the category-suggestion and duplicate-merchant-warning hints below the merchant field. */
    val isPremium: StateFlow<Boolean> = container.planStore.plan
        .map { it == Plan.PREMIUM }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /**
     * Warn when [merchantName] closely matches an already-known merchant (e.g. "Swigy" vs "Swiggy")
     * so the user doesn't accidentally fork a new merchant entry. Null when it's blank, already an
     * exact known name, or no close match exists.
     */
    suspend fun checkDuplicateMerchant(merchantName: String): online.velozen.spendvault.ai.MerchantWarning? {
        val trimmed = merchantName.trim()
        if (trimmed.isBlank() || container.merchantRepository.isKnownMerchant(trimmed)) return null
        val recentTxns = container.transactionRepository.allTransactions().takeLast(200)
        val counts = recentTxns.groupingBy { it.counterparty }.eachCount()
        return online.velozen.spendvault.ai.MerchantDeduplicator.checkDuplicates(trimmed, counts)
    }

    companion object {
        const val CASH_ACCOUNT = "Cash"
    }
}

/**
 * Backs Settings → Merchants: lists every known merchant with its remembered category, expense
 * flag, emoji, tags and matched raw tokens, and persists edits across the alias/rule/transaction
 * tables so corrections stick and apply to past and future transactions.
 */
@OptIn(FlowPreview::class)
class MerchantsViewModel(private val container: AppContainer) : ViewModel() {
    private val _rawQuery = MutableStateFlow("")

    /** Immediate value — used by the TextField so the UI stays responsive on each keystroke. */
    val displayQuery: StateFlow<String> = _rawQuery.asStateFlow()

    /** Debounced value — drives the merchant list filter so the list only recomputes after the user pauses. */
    private val query: StateFlow<String> = _rawQuery
        .debounce(300L)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "")

    fun setQuery(q: String) { _rawQuery.value = q }

    /** Progress/result of the flag-gated AI "consolidate merchant names" action. */
    sealed interface ConsolidationState {
        data object Idle : ConsolidationState
        data object Running : ConsolidationState
        /** AI is off or no API key is configured. */
        data object Disabled : ConsolidationState
        /** Auto-applied [merged] renames across [groups] brand groups. */
        data class Done(val merged: Int, val groups: Int) : ConsolidationState
        data class Error(val message: String) : ConsolidationState
    }

    private val _consolidation = MutableStateFlow<ConsolidationState>(ConsolidationState.Idle)
    val consolidation: StateFlow<ConsolidationState> = _consolidation.asStateFlow()

    /** True when the AI flag is on with a usable key (controls the consolidate button). */
    fun aiUsable(): Boolean = container.aiConfigStore.isUsable()

    /** Reset the consolidation state after the UI has shown the outcome. */
    fun consumeConsolidation() { _consolidation.value = ConsolidationState.Idle }

    /**
     * Flag-gated AI merchant-name consolidation. Sends every known merchant name to OpenRouter, asks
     * it to group obvious variants of the same brand, and (per the chosen "auto-apply" behavior)
     * immediately merges each variant into its canonical name by renaming — which collapses them on
     * this screen. When AI is off/unconfigured it reports [ConsolidationState.Disabled].
     */
    fun consolidateWithAi() = viewModelScope.launch {
        val store = container.aiConfigStore
        val key = store.effectiveKey()
        if (!store.isEnabled() || key == null) {
            online.velozen.spendvault.util.AppLog.aiSkipped("merchant_consolidation", "ai_disabled_or_no_key")
            _consolidation.value = ConsolidationState.Disabled
            return@launch
        }
        _consolidation.value = ConsolidationState.Running
        val names = container.merchantRepository.observeDisplayNames().first()
        if (names.size < 2) {
            online.velozen.spendvault.util.AppLog.aiSkipped("merchant_consolidation", "fewer_than_two_merchants")
            _consolidation.value = ConsolidationState.Done(merged = 0, groups = 0)
            return@launch
        }
        val prompt = online.velozen.spendvault.ai.MerchantConsolidation.buildPrompt(names)
        when (
            val r = container.openRouterClient.complete(
                key,
                store.effectiveModel(),
                prompt,
                operation = "merchant_consolidation",
            )
        ) {
            is online.velozen.spendvault.ai.OpenRouterClient.Result.Failure ->
                _consolidation.value = ConsolidationState.Error(r.message)
            is online.velozen.spendvault.ai.OpenRouterClient.Result.Success -> {
                val groups = online.velozen.spendvault.ai.MerchantConsolidation.parse(r.content)
                val known = names.toMutableSet()
                var merged = 0
                var appliedGroups = 0
                for (g in groups) {
                    var groupMerged = false
                    for (alias in g.aliases) {
                        if (alias == g.canonical || alias !in known) continue
                        container.merchantRepository.renameDisplay(alias, g.canonical)
                        container.transactionRepository.renameCounterparty(alias, g.canonical)
                        known.remove(alias)
                        merged++
                        groupMerged = true
                    }
                    if (groupMerged) appliedGroups++
                }
                online.velozen.spendvault.util.AppLog.aiApplied(
                    "merchant_consolidation",
                    "merged=$merged groups=$appliedGroups parsed_groups=${groups.size}",
                )
                _consolidation.value = ConsolidationState.Done(merged = merged, groups = appliedGroups)
            }
        }
    }

    val state: StateFlow<MerchantsUiState> = combine(
        container.merchantRepository.observeAll(),
        container.categoryRepository.observeCategories(),
        container.categoryRepository.observeRules(),
        query,
    ) { aliases, categories, rules, q ->
        val categorizer = Categorizer(rules.map { Categorizer.Rule(it.matcher, it.categoryId) })
        val rows = aliases
            .groupBy { it.displayName }
            .map { (name, group) ->
                MerchantRow(
                    displayName = name,
                    emoji = group.firstNotNullOfOrNull { it.logoEmoji },
                    categoryId = categorizer.categorize(name),
                    excluded = group.any { it.excludedFromExpense },
                    tags = group.firstNotNullOfOrNull { it.tags },
                    tokens = group.map { it.rawKey }.sorted(),
                )
            }
            .filter { q.isBlank() || it.displayName.contains(q, ignoreCase = true) }
            .sortedBy { it.displayName.lowercase() }
        MerchantsUiState(rows, categories, q)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MerchantsUiState())

    /**
     * Persist edits to a merchant. Renames propagate to the alias rows and existing transactions;
     * category/expense/tags are remembered (for future parses) and stamped onto existing rows.
     */
    fun save(
        original: MerchantRow,
        newName: String,
        categoryId: Long?,
        excluded: Boolean,
        emoji: String?,
        tags: String?,
    ) = viewModelScope.launch {
        val target = newName.trim().ifBlank { original.displayName }
        if (target != original.displayName) {
            container.merchantRepository.renameDisplay(original.displayName, target)
            container.transactionRepository.renameCounterparty(original.displayName, target)
        }
        if (categoryId != null) {
            container.categoryRepository.addUserRule(target, categoryId)
            container.transactionRepository.setCategoryForCounterparty(target, categoryId)
        }
        container.merchantRepository.setExcluded(target, excluded)
        container.transactionRepository.setExcludedForCounterparty(target, excluded)
        container.merchantRepository.setMerchantEmoji(target, emoji?.trim()?.ifBlank { null })
        val normTags = tags?.split(",")?.map { it.trim().lowercase() }
            ?.filter { it.isNotEmpty() }?.distinct()?.joinToString(",")?.ifBlank { null }
        container.merchantRepository.setUserTags(target, normTags)
        container.transactionRepository.setTagsForCounterparty(target, normTags)
    }

    /** Remove one raw-token → merchant mapping. */
    fun deleteToken(rawKey: String) = viewModelScope.launch {
        container.merchantRepository.deleteAlias(rawKey)
    }
}

// ---------- Savings goals (issue #12) ----------

data class GoalItem(
    val goal: online.velozen.spendvault.data.db.SavingsGoalEntity,
    val savedMinor: Long,
    val progress: Float,              // 0f..1f
    val reached: Boolean,
    /** Projected completion (epoch millis) from the current savings pace, or null if not derivable. */
    val projectedCompletion: Long?,
)

data class GoalsUiState(
    val goals: List<GoalItem> = emptyList(),
    val currency: String = "INR",
    /** Account keys the user can link a goal to (auto-tracking CREDITs into them). */
    val accounts: List<String> = emptyList(),
)

class GoalsViewModel(private val container: AppContainer) : ViewModel() {
    private val repo = container.savingsGoalRepository

    val state: StateFlow<GoalsUiState> = combine(
        repo.observeAll(),
        container.transactionRepository.observeAll(),
    ) { goals, txns ->
        val accounts = txns.map { it.accountKey }.filter { it.isNotBlank() }.distinct().sorted()
        val items = goals.map { g ->
            val auto = g.linkedAccountKey?.let { key ->
                txns.filter { it.direction == "CREDIT" && it.accountKey == key && it.occurredAt >= g.createdAt }
                    .sumOf { it.amountBaseMinor }
            } ?: 0L
            val saved = g.savedManualMinor + auto
            val progress = if (g.targetAmountMinor > 0) (saved.toFloat() / g.targetAmountMinor).coerceIn(0f, 1f) else 0f
            GoalItem(
                goal = g,
                savedMinor = saved,
                progress = progress,
                reached = saved >= g.targetAmountMinor,
                projectedCompletion = projectCompletion(g, saved),
            )
        }
        GoalsUiState(goals = items, currency = container.settingsStore.primaryCurrency(), accounts = accounts)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), GoalsUiState())

    private fun projectCompletion(goal: online.velozen.spendvault.data.db.SavingsGoalEntity, saved: Long): Long? {
        if (saved >= goal.targetAmountMinor || saved <= 0L) return null
        val now = System.currentTimeMillis()
        val elapsedMs = (now - goal.createdAt).coerceAtLeast(DAY_MS)
        val ratePerMs = saved.toDouble() / elapsedMs
        if (ratePerMs <= 0.0) return null
        val msLeft = ((goal.targetAmountMinor - saved) / ratePerMs).toLong()
        return now + msLeft
    }

    fun createGoal(name: String, targetAmountMinor: Long, deadline: Long?, linkedAccountKey: String?) =
        viewModelScope.launch { repo.createGoal(name, targetAmountMinor, deadline, linkedAccountKey) }

    fun deleteGoal(id: Long) = viewModelScope.launch { repo.delete(id) }

    fun addContribution(id: Long, deltaMinor: Long) = viewModelScope.launch { repo.addContribution(id, deltaMinor) }

    private companion object {
        const val DAY_MS = 86_400_000L
    }
}

// ---------- Sender classifications ----------

data class SenderRow(
    val sender: String,
    val isFinancial: Boolean,
    val source: String,
    val classifiedAt: Long,
)

data class SendersUiState(
    val items: List<SenderRow> = emptyList(),
    val query: String = "",
    val filterFinancialOnly: Boolean = false,
)

@OptIn(FlowPreview::class)
class SenderClassificationsViewModel(private val container: AppContainer) : ViewModel() {
    private val _query = MutableStateFlow("")
    val displayQuery: StateFlow<String> = _query.asStateFlow()
    private val debouncedQuery = _query
        .debounce(300L)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "")

    private val _financialOnly = MutableStateFlow(false)

    fun setQuery(q: String) { _query.value = q }
    fun setFinancialOnly(v: Boolean) { _financialOnly.value = v }

    val state: StateFlow<SendersUiState> = combine(
        container.senderClassificationDao.observeAll(),
        debouncedQuery,
        _financialOnly,
    ) { all, q, financialOnly ->
        val items = all
            .filter { if (financialOnly) it.isFinancial else true }
            .filter { q.isBlank() || it.sender.contains(q, ignoreCase = true) }
            .map { SenderRow(it.sender, it.isFinancial, it.source, it.classifiedAt) }
        SendersUiState(items, q, financialOnly)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SendersUiState())
}

// ---------- Factory ----------

class SpendVaultViewModelFactory(private val container: AppContainer) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        val vm: ViewModel = when {
            modelClass.isAssignableFrom(DashboardViewModel::class.java) -> DashboardViewModel(container)
            modelClass.isAssignableFrom(TransactionsViewModel::class.java) -> TransactionsViewModel(container)
            modelClass.isAssignableFrom(AccountsViewModel::class.java) -> AccountsViewModel(container)
            modelClass.isAssignableFrom(AnalyticsViewModel::class.java) -> AnalyticsViewModel(container)
            modelClass.isAssignableFrom(ReviewViewModel::class.java) -> ReviewViewModel(container)
            modelClass.isAssignableFrom(SettingsViewModel::class.java) -> SettingsViewModel(container)
            modelClass.isAssignableFrom(MerchantsViewModel::class.java) -> MerchantsViewModel(container)
            modelClass.isAssignableFrom(CategoriesViewModel::class.java) -> CategoriesViewModel(container)
            modelClass.isAssignableFrom(BudgetsViewModel::class.java) -> BudgetsViewModel(container)
            modelClass.isAssignableFrom(BillsViewModel::class.java) -> BillsViewModel(container)
            modelClass.isAssignableFrom(SubscriptionsViewModel::class.java) -> SubscriptionsViewModel(container)
            modelClass.isAssignableFrom(GoalsViewModel::class.java) -> GoalsViewModel(container)
            modelClass.isAssignableFrom(TransactionDetailViewModel::class.java) -> TransactionDetailViewModel(container)
            modelClass.isAssignableFrom(ManualEntryViewModel::class.java) -> ManualEntryViewModel(container)
            modelClass.isAssignableFrom(SenderClassificationsViewModel::class.java) -> SenderClassificationsViewModel(container)
            else -> error("Unknown ViewModel: ${modelClass.name}")
        }
        return vm as T
    }
}
