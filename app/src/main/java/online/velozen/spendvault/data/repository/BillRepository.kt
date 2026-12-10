package online.velozen.spendvault.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import online.velozen.spendvault.data.db.BillDao
import online.velozen.spendvault.data.db.BillEntity
import online.velozen.spendvault.parser.BillDetector
import online.velozen.spendvault.parser.DetectedBill

class BillRepository(
    private val dao: BillDao,
    private val transactions: TransactionRepository,
    private val categories: CategoryRepository,
) {
    private val refreshLock = Mutex()

    fun observeAll(): Flow<List<BillEntity>> = dao.observeAll()
    suspend fun allWithReminders(): List<BillEntity> = dao.allWithReminders()
    suspend fun upsert(bill: BillEntity) = dao.upsert(bill)
    suspend fun setReminderEnabled(id: Long, enabled: Boolean) = dao.setReminderEnabled(id, enabled)
    suspend fun markReminded(id: Long, dueAt: Long) = dao.markReminded(id, dueAt)
    suspend fun clear() = dao.clear()

    /** "Not a bill": hide it and keep a tombstone so a rescan never brings it back. */
    suspend fun dismiss(id: Long) = dao.dismiss(id)

    /** Re-run detection over the full debit history and reconcile the table. */
    suspend fun refresh(now: Long = System.currentTimeMillis()) = refreshLock.withLock {
        val names = categories.all().associate { it.id to it.name }
        syncDetected(BillDetector.detect(transactions.allDebits(), now = now, categoryNames = names))
    }

    /**
     * Reconcile detected bills with what's stored, keyed by series: update in place (keeping
     * id, reminder choice and reminder bookkeeping), insert new series, and delete series the
     * detector no longer finds. Dismissed rows are left untouched.
     */
    suspend fun syncDetected(detected: List<DetectedBill>) {
        val existing = dao.all().associateBy { it.seriesKey }
        detected.forEach { d ->
            val prev = existing[d.seriesKey]
            if (prev?.dismissed == true) return@forEach
            dao.upsert(
                BillEntity(
                    id = prev?.id ?: 0,
                    seriesKey = d.seriesKey,
                    counterparty = d.counterparty,
                    typicalAmountMinor = d.typicalAmountMinor,
                    fixedAmount = d.fixedAmount,
                    kind = d.kind.name,
                    cadence = d.cadence.name,
                    dayOfMonth = d.dayOfMonth,
                    categoryId = d.categoryId,
                    firstPaidAt = d.firstPaidAt,
                    lastPaidAt = d.lastPaidAt,
                    occurrences = d.occurrences,
                    reminderEnabled = prev?.reminderEnabled ?: true,
                    lastRemindedDueAt = prev?.lastRemindedDueAt,
                ),
            )
        }
        val keep = detected.mapTo(HashSet()) { it.seriesKey }
        val stale = existing.values.filter { !it.dismissed && it.seriesKey !in keep }.map { it.id }
        if (stale.isNotEmpty()) dao.deleteAll(stale)
    }
}
