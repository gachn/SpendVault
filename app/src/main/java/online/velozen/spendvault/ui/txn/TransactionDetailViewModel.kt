package online.velozen.spendvault.ui.txn

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import online.velozen.spendvault.data.db.CategoryEntity
import online.velozen.spendvault.data.db.MessageEntity
import online.velozen.spendvault.data.db.TxnWithCategory
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Display fields of Transaction Detail, derived purely from the stored rows (unit-tested). */
data class TxnDetailModel(
    val transactionId: Long,
    val tone: TxnTone,
    val outcome: TxnOutcome,
    val amountText: String,
    val label: String,
    val title: String,
    val accountMask: String?,
    val channel: String?,
    val dateText: String,
    val balanceText: String?,
    val referenceId: String?,
    val note: String?,
    val categoryId: Long?,
    val categoryName: String?,
    val categoryIcon: String?,
    val categoryColor: Long?,
    val excludedFromTotals: Boolean,
    val isManual: Boolean,
) {
    companion object {
        private val dateFmt = DateTimeFormatter.ofPattern("EEE, d MMM yyyy · h:mm a", Locale.getDefault())

        fun from(row: TxnWithCategory, sourceBody: String?, zone: ZoneId = ZoneId.systemDefault()): TxnDetailModel {
            val t = row.txn
            val outcome = TxnFormat.outcomeOf(sourceBody)
            val tone = TxnFormat.tone(t.direction, outcome)
            return TxnDetailModel(
                transactionId = t.id,
                tone = tone,
                outcome = outcome,
                amountText = TxnFormat.signedAmount(t.amountMinor, t.currency, tone),
                label = TxnFormat.label(t.direction, outcome) ?: "Transaction",
                title = TxnFormat.counterparty(t.counterparty) ?: (TxnFormat.label(t.direction, outcome) ?: "Transaction"),
                accountMask = TxnFormat.accountMask(t.accountKey),
                channel = TxnFormat.channelLabel(t.channel),
                dateText = Instant.ofEpochMilli(t.occurredAt).atZone(zone).format(dateFmt),
                balanceText = t.balanceMinor?.let { TxnFormat.amount(it, t.currency) },
                referenceId = t.referenceId?.takeIf { it.isNotBlank() },
                note = t.note?.takeIf { it.isNotBlank() },
                categoryId = t.categoryId,
                categoryName = row.categoryName,
                categoryIcon = row.categoryIcon,
                categoryColor = row.categoryColor,
                excludedFromTotals = t.excludedFromExpense,
                isManual = t.rawSmsId == null,
            )
        }
    }
}

data class TxnDetailUiState(
    val loaded: Boolean = false,
    val model: TxnDetailModel? = null,
    /** The SMS this transaction was parsed from, for "View message" (FIN-3). */
    val source: MessageEntity? = null,
    val categories: List<CategoryEntity> = emptyList(),
)

/** Transaction Detail (SPEC FIN-3, TXN-5). */
@OptIn(ExperimentalCoroutinesApi::class)
class TransactionDetailViewModel(
    private val transactionId: Long,
    private val store: SmartTxnStore,
) : ViewModel() {

    private val rowWithSource = store.observeTransaction(transactionId).flatMapLatest { row ->
        flow { emit(row to row?.let { runCatching { store.sourceMessage(it.txn) }.getOrNull() }) }
    }

    val state: StateFlow<TxnDetailUiState> = combine(rowWithSource, store.observeCategories()) { (row, source), cats ->
        TxnDetailUiState(
            loaded = true,
            model = row?.let { TxnDetailModel.from(it, source?.body) },
            source = source,
            categories = cats,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, TxnDetailUiState())

    fun setCategory(categoryId: Long?) {
        viewModelScope.launch {
            val row = store.observeTransaction(transactionId).first() ?: return@launch
            if (row.txn.categoryId != categoryId) store.setCategory(row.txn, categoryId)
        }
    }
}
