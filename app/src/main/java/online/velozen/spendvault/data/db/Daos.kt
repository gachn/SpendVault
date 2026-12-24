package online.velozen.spendvault.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** Projection rows for analytics queries. */
data class CategoryTotal(val categoryId: Long?, val total: Long)
data class DayTotal(val dayEpoch: Long, val debit: Long, val credit: Long)
data class MerchantTotal(val counterparty: String, val total: Long, val txns: Int)

/** Latest known balance for an account, for the Accounts overview. */
data class AccountBalance(val accountKey: String, val balanceMinor: Long, val updatedAt: Long)

/** Most common SMS sender address for each accountKey — used for bank brand detection. */
data class AccountSender(val accountKey: String, val sender: String)

@Dao
interface RawSmsDao {
    @Query("SELECT DISTINCT sender FROM raw_sms")
    suspend fun distinctSenders(): List<String>

    /** Insert ignoring duplicates (unique contentHash). Returns rowId, or -1 if already present. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(raw: RawSmsEntity): Long

    @Query("UPDATE raw_sms SET status = :status, patternId = :patternId WHERE id = :id")
    suspend fun updateStatus(id: Long, status: String, patternId: Long?)

    /** Records the exact AI prompt/response used to classify/parse this row — debug-menu only. */
    @Query("UPDATE raw_sms SET aiPrompt = :prompt, aiResponse = :response WHERE id = :id")
    suspend fun updateAiDebug(id: Long, prompt: String?, response: String?)

    @Query("SELECT * FROM raw_sms WHERE status = :status ORDER BY receivedAt DESC")
    fun observeByStatus(status: String): Flow<List<RawSmsEntity>>

    @Query("SELECT * FROM raw_sms WHERE status = :status ORDER BY receivedAt DESC")
    suspend fun listByStatus(status: String): List<RawSmsEntity>

    @Query("SELECT body FROM raw_sms WHERE status = 'IGNORED' AND receivedAt >= :from")
    suspend fun ignoredBodiesSince(from: Long): List<String>

    /**
     * Live count of rows in [status] — used to show a "pending" indicator (e.g. PENDING_AI SMS
     * queued for the debounced Premium batch call) before/between [online.velozen.spendvault.work.AiSmsBatchWorker]
     * runs, when [online.velozen.spendvault.sms.SmsProcessor.progress] isn't actively processing.
     */
    @Query("SELECT COUNT(*) FROM raw_sms WHERE status = :status")
    fun observeCountByStatus(status: String): Flow<Int>

    /** Live count of PARSED SMS — used for overall progress tracking across the SMS corpus. */
    @Query("SELECT COUNT(*) FROM raw_sms WHERE status = '${RawStatus.PARSED}'")
    fun observeParsedCount(): Flow<Int>

    /**
     * Bulk-requeues every UNPARSED row for the Premium AI batch in one statement — used to give
     * the AI a shot at backlog that was stuck UNPARSED before AI was ever enabled (or before this
     * SMS's format had a learned pattern). Returns how many rows were requeued.
     */
    @Query("UPDATE raw_sms SET status = '${RawStatus.PENDING_AI}', patternId = NULL WHERE status = '${RawStatus.UNPARSED}'")
    suspend fun requeueUnparsedForAi(): Int

    @Query("SELECT * FROM raw_sms WHERE id = :id")
    suspend fun getById(id: Long): RawSmsEntity?

    /** All raw SMS rows that were last parsed by [patternId]. Used for targeted reprocess. */
    @Query("SELECT * FROM raw_sms WHERE patternId = :patternId ORDER BY receivedAt DESC")
    suspend fun listByPatternId(patternId: Long): List<RawSmsEntity>

    /**
     * Latest [receivedAt] timestamp across all stored SMS, or null when the table is empty.
     * Used by [online.velozen.spendvault.sms.SmsImporter] to skip inbox messages already ingested
     * (incremental import — only pull SMS newer than this timestamp on subsequent syncs).
     */
    @Query("SELECT MAX(receivedAt) FROM raw_sms")
    suspend fun maxReceivedAt(): Long?

    @Query("SELECT COUNT(*) FROM raw_sms")
    suspend fun count(): Int

    /**
     * Live count of SMS the finance pipeline has not finished with yet. PARSED, UNPARSED and
     * IGNORED are all final, so progress is `total - unfinished`, not the PARSED count.
     */
    @Query("SELECT COUNT(*) FROM raw_sms WHERE status IN ('${RawStatus.PENDING}', '${RawStatus.PENDING_AI}')")
    fun observeUnfinishedCount(): Flow<Int>

    /** Live count of all SMS rows — used for progress tracking across the entire SMS corpus. */
    @Query("SELECT COUNT(*) FROM raw_sms")
    fun observeTotalCount(): Flow<Int>

    /** One-shot count of rows in [status] — used by the Developer-options metrics panel. */
    @Query("SELECT COUNT(*) FROM raw_sms WHERE status = :status")
    suspend fun countByStatus(status: String): Int

    /**
     * PARSED rows that were classified/parsed via an AI call — i.e. the Premium AI batch worker
     * ([online.velozen.spendvault.work.AiSmsBatchWorker]) or the AI pattern generator wrote the
     * [RawSmsEntity.aiPrompt] for them. Heuristic-only fallback leaves aiPrompt null.
     */
    @Query("SELECT COUNT(*) FROM raw_sms WHERE aiPrompt IS NOT NULL AND status = 'PARSED'")
    suspend fun countAiParsed(): Int

    /**
     * PARSED rows whose matched pattern was AI-generated ([SmsPatternEntity.source] = AI).
     * Distinct from [countAiParsed]: a row can be parsed by an AI-generated pattern that was
     * learned earlier (no AI call this run), or parsed by a direct AI call whose own regex later
     * got persisted — this counts the former, [countAiParsed] counts the latter.
     */
    @Query(
        "SELECT COUNT(*) FROM raw_sms r INNER JOIN sms_patterns p ON r.patternId = p.id " +
            "WHERE p.source = 'AI' AND r.status = 'PARSED'",
    )
    suspend fun countAiPatternParsed(): Int

    /** Every stored raw SMS, oldest first. Used for one-off backfills (e.g. balance snapshots). */
    @Query("SELECT * FROM raw_sms ORDER BY receivedAt ASC")
    suspend fun all(): List<RawSmsEntity>

    /** Mark every SMS from [sender] as IGNORED — called when AI classifies sender as non-financial. */
    @Query("UPDATE raw_sms SET status = 'IGNORED', patternId = NULL WHERE sender = :sender AND status != 'IGNORED'")
    suspend fun ignoreAllForSender(sender: String)

    /** All IGNORED SMS from [sender] — used to re-process if AI later classifies sender as financial. */
    @Query("SELECT * FROM raw_sms WHERE sender = :sender AND status = 'IGNORED'")
    suspend fun listIgnoredForSender(sender: String): List<RawSmsEntity>

    /**
     * PARSED SMS not yet evaluated by [online.velozen.spendvault.work.PromotionalCheckWorker], filtered
     * to rows containing at least one known promotional keyword (fast SQL pre-screen before the
     * full regex runs in Kotlin). Newest first.
     */
    @Query(
        "SELECT * FROM raw_sms WHERE status = 'PARSED' AND promoChecked = 0 AND (" +
            "body LIKE '%pre-approved%' OR body LIKE '%pre approved%' OR " +
            "body LIKE '%loan offer%' OR body LIKE '%apply now%' OR " +
            "body LIKE '%avail now%' OR body LIKE '%exclusive offer%' OR " +
            "body LIKE '%no cost emi%' OR body LIKE '%instant loan%' OR " +
            "body LIKE '%credit limit%' OR body LIKE '%eligible for%'" +
            ") ORDER BY receivedAt DESC",
    )
    suspend fun listPromoCandidates(): List<RawSmsEntity>

    /** Mark rows as evaluated by the promotional worker so they are never re-sent to the AI. */
    @Query("UPDATE raw_sms SET promoChecked = 1 WHERE id IN (:ids)")
    suspend fun markPromoChecked(ids: List<Long>)

    @Query("DELETE FROM raw_sms")
    suspend fun clear()
}

@Dao
interface TransactionDao {
    // ---- P0-d smart transactions (messages ↔ transactions) ----

    /** Transactions parsed from the messages of [threadId], with their category (TXN-4 bubbles). */
    @Query(
        "SELECT t.*, c.name AS categoryName, c.icon AS categoryIcon, c.color AS categoryColor " +
            "FROM transactions t LEFT JOIN categories c ON c.id = t.categoryId " +
            "WHERE t.id IN (SELECT m.transactionId FROM messages m WHERE m.threadId = :threadId AND m.transactionId IS NOT NULL)",
    )
    fun observeForThread(threadId: Long): Flow<List<TxnWithCategory>>

    /** One transaction with its category (Transaction Detail, FIN-3). */
    @Query(
        "SELECT t.*, c.name AS categoryName, c.icon AS categoryIcon, c.color AS categoryColor " +
            "FROM transactions t LEFT JOIN categories c ON c.id = t.categoryId WHERE t.id = :id",
    )
    fun observeWithCategory(id: Long): Flow<TxnWithCategory?>

    /** The message a transaction was parsed from: linked by transactionId, else by raw_sms row. */
    @Query(
        "SELECT * FROM messages WHERE transactionId = :txnId OR (:rawSmsId IS NOT NULL AND rawSmsId = :rawSmsId) " +
            "ORDER BY (transactionId = :txnId) DESC, timestamp ASC LIMIT 1",
    )
    suspend fun sourceMessage(txnId: Long, rawSmsId: Long?): MessageEntity?

    @Insert
    suspend fun insert(txn: TransactionEntity): Long

    @Update
    suspend fun update(txn: TransactionEntity)

    @Query("DELETE FROM transactions WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM transactions WHERE rawSmsId = :rawSmsId")
    suspend fun deleteByRawSmsId(rawSmsId: Long)

    @Query("SELECT * FROM transactions WHERE rawSmsId = :rawSmsId LIMIT 1")
    suspend fun getByRawSmsId(rawSmsId: Long): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE isDuplicate = 0 ORDER BY occurredAt DESC")
    fun observeAll(): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE isDuplicate = 0 ORDER BY occurredAt DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<TransactionEntity>>

    @Query(
        "SELECT * FROM transactions WHERE isDuplicate = 0 AND occurredAt BETWEEN :from AND :to " +
            "ORDER BY occurredAt DESC",
    )
    fun observeBetween(from: Long, to: Long): Flow<List<TransactionEntity>>

    /** Candidate rows for duplicate detection: same money/account/direction near the same time. */
    @Query(
        "SELECT * FROM transactions WHERE amountMinor = :amount AND accountKey = :account " +
            "AND direction = :direction AND occurredAt BETWEEN :from AND :to",
    )
    suspend fun findCandidates(
        amount: Long,
        account: String,
        direction: String,
        from: Long,
        to: Long,
    ): List<TransactionEntity>

    /** Same-amount rows in one direction near a time → merchant-echo lookup (account-agnostic). */
    @Query(
        "SELECT * FROM transactions WHERE amountMinor = :amount AND direction = :direction " +
            "AND isDuplicate = 0 AND occurredAt BETWEEN :from AND :to",
    )
    suspend fun findByAmountDirection(
        amount: Long,
        direction: String,
        from: Long,
        to: Long,
    ): List<TransactionEntity>

    /** Opposite-direction match on a different account → likely the other leg of a self-transfer. */
    @Query(
        "SELECT * FROM transactions WHERE amountMinor = :amount AND direction = :oppositeDirection " +
            "AND accountKey != :account AND isDuplicate = 0 AND occurredAt BETWEEN :from AND :to LIMIT 1",
    )
    suspend fun findTransferCounterpart(
        amount: Long,
        oppositeDirection: String,
        account: String,
        from: Long,
        to: Long,
    ): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE id = :id")
    suspend fun getById(id: Long): TransactionEntity?

    /** All non-duplicate transactions with a given merchant, newest first — merchant drill-down. */
    @Query(
        "SELECT * FROM transactions WHERE counterparty = :name AND isDuplicate = 0 " +
            "ORDER BY occurredAt DESC",
    )
    fun observeByCounterparty(name: String): Flow<List<TransactionEntity>>

    /** Transactions linked as probable duplicates, for the Review screen. */
    @Query(
        "SELECT * FROM transactions WHERE dupGroupId IS NOT NULL AND userVerified = 0 " +
            "ORDER BY dupGroupId, occurredAt",
    )
    fun observeFlaggedDuplicates(): Flow<List<TransactionEntity>>

    /**
     * Per-category debit totals for a window. Split parents (isSplit = 1) are excluded and their
     * [transaction_splits] children are counted under their own categories instead (issue #11).
     */
    @Query(
        "SELECT categoryId AS categoryId, SUM(total) AS total FROM (" +
            "SELECT categoryId AS categoryId, SUM(amountBaseMinor) AS total FROM transactions " +
            "WHERE isDuplicate = 0 AND excludedFromExpense = 0 AND direction = 'DEBIT' AND isSplit = 0 " +
            "AND occurredAt BETWEEN :from AND :to GROUP BY categoryId " +
            "UNION ALL " +
            "SELECT s.categoryId AS categoryId, SUM(s.amountBaseMinor) AS total FROM transaction_splits s " +
            "JOIN transactions t ON t.id = s.parentId " +
            "WHERE t.isDuplicate = 0 AND t.excludedFromExpense = 0 AND t.direction = 'DEBIT' " +
            "AND t.occurredAt BETWEEN :from AND :to GROUP BY s.categoryId" +
            ") GROUP BY categoryId ORDER BY total DESC",
    )
    fun observeCategoryTotals(from: Long, to: Long): Flow<List<CategoryTotal>>

    /** One-shot, split-aware category spend totals for a window — used by the velocity-alert worker. */
    @Query(
        "SELECT categoryId AS categoryId, SUM(total) AS total FROM (" +
            "SELECT categoryId AS categoryId, SUM(amountBaseMinor) AS total FROM transactions " +
            "WHERE isDuplicate = 0 AND excludedFromExpense = 0 AND direction = 'DEBIT' AND isSplit = 0 " +
            "AND occurredAt BETWEEN :from AND :to GROUP BY categoryId " +
            "UNION ALL " +
            "SELECT s.categoryId AS categoryId, SUM(s.amountBaseMinor) AS total FROM transaction_splits s " +
            "JOIN transactions t ON t.id = s.parentId " +
            "WHERE t.isDuplicate = 0 AND t.excludedFromExpense = 0 AND t.direction = 'DEBIT' " +
            "AND t.occurredAt BETWEEN :from AND :to GROUP BY s.categoryId" +
            ") GROUP BY categoryId",
    )
    suspend fun categoryTotalsBetween(from: Long, to: Long): List<CategoryTotal>

    @Query(
        "SELECT counterparty AS counterparty, SUM(amountBaseMinor) AS total, COUNT(*) AS txns " +
            "FROM transactions WHERE isDuplicate = 0 AND excludedFromExpense = 0 AND direction = 'DEBIT' " +
            "AND occurredAt BETWEEN :from AND :to GROUP BY counterparty ORDER BY total DESC LIMIT :limit",
    )
    fun observeTopMerchants(from: Long, to: Long, limit: Int): Flow<List<MerchantTotal>>

    @Query(
        "SELECT COALESCE(SUM(amountBaseMinor), 0) FROM transactions WHERE isDuplicate = 0 " +
            "AND excludedFromExpense = 0 AND direction = :direction AND occurredAt BETWEEN :from AND :to",
    )
    fun observeTotal(direction: String, from: Long, to: Long): Flow<Long>

    /** Total CREDIT (base minor) into an account at/after [since] — backs savings-goal progress (#12). */
    @Query(
        "SELECT COALESCE(SUM(amountBaseMinor), 0) FROM transactions WHERE isDuplicate = 0 " +
            "AND direction = 'CREDIT' AND accountKey = :accountKey AND occurredAt >= :since",
    )
    suspend fun sumCreditForAccountSince(accountKey: String, since: Long): Long

    @Query("UPDATE transactions SET counterparty = :newName WHERE counterparty = :oldName")
    suspend fun renameCounterparty(oldName: String, newName: String)

    @Query("UPDATE transactions SET categoryId = :categoryId WHERE counterparty = :name")
    suspend fun setCategoryForCounterparty(name: String, categoryId: Long?)

    // ── AI auto-categorisation (uncategorised fallback) ──────────────────────────

    /**
     * Transactions the AI auto-categoriser should consider: no category yet, not already attempted,
     * and not a noise row (duplicate / split parent). Newest first so a partial run still helps the
     * rows the user is most likely looking at.
     */
    @Query(
        "SELECT * FROM transactions WHERE categoryId IS NULL AND aiCategorizeAttempted = 0 " +
            "AND isDuplicate = 0 AND isSplit = 0 ORDER BY occurredAt DESC",
    )
    suspend fun listForAiCategorize(): List<TransactionEntity>

    /** Assign [categoryId] and mark attempted in one write — the AI classified this row. */
    @Query("UPDATE transactions SET categoryId = :categoryId, aiCategorizeAttempted = 1 WHERE id = :id")
    suspend fun setCategoryAndAiAttempted(id: Long, categoryId: Long)

    /** Mark these rows attempted without changing the category — the AI couldn't classify them. */
    @Query("UPDATE transactions SET aiCategorizeAttempted = 1 WHERE id IN (:ids)")
    suspend fun markAiCategorizeAttempted(ids: List<Long>)

    /** Clear the attempted flag on still-uncategorised rows so a user-requested re-run reconsiders them. */
    @Query("UPDATE transactions SET aiCategorizeAttempted = 0 WHERE categoryId IS NULL")
    suspend fun resetAiCategorizeAttempted(): Int

    @Query("UPDATE transactions SET tags = :tags WHERE counterparty = :name")
    suspend fun setTagsForCounterparty(name: String, tags: String?)

    @Query("UPDATE transactions SET excludedFromExpense = :excluded WHERE counterparty = :name")
    suspend fun setExcludedForCounterparty(name: String, excluded: Boolean)

    /** Latest non-null balance per account, newest first. Used by the Accounts overview. */
    @Query(
        "SELECT accountKey AS accountKey, balanceMinor AS balanceMinor, occurredAt AS updatedAt " +
            "FROM transactions t WHERE balanceMinor IS NOT NULL AND isDuplicate = 0 " +
            "AND occurredAt = (SELECT MAX(occurredAt) FROM transactions WHERE accountKey = t.accountKey " +
            "AND balanceMinor IS NOT NULL AND isDuplicate = 0) " +
            "GROUP BY accountKey ORDER BY updatedAt DESC",
    )
    fun observeAccountBalances(): Flow<List<AccountBalance>>

    /**
     * Returns one sender address per accountKey (the most frequent one wins via COUNT DESC).
     * Used to extract bank brand from telecom sender codes like "VK-HDFCBK".
     */
    @Query(
        "SELECT t.accountKey AS accountKey, r.sender AS sender " +
            "FROM transactions t INNER JOIN raw_sms r ON r.id = t.rawSmsId " +
            "WHERE t.rawSmsId IS NOT NULL AND t.isDuplicate = 0 " +
            "GROUP BY t.accountKey, r.sender ORDER BY t.accountKey, COUNT(*) DESC",
    )
    suspend fun topSenderPerAccount(): List<AccountSender>

    /** All non-duplicate debits, oldest first — used by recurring-bill detection. */
    @Query(
        "SELECT * FROM transactions WHERE isDuplicate = 0 AND excludedFromExpense = 0 " +
            "AND direction = 'DEBIT' ORDER BY occurredAt ASC",
    )
    suspend fun allDebits(): List<TransactionEntity>

    /** All non-duplicate transactions, newest first — used by debug export. */
    @Query("SELECT * FROM transactions WHERE isDuplicate = 0 ORDER BY occurredAt DESC")
    suspend fun allTransactions(): List<TransactionEntity>

    @Query("SELECT * FROM transactions")
    suspend fun getAllTransactions(): List<TransactionEntity>

    @Query("SELECT COUNT(*) FROM transactions")
    suspend fun count(): Int

    /** Rows flagged as duplicates (including merchant echoes) — Developer-options metric. */
    @Query("SELECT COUNT(*) FROM transactions WHERE isDuplicate = 1")
    suspend fun countDuplicates(): Int

    /**
     * The currency the most transactions are recorded in — used to auto-detect a primary
     * currency from actual usage instead of the (often wrong/generic) device locale. Null when
     * there are no transactions yet.
     */
    @Query("SELECT currency FROM transactions GROUP BY currency ORDER BY COUNT(*) DESC LIMIT 1")
    suspend fun mostFrequentCurrency(): String?

    @Query(
        "SELECT COUNT(*) FROM transactions " +
            "WHERE counterparty = :counterparty AND categoryId = :incomeCategoryId " +
            "AND direction = 'CREDIT' AND isDuplicate = 0",
    )
    suspend fun countIncomeTransactions(counterparty: String, incomeCategoryId: Long): Int

    /** Delete all transactions whose source SMS came from [sender] — cleanup for non-financial senders. */
    @Query("DELETE FROM transactions WHERE rawSmsId IN (SELECT id FROM raw_sms WHERE sender = :sender)")
    suspend fun deleteAllForSender(sender: String)

    @Query("DELETE FROM transactions")
    suspend fun clear()

    /**
     * Recompute every row's [TransactionEntity.amountBaseMinor] via [convert] (amountMinor,
     * currency) -> newAmountBaseMinor — used when the user changes their primary currency.
     * Wrapped in one DB transaction so a crash mid-loop can't leave rows converted against a mix
     * of the old and new currency.
     */
    @Transaction
    suspend fun recomputeBaseAmounts(convert: (amountMinor: Long, currency: String) -> Long) {
        getAllTransactions().forEach { t ->
            update(t.copy(amountBaseMinor = convert(t.amountMinor, t.currency)))
        }
    }
}

@Dao
interface BudgetDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(budget: BudgetEntity)

    @Query("DELETE FROM budgets WHERE categoryId = :categoryId")
    suspend fun delete(categoryId: Long)

    @Query("SELECT * FROM budgets WHERE categoryId = :categoryId")
    suspend fun get(categoryId: Long): BudgetEntity?

    @Query("SELECT * FROM budgets")
    fun observeAll(): Flow<List<BudgetEntity>>

    @Query("SELECT * FROM budgets")
    suspend fun all(): List<BudgetEntity>

    @Query("DELETE FROM budgets")
    suspend fun clear()
}

@Dao
interface TransactionSplitDao {
    @Insert
    suspend fun insertAll(splits: List<TransactionSplitEntity>)

    @Query("SELECT * FROM transaction_splits WHERE parentId = :parentId")
    fun observeForParent(parentId: Long): Flow<List<TransactionSplitEntity>>

    @Query("SELECT * FROM transaction_splits")
    fun observeAll(): Flow<List<TransactionSplitEntity>>

    @Query("SELECT * FROM transaction_splits")
    suspend fun all(): List<TransactionSplitEntity>

    @Query("DELETE FROM transaction_splits")
    suspend fun clear()

    @Query("SELECT * FROM transaction_splits WHERE parentId = :parentId")
    suspend fun forParent(parentId: Long): List<TransactionSplitEntity>

    @Query("DELETE FROM transaction_splits WHERE parentId = :parentId")
    suspend fun deleteForParent(parentId: Long)

    @Update
    suspend fun update(split: TransactionSplitEntity)
}

@Dao
interface SavingsGoalDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(goal: SavingsGoalEntity): Long

    @Query("SELECT * FROM savings_goals ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<SavingsGoalEntity>>

    @Query("SELECT * FROM savings_goals")
    suspend fun all(): List<SavingsGoalEntity>

    @Query("SELECT * FROM savings_goals WHERE linkedAccountKey = :accountKey")
    suspend fun forAccount(accountKey: String): List<SavingsGoalEntity>

    @Query("UPDATE savings_goals SET savedManualMinor = savedManualMinor + :deltaMinor WHERE id = :id")
    suspend fun addManualContribution(id: Long, deltaMinor: Long)

    @Query("UPDATE savings_goals SET notifiedReached = :reached WHERE id = :id")
    suspend fun setNotifiedReached(id: Long, reached: Boolean)

    @Query("DELETE FROM savings_goals WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM savings_goals")
    suspend fun clear()
}

@Dao
interface BillDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(bill: BillEntity)

    @Query("DELETE FROM bills WHERE id = :id")
    suspend fun delete(id: Long)

    /** Visible bills (excludes "not a bill" tombstones). */
    @Query("SELECT * FROM bills WHERE dismissed = 0 ORDER BY lastPaidAt DESC")
    fun observeAll(): Flow<List<BillEntity>>

    /** Every row, tombstones included — for reconciliation and backup. */
    @Query("SELECT * FROM bills")
    suspend fun all(): List<BillEntity>

    @Query("SELECT * FROM bills WHERE reminderEnabled = 1 AND dismissed = 0")
    suspend fun allWithReminders(): List<BillEntity>

    @Query("UPDATE bills SET reminderEnabled = :enabled WHERE id = :id")
    suspend fun setReminderEnabled(id: Long, enabled: Boolean)

    @Query("UPDATE bills SET dismissed = 1, reminderEnabled = 0 WHERE id = :id")
    suspend fun dismiss(id: Long)

    @Query("UPDATE bills SET lastRemindedDueAt = :dueAt WHERE id = :id")
    suspend fun markReminded(id: Long, dueAt: Long)

    @Query("DELETE FROM bills WHERE id IN (:ids)")
    suspend fun deleteAll(ids: List<Long>)

    @Query("DELETE FROM bills")
    suspend fun clear()
}

@Dao
interface MerchantDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(alias: MerchantAliasEntity)

    @Query("SELECT * FROM merchant_aliases WHERE rawKey = :key")
    suspend fun getByKey(key: String): MerchantAliasEntity?

    @Query("SELECT * FROM merchant_aliases WHERE rawKey = :key")
    fun observeByKey(key: String): kotlinx.coroutines.flow.Flow<MerchantAliasEntity?>

    /** All raw tokens that resolve to one display name — the "patterns" shown in the editor. */
    @Query("SELECT * FROM merchant_aliases WHERE displayName = :name")
    suspend fun getByDisplayName(name: String): List<MerchantAliasEntity>

    @Query("SELECT * FROM merchant_aliases WHERE displayName = :name")
    fun observeByDisplayName(name: String): kotlinx.coroutines.flow.Flow<List<MerchantAliasEntity>>

    @Query("UPDATE merchant_aliases SET displayName = :newName WHERE displayName = :oldName")
    suspend fun renameDisplayName(oldName: String, newName: String)

    @Query("DELETE FROM merchant_aliases WHERE rawKey = :key")
    suspend fun deleteByKey(key: String)

    @Query("SELECT * FROM merchant_aliases")
    suspend fun getAll(): List<MerchantAliasEntity>

    @Query("SELECT * FROM merchant_aliases")
    fun observeAll(): kotlinx.coroutines.flow.Flow<List<MerchantAliasEntity>>

    @Query("DELETE FROM merchant_aliases")
    suspend fun clear()

    /** Count of merchants never yet sent to [online.velozen.spendvault.work.MerchantConsolidationWorker]. */
    @Query("SELECT COUNT(*) FROM merchant_aliases WHERE consolidationCheckedAt IS NULL")
    suspend fun countUnconsolidated(): Int

    /** Stamp every not-yet-checked row as considered by the periodic consolidation pass. */
    @Query("UPDATE merchant_aliases SET consolidationCheckedAt = :at WHERE consolidationCheckedAt IS NULL")
    suspend fun markUnconsolidatedAsChecked(at: Long)
}

@Dao
interface PatternDao {
    @Query("SELECT * FROM sms_patterns WHERE enabled = 1 ORDER BY priority DESC, matchCount DESC")
    suspend fun enabledOrdered(): List<SmsPatternEntity>

    @Query("SELECT * FROM sms_patterns ORDER BY priority DESC, matchCount DESC")
    fun observeAll(): Flow<List<SmsPatternEntity>>

    @Insert
    suspend fun insert(pattern: SmsPatternEntity): Long

    @Query("UPDATE sms_patterns SET matchCount = matchCount + 1, lastMatchedAt = :at WHERE id = :id")
    suspend fun incrementMatch(id: Long, at: Long)

    @Query("UPDATE sms_patterns SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: Long, enabled: Boolean)

    @Query("DELETE FROM sms_patterns WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT COUNT(*) FROM sms_patterns")
    suspend fun count(): Int

    /** Count of patterns from a given [PatternSource] — Developer-options breakdown. */
    @Query("SELECT COUNT(*) FROM sms_patterns WHERE source = :source")
    suspend fun countBySource(source: String): Int

    @Query("SELECT name FROM sms_patterns")
    suspend fun names(): List<String>

    @Query("DELETE FROM sms_patterns")
    suspend fun clear()

    /** Installed shared-pack version per sender key. */
    @Query(
        "SELECT senderKey, MAX(cloudVersion) AS version FROM sms_patterns " +
            "WHERE source = 'CLOUD' AND senderKey IS NOT NULL AND cloudVersion IS NOT NULL GROUP BY senderKey",
    )
    suspend fun cloudPackVersions(): List<CloudPackVersion>

    @Query("SELECT * FROM sms_patterns WHERE source = 'CLOUD' AND senderKey = :senderKey")
    suspend fun cloudPack(senderKey: String): List<SmsPatternEntity>

    @Query("DELETE FROM sms_patterns WHERE source = 'CLOUD' AND senderKey = :senderKey")
    suspend fun deleteCloudPack(senderKey: String)

    /** Learned rows that kept a masked template: the only ones that may be shared. */
    @Query("SELECT * FROM sms_patterns WHERE template IS NOT NULL AND source IN ('HEURISTIC', 'AI')")
    suspend fun withTemplate(): List<SmsPatternEntity>

    /**
     * Swap a sender's shared pack for [rows] in one transaction. A pattern the user disabled stays
     * disabled when the same regex comes back in the new version. Returns the new row ids.
     */
    @Transaction
    suspend fun replaceCloudPack(senderKey: String, rows: List<SmsPatternEntity>): List<Long> {
        val disabled = cloudPack(senderKey).filter { !it.enabled }.map { it.bodyRegex }.toSet()
        deleteCloudPack(senderKey)
        return rows.map { insert(if (it.bodyRegex in disabled) it.copy(enabled = false) else it) }
    }
}

data class CloudPackVersion(val senderKey: String, val version: Int)

@Dao
interface CategoryDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCategories(categories: List<CategoryEntity>): List<Long>

    /** Insert a user-created category (id auto-generated). */
    @Insert
    suspend fun insertCategory(category: CategoryEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRule(rule: CategoryRuleEntity): Long

    /** Drop a prior USER rule for this matcher so a re-categorisation replaces it (latest wins). */
    @Query("DELETE FROM category_rules WHERE matcher = :matcher AND source = 'USER'")
    suspend fun deleteUserRule(matcher: String)

    /** Drops the shipped or AI-suggested rule for [matcher] so the user's own can take its place. */
    @Query("DELETE FROM category_rules WHERE matcher = :matcher AND source != 'USER'")
    suspend fun deleteAutoRule(matcher: String)

    @Query("DELETE FROM category_rules WHERE source = 'BUILTIN'")
    suspend fun deleteBuiltinRules()

    @Query("SELECT * FROM categories ORDER BY id")
    fun observeCategories(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories ORDER BY id")
    suspend fun allCategories(): List<CategoryEntity>

    @Query("SELECT * FROM category_rules")
    suspend fun allRules(): List<CategoryRuleEntity>

    @Query("SELECT * FROM category_rules")
    fun observeRules(): Flow<List<CategoryRuleEntity>>

    @Query("SELECT COUNT(*) FROM categories")
    suspend fun categoryCount(): Int

    @Query("DELETE FROM categories")
    suspend fun clearCategories()

    @Query("DELETE FROM category_rules")
    suspend fun clearRules()
}

@Dao
interface CardBillDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(bill: CardBillEntity)

    @Query("SELECT * FROM card_bills WHERE cardKey = :cardKey")
    suspend fun get(cardKey: String): CardBillEntity?

    @Query("SELECT * FROM card_bills")
    fun observeAll(): Flow<List<CardBillEntity>>

    @Query("SELECT * FROM card_bills")
    suspend fun all(): List<CardBillEntity>

    @Query("UPDATE card_bills SET paidAt = :paidAt, paidAmountMinor = :paidAmountMinor WHERE cardKey = :cardKey")
    suspend fun markPaid(cardKey: String, paidAt: Long, paidAmountMinor: Long)

    @Query("UPDATE card_bills SET statementCycleDay = :day WHERE cardKey = :cardKey")
    suspend fun setStatementCycleDay(cardKey: String, day: Int)

    @Query("DELETE FROM card_bills WHERE cardKey = :cardKey")
    suspend fun delete(cardKey: String)

    @Query("DELETE FROM card_bills")
    suspend fun clear()
}

@Dao
interface BalanceSnapshotDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(snapshot: BalanceSnapshotEntity)

    @Query("SELECT * FROM balance_snapshots WHERE accountKey = :accountKey")
    suspend fun get(accountKey: String): BalanceSnapshotEntity?

    @Query("SELECT * FROM balance_snapshots")
    fun observeAll(): Flow<List<BalanceSnapshotEntity>>

    @Query("DELETE FROM balance_snapshots")
    suspend fun clear()
}

@Dao
interface PromotionalExclusionDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: PromotionalExclusionEntity): Long

    @Query("SELECT * FROM promotional_exclusions ORDER BY createdAt DESC")
    suspend fun getAll(): List<PromotionalExclusionEntity>

    @Query("DELETE FROM promotional_exclusions")
    suspend fun clear()
}

@Dao
interface SenderClassificationDao {
    /** Insert only if sender not already classified (first classification wins). */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(entry: SenderClassificationEntity)

    @Query("SELECT * FROM sender_classifications WHERE sender = :sender")
    suspend fun get(sender: String): SenderClassificationEntity?

    /** Distinct senders in raw_sms that have no classification entry yet — AI batch candidates. */
    @Query("SELECT DISTINCT sender FROM raw_sms WHERE sender NOT IN (SELECT sender FROM sender_classifications)")
    suspend fun unclassifiedSenders(): List<String>

    /** Senders the AI labelled non-financial — used to enumerate cleanup targets. */
    @Query("SELECT sender FROM sender_classifications WHERE isFinancial = 0")
    suspend fun nonFinancialSenders(): List<String>

    @Query("SELECT * FROM sender_classifications ORDER BY classifiedAt DESC")
    fun observeAll(): Flow<List<SenderClassificationEntity>>

    @Query("DELETE FROM sender_classifications")
    suspend fun clear()
}
