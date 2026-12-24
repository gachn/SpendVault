package online.velozen.spendvault.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** Messages (SPEC §8.2). The FTS index is maintained by Room triggers — see [MessageFtsEntity]. */
@Dao
interface MessageDao {

    /** Returns the new row id, or -1 when a row with the same providerId / dedupeKey exists. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(message: MessageEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(messages: List<MessageEntity>): List<Long>

    @Update
    suspend fun update(message: MessageEntity)

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun getById(id: Long): MessageEntity?

    @Query("SELECT * FROM messages WHERE providerId = :providerId")
    suspend fun getByProviderId(providerId: Long): MessageEntity?

    @Query("SELECT * FROM messages WHERE dedupeKey IN (:keys)")
    suspend fun findByDedupeKeys(keys: List<String>): List<MessageEntity>

    @Query("SELECT MAX(providerId) FROM messages")
    suspend fun maxProviderId(): Long?

    @Query("SELECT providerId FROM messages WHERE providerId IS NOT NULL")
    suspend fun allProviderIds(): List<Long>

    /** Rows not yet linked to a provider `_id` (1.x backfill, companion-mode captures). */
    @Query("SELECT id, dedupeKey FROM messages WHERE providerId IS NULL")
    suspend fun orphanKeys(): List<OrphanKey>

    @Query(
        "UPDATE messages SET providerId = :providerId, threadId = :threadId, " +
            "subId = CASE WHEN :subId >= 0 THEN :subId ELSE subId END WHERE id = :id",
    )
    suspend fun attachProvider(id: Long, providerId: Long, threadId: Long, subId: Int)

    @Query("UPDATE messages SET status = :status WHERE id = :id")
    suspend fun updateStatus(id: Long, status: String)

    @Query("UPDATE messages SET category = :category WHERE id = :id")
    suspend fun updateCategory(id: Long, category: String?)

    @Query("UPDATE messages SET otpId = :otpId WHERE id = :id")
    suspend fun updateOtpId(id: Long, otpId: Long?)

    @Query("UPDATE messages SET isRead = 1 WHERE threadId = :threadId AND isRead = 0")
    suspend fun markThreadRead(threadId: Long): Int

    @Query("SELECT DISTINCT threadId FROM messages WHERE id IN (:ids)")
    suspend fun threadIdsOf(ids: List<Long>): List<Long>

    /**
     * Links messages to the finance pipeline's `raw_sms` row (same contentHash) and to the
     * transaction parsed from it. Idempotent; cheap thanks to the contentHash indices.
     */
    @Query(
        "UPDATE messages SET " +
            "rawSmsId = (SELECT r.id FROM raw_sms r WHERE r.contentHash = messages.contentHash), " +
            "transactionId = (SELECT t.id FROM transactions t JOIN raw_sms r ON t.rawSmsId = r.id " +
            "WHERE r.contentHash = messages.contentHash ORDER BY t.id LIMIT 1) " +
            "WHERE direction = 'IN' AND (rawSmsId IS NULL OR transactionId IS NULL) " +
            "AND contentHash IN (SELECT contentHash FROM raw_sms)",
    )
    suspend fun linkRawSms(): Int

    /** [linkRawSms] restricted to one SMS — used after the single-message finance step. */
    @Query(
        "UPDATE messages SET " +
            "rawSmsId = (SELECT r.id FROM raw_sms r WHERE r.contentHash = :contentHash), " +
            "transactionId = (SELECT t.id FROM transactions t JOIN raw_sms r ON t.rawSmsId = r.id " +
            "WHERE r.contentHash = :contentHash ORDER BY t.id LIMIT 1) " +
            "WHERE contentHash = :contentHash AND direction = 'IN'",
    )
    suspend fun linkRawSmsFor(contentHash: String): Int

    @Query("SELECT * FROM messages WHERE threadId = :threadId ORDER BY timestamp ASC, id ASC")
    fun observeThread(threadId: Long): Flow<List<MessageEntity>>

    /** Full-text search; [ftsQuery] uses FTS4 MATCH syntax (see MessageRepository.search). */
    @Query(
        "SELECT messages.* FROM messages JOIN message_fts ON messages.id = message_fts.rowid " +
            "WHERE message_fts MATCH :ftsQuery ORDER BY messages.timestamp DESC LIMIT :limit",
    )
    suspend fun search(ftsQuery: String, limit: Int): List<MessageEntity>

    @Query("SELECT COUNT(*) FROM messages")
    suspend fun count(): Int

    /** Newest promotional messages with their threads (Offers feed); see [OFFER_MESSAGES_SQL]. */
    @androidx.room.Transaction
    @Query(OFFER_MESSAGES_SQL)
    fun observeOffers(limit: Int): Flow<List<OfferMessage>>

    // ---- P0-b messaging UI ----

    /** Messages of a thread joined with the transaction they were parsed into (if any). */
    @Query(
        "SELECT m.*, t.amountMinor AS txnAmountMinor, t.direction AS txnDirection, t.currency AS txnCurrency, t.counterparty AS txnCounterparty " +
            "FROM messages m LEFT JOIN transactions t ON t.id = m.transactionId " +
            "WHERE m.threadId = :threadId ORDER BY m.timestamp ASC, m.id ASC",
    )
    fun observeThreadWithTxn(threadId: Long): Flow<List<MessageWithTxn>>

    /** Latest incoming unread messages of a thread (oldest first) — notification MessagingStyle. */
    @Query(
        "SELECT * FROM (SELECT * FROM messages WHERE threadId = :threadId AND direction = 'IN' AND isRead = 0 " +
            "ORDER BY timestamp DESC, id DESC LIMIT :limit) ORDER BY timestamp ASC, id ASC",
    )
    suspend fun unreadIncoming(threadId: Long, limit: Int): List<MessageEntity>

    @Query(
        "SELECT m.*, t.amountMinor AS txnAmountMinor, t.direction AS txnDirection, t.currency AS txnCurrency, t.counterparty AS txnCounterparty " +
            "FROM messages m LEFT JOIN transactions t ON t.id = m.transactionId WHERE m.id = :id",
    )
    suspend fun getWithTxn(id: Long): MessageWithTxn?

    /** Incoming messages not yet classified, oldest id first (category backfill). */
    @Query("SELECT * FROM messages WHERE category IS NULL AND direction = 'IN' AND id > :afterId ORDER BY id ASC LIMIT :limit")
    suspend fun unclassified(afterId: Long, limit: Int): List<MessageEntity>

    @Query("SELECT COUNT(*) FROM messages WHERE category IS NULL AND direction = 'IN'")
    suspend fun unclassifiedCount(): Int

    @Query("UPDATE messages SET category = :category WHERE threadId = :threadId AND direction = 'IN'")
    suspend fun updateThreadCategory(threadId: Long, category: String)

    /** Marks the newest incoming message of a thread unread ("mark unread"). */
    @Query(
        "UPDATE messages SET isRead = 0 WHERE id = (SELECT id FROM messages WHERE threadId = :threadId " +
            "AND direction = 'IN' ORDER BY timestamp DESC, id DESC LIMIT 1)",
    )
    suspend fun markLatestUnread(threadId: Long): Int

    @Query("UPDATE messages SET isStarred = :starred WHERE id = :id")
    suspend fun setStarred(id: Long, starred: Boolean)

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM messages WHERE threadId = :threadId")
    suspend fun deleteThread(threadId: Long): Int

    @Query("SELECT threadId FROM messages WHERE contentHash = :contentHash AND direction = 'IN' ORDER BY timestamp DESC LIMIT 1")
    suspend fun threadIdForHash(contentHash: String): Long?

    @Query("SELECT providerId FROM messages WHERE threadId = :threadId AND providerId IS NOT NULL")
    suspend fun providerIdsOfThread(threadId: Long): List<Long>
}

data class OrphanKey(val id: Long, val dedupeKey: String)

/** A message plus the amount of the transaction it was parsed into (SPEC TXN-2), when linked. */
data class MessageWithTxn(
    @androidx.room.Embedded val message: MessageEntity,
    val txnAmountMinor: Long?,
    /** "DEBIT" / "CREDIT" (TransactionEntity.direction). */
    val txnDirection: String?,
    val txnCurrency: String?,
    /** Merchant / payee / payer of that transaction (finance notification "from X"). */
    val txnCounterparty: String? = null,
)

/** A conversation plus the transaction or OTP linked to its newest message (inbox chips, TXN-3, OTP-6). */
data class ConversationWithTxn(
    @androidx.room.Embedded val conversation: ConversationEntity,
    val txnAmountMinor: Long?,
    val txnDirection: String?,
    val txnCurrency: String?,
    /** Id of that transaction (inbox chip opens Transaction Detail). */
    val txnId: Long? = null,
    /** OTP the newest message was saved as; set even when the user has deleted that OTP. */
    val otpId: Long? = null,
    /** Its code; null when there is no OTP or the user deleted it. */
    val otpCode: String? = null,
)

@Dao
interface ConversationDao {

    @Query("SELECT * FROM conversations WHERE threadId = :threadId")
    suspend fun get(threadId: Long): ConversationEntity?

    @Query(
        "SELECT * FROM conversations WHERE isArchived = 0 AND isBlocked = 0 " +
            "ORDER BY isPinned DESC, lastMessageAt DESC",
    )
    fun observeInbox(): Flow<List<ConversationEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(conversation: ConversationEntity): Long

    /** Creates a conversation row for every thread in `messages` that has none yet. */
    @Query(
        "INSERT OR IGNORE INTO conversations (threadId, addresses, isPinned, isMuted, isArchived, " +
            "isBlocked, lastMessageAt, unreadCount) " +
            "SELECT threadId, MIN(address), 0, 0, 0, 0, MAX(timestamp), 0 FROM messages GROUP BY threadId",
    )
    suspend fun insertMissingFromMessages()

    /** Recomputes lastMessageAt / snippet / unreadCount of one thread from `messages`. */
    @Query(
        "UPDATE conversations SET " +
            "lastMessageAt = COALESCE((SELECT MAX(m.timestamp) FROM messages m WHERE m.threadId = :threadId), 0), " +
            "snippet = (SELECT m.body FROM messages m WHERE m.threadId = :threadId " +
            "ORDER BY m.timestamp DESC, m.id DESC LIMIT 1), " +
            "unreadCount = (SELECT COUNT(*) FROM messages m WHERE m.threadId = :threadId " +
            "AND m.isRead = 0 AND m.direction = 'IN') " +
            "WHERE threadId = :threadId",
    )
    suspend fun refreshSummary(threadId: Long)

    /** [refreshSummary] for every thread at once (used after bulk sync). */
    @Query(
        "UPDATE conversations SET " +
            "lastMessageAt = COALESCE((SELECT MAX(m.timestamp) FROM messages m " +
            "WHERE m.threadId = conversations.threadId), 0), " +
            "snippet = (SELECT m.body FROM messages m WHERE m.threadId = conversations.threadId " +
            "ORDER BY m.timestamp DESC, m.id DESC LIMIT 1), " +
            "unreadCount = (SELECT COUNT(*) FROM messages m WHERE m.threadId = conversations.threadId " +
            "AND m.isRead = 0 AND m.direction = 'IN')",
    )
    suspend fun refreshAllSummaries()

    /** Drops conversations left without messages (e.g. synthetic threads merged by sync). */
    @Query("DELETE FROM conversations WHERE threadId NOT IN (SELECT DISTINCT threadId FROM messages)")
    suspend fun deleteEmpty(): Int

    @Query("UPDATE conversations SET isPinned = :pinned WHERE threadId = :threadId")
    suspend fun setPinned(threadId: Long, pinned: Boolean)

    @Query("UPDATE conversations SET isMuted = :muted WHERE threadId = :threadId")
    suspend fun setMuted(threadId: Long, muted: Boolean)

    @Query("UPDATE conversations SET isArchived = :archived WHERE threadId = :threadId")
    suspend fun setArchived(threadId: Long, archived: Boolean)

    // ---- P0-b messaging UI ----

    /** Every conversation (inbox, archived, blocked) with the newest message's transaction and OTP. */
    @Query(
        "SELECT c.*, t.amountMinor AS txnAmountMinor, t.direction AS txnDirection, t.currency AS txnCurrency, " +
            "t.id AS txnId, m.otpId AS otpId, o.code AS otpCode " +
            "FROM conversations c LEFT JOIN messages m ON m.id = (SELECT n.id FROM messages n " +
            "WHERE n.threadId = c.threadId ORDER BY n.timestamp DESC, n.id DESC LIMIT 1) " +
            "LEFT JOIN transactions t ON t.id = m.transactionId " +
            "LEFT JOIN otps o ON o.id = m.otpId AND o.deletedAt IS NULL " +
            "ORDER BY c.isPinned DESC, c.lastMessageAt DESC",
    )
    fun observeAllWithTxn(): Flow<List<ConversationWithTxn>>

    @Query("SELECT * FROM conversations WHERE threadId = :threadId")
    fun observe(threadId: Long): Flow<ConversationEntity?>

    @Query("UPDATE conversations SET isBlocked = :blocked WHERE threadId = :threadId")
    suspend fun setBlocked(threadId: Long, blocked: Boolean)

    @Query("UPDATE conversations SET displayName = :name WHERE threadId = :threadId")
    suspend fun setDisplayName(threadId: Long, name: String?)

    /** Threads whose address looks like a phone number and that have no display name yet. */
    @Query("SELECT * FROM conversations WHERE displayName IS NULL")
    suspend fun withoutDisplayName(): List<ConversationEntity>

    /** Thread category = category of its newest classified incoming message. */
    @Query(
        "UPDATE conversations SET category = (SELECT m.category FROM messages m WHERE m.threadId = :threadId " +
            "AND m.direction = 'IN' AND m.category IS NOT NULL ORDER BY m.timestamp DESC, m.id DESC LIMIT 1) " +
            "WHERE threadId = :threadId",
    )
    suspend fun refreshCategory(threadId: Long)

    /** [refreshCategory] for every thread (after bulk backfill). */
    @Query(
        "UPDATE conversations SET category = (SELECT m.category FROM messages m " +
            "WHERE m.threadId = conversations.threadId AND m.direction = 'IN' AND m.category IS NOT NULL " +
            "ORDER BY m.timestamp DESC, m.id DESC LIMIT 1)",
    )
    suspend fun refreshAllCategories()

    @Query("DELETE FROM conversations WHERE threadId = :threadId")
    suspend fun delete(threadId: Long)
}

/** Offer messages of threads the inbox shows: archived, blocked and spam threads are left out. */
internal const val OFFER_MESSAGES_SQL =
    "SELECT m.* FROM messages m JOIN conversations c ON c.threadId = m.threadId " +
        "WHERE m.category = 'OFFERS' AND m.direction = 'IN' AND c.isArchived = 0 AND c.isBlocked = 0 " +
        "AND (c.category IS NULL OR c.category != 'SPAM') " +
        "ORDER BY m.timestamp DESC, m.id DESC LIMIT :limit"

/** One promotional message plus its thread (Offers feed card and its long-press actions). */
data class OfferMessage(
    @androidx.room.Embedded val message: MessageEntity,
    @androidx.room.Relation(parentColumn = "threadId", entityColumn = "threadId")
    val conversation: ConversationEntity,
)
