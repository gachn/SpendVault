package online.velozen.spendvault.ui.txn

import kotlinx.coroutines.flow.Flow
import online.velozen.spendvault.data.db.AppDatabase
import online.velozen.spendvault.data.db.CardBillEntity
import online.velozen.spendvault.data.db.CategoryEntity
import online.velozen.spendvault.data.db.MessageEntity
import online.velozen.spendvault.data.db.TransactionEntity
import online.velozen.spendvault.data.db.TxnWithCategory

/**
 * What the smart-transaction UI reads and writes (SPEC §5.4, FIN-3). Narrow so the
 * ViewModels are unit-tested with fakes; [RoomSmartTxnStore] is the production one.
 */
interface SmartTxnStore {
    fun observeThreadTxns(threadId: Long): Flow<List<TxnWithCategory>>
    fun observeCardBills(): Flow<List<CardBillEntity>>
    fun observeTransaction(id: Long): Flow<TxnWithCategory?>
    fun observeCategories(): Flow<List<CategoryEntity>>
    suspend fun sourceMessage(txn: TransactionEntity): MessageEntity?
    /** User re-categorised the transaction (TXN-5); marks it user-verified. */
    suspend fun setCategory(txn: TransactionEntity, categoryId: Long?)
}

class RoomSmartTxnStore(private val db: AppDatabase) : SmartTxnStore {
    private val txnDao get() = db.transactionDao()

    override fun observeThreadTxns(threadId: Long) = txnDao.observeForThread(threadId)
    override fun observeCardBills() = db.cardBillDao().observeAll()
    override fun observeTransaction(id: Long) = txnDao.observeWithCategory(id)
    override fun observeCategories() = db.categoryDao().observeCategories()
    override suspend fun sourceMessage(txn: TransactionEntity) = txnDao.sourceMessage(txn.id, txn.rawSmsId)
    override suspend fun setCategory(txn: TransactionEntity, categoryId: Long?) =
        txnDao.update(txn.copy(categoryId = categoryId, userVerified = true))
}
